package app.splitmint.expenses;

import app.splitmint.common.ApiException;
import app.splitmint.common.Currencies;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the CSV that Splitwise exports for a group or a friend:
 * {@code Date,Description,Category,Cost,Currency,<person>,<person>,...}, one row per expense or payment,
 * each person's column holding their net for that row (positive: they paid more than their share),
 * and a last "Total balance" row with the sums.
 *
 * <p>The file comes from outside, so it is read strictly: a hard size and row limit, UTF-8 only,
 * RFC 4180 quoting, an exact header, ISO dates, known currencies, plain decimal numbers, and every
 * row's nets must add up to zero. Text cells lose any leading characters a spreadsheet would run
 * as a formula. Nothing here touches the database.
 */
public final class SplitwiseCsv {
    public static final int MAX_BYTES = 1024 * 1024;
    public static final int MAX_ROWS = 5000;
    public static final int MAX_PEOPLE = 50;
    static final List<String> FIXED = List.of("Date", "Description", "Category", "Cost", "Currency");
    private static final Pattern NUMBER = Pattern.compile("-?\\d{1,13}(\\.\\d{1,3})?");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private SplitwiseCsv() {}

    public record Row(int line, LocalDate date, String description, String category, String currency, long costMinor,
                      boolean payment, long[] nets) {}

    public record Parsed(List<String> names, List<Row> rows, int skipped, boolean totalsChecked) {}

    public static Parsed parse(byte[] data) {
        if (data == null || data.length == 0) throw bad("The file is empty");
        if (data.length > MAX_BYTES) throw bad("The file is larger than 1 MB. Export one group at a time.");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException e) {
            throw bad("The file isn't UTF-8 text. Use the CSV file exactly as Splitwise exported it.");
        }
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        if (text.indexOf('\0') >= 0) throw bad("The file isn't a CSV file");

        List<List<String>> records = records(text);
        if (records.isEmpty()) throw bad("The file is empty");
        List<String> header = records.get(0);
        if (header.size() < FIXED.size() + 1 || !header.subList(0, FIXED.size()).equals(FIXED))
            throw bad("This doesn't look like a Splitwise export. The first line should start with Date,Description,Category,Cost,Currency followed by people's names.");
        List<String> names = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : header.subList(FIXED.size(), header.size())) {
            String n = clean(raw, 60);
            if (n.isEmpty()) throw bad("A person's name in the first line is empty");
            if (!seen.add(n.toLowerCase())) throw bad("The name \"" + n + "\" appears twice in the first line");
            names.add(n);
        }
        if (names.size() > MAX_PEOPLE) throw bad("The file has more than " + MAX_PEOPLE + " people");

        List<Row> rows = new ArrayList<>();
        int skipped = 0;
        List<String> totalRow = null;
        for (int i = 1; i < records.size(); i++) {
            List<String> r = records.get(i);
            int line = i + 1;
            if (r.size() == 1 && r.get(0).isBlank()) continue;            // blank line before the totals
            if (r.size() != header.size()) throw bad(line, "has " + r.size() + " columns but the first line has " + header.size());
            if (r.get(0).isBlank()) {
                if (totalRow != null || !"Total balance".equals(r.get(1).trim())) throw bad(line, "has no date");
                totalRow = r;
                continue;
            }
            if (totalRow != null) throw bad(line, "comes after the total balance line");
            if (rows.size() + skipped >= MAX_ROWS) throw bad("The file has more than " + MAX_ROWS + " rows");
            LocalDate date = date(r.get(0), line);
            String currency = r.get(4).trim();
            if (!Currencies.supported(currency)) throw bad(line, "uses a currency Splitmint doesn't know: " + clean(currency, 8));
            int digits = Currencies.digits(currency);
            long cost = minor(r.get(3), digits, line);
            long[] nets = new long[names.size()];
            long sum = 0;
            boolean any = false;
            for (int p = 0; p < names.size(); p++) {
                String cell = r.get(FIXED.size() + p).trim();
                nets[p] = cell.isEmpty() ? 0 : minor(cell, digits, line);
                sum += nets[p];
                any |= nets[p] != 0;
            }
            // Splitwise rounds each person's net to the cent, so a row can be a cent or two off.
            if (Math.abs(sum) > names.size()) throw bad(line, "doesn't add up: the people's amounts should total zero");
            if (!any) { skipped++; continue; }
            String category = clean(r.get(2), 40);
            String description = clean(r.get(1), 140);
            if (description.isEmpty()) description = "Imported expense";
            rows.add(new Row(line, date, description, category, currency, Math.abs(cost), "Payment".equalsIgnoreCase(category), nets));
        }
        if (rows.isEmpty()) throw bad("The file has no expenses to import");

        boolean checked = false;
        if (totalRow != null && rows.stream().map(Row::currency).distinct().count() == 1) {
            int digits = Currencies.digits(rows.get(0).currency());
            for (int p = 0; p < names.size(); p++) {
                String cell = totalRow.get(FIXED.size() + p).trim();
                if (cell.isEmpty()) continue;
                long want = minor(cell, digits, records.indexOf(totalRow) + 1);
                long got = 0;
                for (Row row : rows) got += row.nets()[p];
                if (Math.abs(want - got) > rows.size())
                    throw bad("The total balance line doesn't match the rows for " + names.get(p) + ". The file may have been edited.");
            }
            checked = true;
        }
        return new Parsed(names, rows, skipped, checked);
    }

    /** Leading = + - @ tab or CR make a cell run as a formula in a spreadsheet; drop them, and any control characters. */
    static String clean(String raw, int max) {
        String s = raw == null ? "" : raw.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ").replace('\n', ' ').trim();
        while (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) s = s.substring(1).trim();
        if (s.length() > max) s = s.substring(0, max).trim();
        return s;
    }

    private static LocalDate date(String raw, int line) {
        String s = raw.trim();
        if (!DATE.matcher(s).matches()) throw bad(line, "has a date that isn't written as year-month-day");
        try {
            LocalDate d = LocalDate.parse(s);
            if (d.isBefore(LocalDate.of(2000, 1, 1)) || d.isAfter(LocalDate.now().plusYears(1))) throw bad(line, "has a date before 2000 or too far ahead");
            return d;
        } catch (DateTimeParseException e) {
            throw bad(line, "has a date that doesn't exist");
        }
    }

    static long minor(String raw, int digits, int line) {
        String s = raw.trim();
        if (!NUMBER.matcher(s).matches()) throw bad(line, "has an amount that isn't a plain number: " + clean(s, 20));
        boolean neg = s.startsWith("-");
        if (neg) s = s.substring(1);
        String whole = s, frac = "";
        int dot = s.indexOf('.');
        if (dot >= 0) { whole = s.substring(0, dot); frac = s.substring(dot + 1); }
        if (frac.length() > digits) {
            // Allow trailing zeros only, e.g. 600.00 for a currency without minor units.
            if (!frac.substring(digits).chars().allMatch(c -> c == '0')) throw bad(line, "has more decimal places than its currency allows");
            frac = frac.substring(0, digits);
        }
        while (frac.length() < digits) frac += "0";
        long v = Long.parseLong(whole + frac);
        if (v > Allocation.MAX_TOTAL) throw bad(line, "has an amount that is too large");
        return neg ? -v : v;
    }

    /** RFC 4180: comma separated, double-quoted fields with "" for a quote, CRLF or LF line ends. */
    static List<List<String>> records(String text) {
        List<List<String>> out = new ArrayList<>();
        List<String> rec = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        boolean quoted = false, wasQuoted = false;
        int line = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { f.append('"'); i++; }
                    else quoted = false;
                } else {
                    if (c == '\n') line++;
                    f.append(c);
                }
                continue;
            }
            switch (c) {
                case '"' -> {
                    if (f.length() > 0 || wasQuoted) throw bad(line, "has a quote in the middle of a cell");
                    quoted = true;
                    wasQuoted = true;
                }
                case ',' -> { rec.add(f.toString()); f.setLength(0); wasQuoted = false; }
                case '\r' -> {
                    if (i + 1 >= text.length() || text.charAt(i + 1) != '\n') throw bad(line, "has a stray line break character");
                }
                case '\n' -> {
                    rec.add(f.toString()); f.setLength(0); wasQuoted = false;
                    out.add(rec); rec = new ArrayList<>(); line++;
                    if (out.size() > MAX_ROWS + 3) throw bad("The file has more than " + MAX_ROWS + " rows");
                }
                default -> {
                    if (wasQuoted) throw bad(line, "has text after a closing quote");
                    f.append(c);
                }
            }
            if (f.length() > 2000) throw bad(line, "has a cell that is too long");
        }
        if (quoted) throw bad(line, "has a quote that is never closed");
        if (f.length() > 0 || !rec.isEmpty()) { rec.add(f.toString()); out.add(rec); }
        return out;
    }

    /** Matches Splitwise's own category names to Splitmint's. */
    static String category(String splitwise) {
        String c = splitwise.toLowerCase();
        Map<String, String> m = new LinkedHashMap<>();
        m.put("grocer", "groceries");
        m.put("dining", "food"); m.put("food", "food"); m.put("restaurant", "food"); m.put("liquor", "food");
        m.put("rent", "rent"); m.put("mortgage", "rent");
        m.put("electric", "utilities"); m.put("water", "utilities"); m.put("heat", "utilities"); m.put("internet", "utilities");
        m.put("phone", "utilities"); m.put("trash", "utilities"); m.put("utilit", "utilities");
        m.put("taxi", "transport"); m.put("bus", "transport"); m.put("train", "transport"); m.put("fuel", "transport");
        m.put("gas/fuel", "transport"); m.put("parking", "transport"); m.put("car", "transport");
        m.put("plane", "travel"); m.put("flight", "travel"); m.put("hotel", "stay");
        m.put("movie", "entertainment"); m.put("music", "entertainment"); m.put("game", "entertainment"); m.put("sport", "entertainment");
        m.put("cloth", "shopping"); m.put("electronic", "shopping"); m.put("furniture", "shopping"); m.put("household", "shopping");
        m.put("medical", "health"); m.put("insurance", "health");
        m.put("gift", "gifts"); m.put("education", "education"); m.put("childcare", "education");
        for (var e : m.entrySet()) if (c.contains(e.getKey())) return e.getValue();
        return "general";
    }

    private static ApiException bad(String message) { return ApiException.badRequest("import_invalid", message); }

    private static ApiException bad(int line, String message) { return bad("Line " + line + " " + message); }
}
