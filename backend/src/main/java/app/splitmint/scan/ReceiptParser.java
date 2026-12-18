package app.splitmint.scan;

import app.splitmint.common.Currencies;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the text Tesseract reads off a bill into a draft expense. OCR text is noisy, so every
 * rule here prefers "leave it blank" over a confident wrong guess; the person always reviews
 * the form before saving.
 */
public final class ReceiptParser {
    private ReceiptParser() {}

    public record Item(String name, long amountMinor) {}
    public record Result(String merchant, LocalDate date, Long totalMinor, String currency, String category,
                         List<Item> items, boolean totalFromLabel, String text) {}

    /** 1,23,456.78 / 1,234.56 / 1234.56 / 1234 (the last only on a "total" line). */
    private static final Pattern MONEY = Pattern.compile("(?<![\\d.,])(\\d{1,3}(?:,\\d{2,3})+|\\d+)(?:[.](\\d{2}))?(?![\\d%]|\\.\\d|,\\d)");
    private static final Pattern STRONG_TOTAL = Pattern.compile(
            "\\b(grand\\s*total|net\\s*(?:amount|total|payable)|amount\\s*(?:due|payable)|total\\s*(?:amount|payable|due)|bill\\s*amount|balance\\s*due)\\b");
    private static final Pattern TOTAL = Pattern.compile("\\btota[l1]\\b");
    private static final Pattern NOT_TOTAL = Pattern.compile(
            "sub\\s*-?\\s*tota[l1]|tota[l1]\\s*(?:qty|quantity|items?|savings?|discount|tax|gst|before)|tax\\s*tota[l1]|total\\s*no");
    private static final Pattern SKIP_ITEM = Pattern.compile(
            "tota[l1]|tax|gst|cgst|sgst|igst|vat|cess|service\\s*charge|discount|round|change|cash|card|upi|paid|payment|balance|tender|qty|rate|amount|invoice|bill\\s*no|date|time|table|gstin|phone|tel|thank");
    private static final Pattern HEADER_NOISE = Pattern.compile(
            "tax\\s*invoice|invoice|receipt|bill|gstin|gst|fssai|phone|tel|mob|date|time|order|table|cashier|welcome|thank|www\\.|http|@|\\bno\\b");

    private static final String MON = "(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*";
    private static final Pattern DMY = Pattern.compile("\\b(\\d{1,2})[/\\-.](\\d{1,2})[/\\-.](\\d{4}|\\d{2})\\b");
    private static final Pattern YMD = Pattern.compile("\\b(\\d{4})[/\\-.](\\d{1,2})[/\\-.](\\d{1,2})\\b");
    private static final Pattern D_MON_Y = Pattern.compile("\\b(\\d{1,2})(?:st|nd|rd|th)?[\\s\\-]*" + MON + "[\\s\\-,']*(\\d{4}|\\d{2})\\b");
    private static final Pattern MON_D_Y = Pattern.compile("\\b" + MON + "\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})\\b");
    private static final List<String> MONTHS = List.of("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec");

    private static final Map<String, List<String>> CATEGORY_WORDS = Map.of(
            "food", List.of("restaurant", "cafe", "café", "coffee", "kitchen", "dhaba", "pizza", "biryani", "bistro", "bakery", "eatery", "diner", "food", "bar & grill", "swiggy", "zomato"),
            "groceries", List.of("supermarket", "grocery", "groceries", "mart", "kirana", "fresh", "provision", "bigbasket", "dmart", "hypermarket"),
            "transport", List.of("fuel", "petrol", "diesel", "filling station", "uber", "ola", "metro", "taxi", "parking", "toll"),
            "health", List.of("pharmacy", "medical", "chemist", "clinic", "hospital", "diagnostic", "medicos"),
            "travel", List.of("airline", "airways", "railway", "irctc", "travels", "bus ticket"),
            "stay", List.of("hotel", "resort", "homestay", "hostel", " inn", "lodge"),
            "entertainment", List.of("cinema", "cinemas", "movie", "theatre", "multiplex", "bowling", "games"),
            "utilities", List.of("electricity", "broadband", "water supply", "gas agency", "recharge"),
            "shopping", List.of("fashion", "apparel", "footwear", "electronics", "lifestyle", "store", "mall"));

    public static Result parse(String rawText, LocalDate today) {
        String text = rawText == null ? "" : rawText.replace('\u00A0', ' ').replace("\r", "");
        if (text.length() > 20_000) text = text.substring(0, 20_000);
        List<String> lines = new ArrayList<>();
        for (String l : text.split("\n")) {
            String t = l.strip().replaceAll("\\s{2,}", "  ");
            if (!t.isEmpty()) lines.add(t);
        }
        String currency = currency(text);
        int digits = Currencies.supported(currency == null ? "INR" : currency) ? Currencies.digits(currency == null ? "INR" : currency) : 2;

        Long total = null;
        boolean labelled = false;
        int bestRank = 0;
        for (int i = 0; i < lines.size(); i++) {
            String lower = lines.get(i).toLowerCase(Locale.ROOT);
            if (NOT_TOTAL.matcher(lower).find()) continue;
            int rank = STRONG_TOTAL.matcher(lower).find() ? 2 : TOTAL.matcher(lower).find() ? 1 : 0;
            if (rank == 0 || rank < bestRank) continue;
            Long v = lastAmount(lines.get(i), digits, true);
            if (v == null && i + 1 < lines.size()) v = lastAmount(lines.get(i + 1), digits, true);   // value wrapped to the next line
            if (v != null && v > 0) {
                total = v;
                bestRank = rank;
                labelled = true;
            }
        }
        if (total == null) {   // no labelled total: the largest amount written with decimals is usually it
            for (String l : lines) {
                Matcher m = MONEY.matcher(l);
                while (m.find()) {
                    if (m.group(2) == null) continue;
                    long v = toMinor(m.group(1), m.group(2), digits);
                    if (total == null || v > total) total = v;
                }
            }
        }

        List<Item> items = new ArrayList<>();
        for (String l : lines) {
            if (items.size() >= 40) break;
            String lower = l.toLowerCase(Locale.ROOT);
            if (SKIP_ITEM.matcher(lower).find()) continue;
            Matcher m = MONEY.matcher(l);
            int start = -1;
            String whole = null, frac = null;
            while (m.find()) {
                if (start < 0) start = m.start();
                whole = m.group(1);
                frac = m.group(2);
            }
            if (whole == null || frac == null || start <= 0) continue;
            String name = cleanName(l.substring(0, start));
            if (name == null) continue;
            long v = toMinor(whole, frac, digits);
            if (v <= 0 || (total != null && v > total)) continue;
            items.add(new Item(name, v));
        }

        String merchant = merchant(lines);
        return new Result(merchant, date(text.toLowerCase(Locale.ROOT), today), total, currency,
                category((merchant == null ? "" : merchant) + "\n" + text), items, labelled,
                text.length() > 4000 ? text.substring(0, 4000) : text);
    }

    static String currency(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (text.contains("₹") || lower.matches("(?s).*\\b(rs\\.?|inr|gstin|cgst|sgst|igst)\\b.*")) return "INR";
        if (text.contains("€") || lower.contains("eur")) return "EUR";
        if (text.contains("£") || lower.contains("gbp")) return "GBP";
        if (lower.contains("usd") || lower.contains("us$")) return "USD";
        if (text.contains("$")) return "USD";
        return null;
    }

    private static Long lastAmount(String line, int digits, boolean allowWhole) {
        Matcher m = MONEY.matcher(line);
        Long last = null;
        while (m.find()) {
            if (m.group(2) == null && !allowWhole) continue;
            if (m.group(2) == null && m.group(1).length() > 7) continue;   // a long digit run is a number, not money
            last = toMinor(m.group(1), m.group(2), digits);
        }
        return last;
    }

    static long toMinor(String whole, String frac, int digits) {
        BigDecimal v = new BigDecimal(whole.replace(",", "") + (frac == null ? "" : "." + frac));
        return v.movePointRight(digits).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
    }

    private static String cleanName(String raw) {
        String s = raw.replaceAll("^[\\s\\d#.*:)-]+", "")             // leading item codes, bullets
                .replaceAll("[\\s\\d.,xX@*]+$", "")                    // trailing qty / rate columns
                .replaceAll("\\s*[(\\[][\\s\\d.,xX]*[)\\]]?$", "")      // a pack size like "(12)", or what's left of one
                .replaceAll("[|_~=]+", " ").replaceAll("\\s{2,}", " ").strip();
        long letters = s.chars().filter(Character::isLetter).count();
        if (letters < 2 || letters < s.length() / 2) return null;
        return s.length() > 60 ? s.substring(0, 60) : s;
    }

    private static String merchant(List<String> lines) {
        for (int i = 0; i < Math.min(6, lines.size()); i++) {
            String l = lines.get(i).replaceAll("[|_~=*#]+", " ").strip();
            String lower = l.toLowerCase(Locale.ROOT);
            if (HEADER_NOISE.matcher(lower).find()) continue;
            if (l.matches(".*\\d{4,}.*")) continue;   // phone numbers, addresses with PIN codes
            long letters = l.chars().filter(Character::isLetter).count();
            if (letters < 3 || letters < l.length() * 0.6) continue;
            String name = l.equals(l.toUpperCase(Locale.ROOT)) ? titleCase(l) : l;
            return name.length() > 60 ? name.substring(0, 60).strip() : name;
        }
        return null;
    }

    private static String titleCase(String s) {
        StringBuilder sb = new StringBuilder();
        for (String w : s.toLowerCase(Locale.ROOT).split(" ")) {
            if (w.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    static LocalDate date(String lower, LocalDate today) {
        List<LocalDate> found = new ArrayList<>();
        Matcher m = YMD.matcher(lower);
        while (m.find()) add(found, i(m.group(1)), i(m.group(2)), i(m.group(3)));
        m = DMY.matcher(lower);
        while (m.find()) {
            int a = i(m.group(1)), b = i(m.group(2)), y = year(m.group(3));
            if (b > 12 && a <= 12) add(found, y, a, b);   // clearly month-first (US style)
            else add(found, y, b, a);                      // otherwise day-first, as on Indian and European bills
        }
        m = D_MON_Y.matcher(lower);
        while (m.find()) add(found, year(m.group(3)), MONTHS.indexOf(m.group(2)) + 1, i(m.group(1)));
        m = MON_D_Y.matcher(lower);
        while (m.find()) add(found, i(m.group(3)), MONTHS.indexOf(m.group(1)) + 1, i(m.group(2)));
        for (LocalDate d : found)
            if (!d.isAfter(today.plusDays(1)) && d.isAfter(today.minusYears(3))) return d;
        return null;
    }

    private static void add(List<LocalDate> out, int y, int mo, int d) {
        try {
            out.add(LocalDate.of(y, mo, d));
        } catch (DateTimeException ignored) {
            // not a real date
        }
    }

    private static int year(String y) { return y.length() == 2 ? 2000 + i(y) : i(y); }

    private static int i(String s) { return Integer.parseInt(s); }

    static String category(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String cat : List.of("food", "groceries", "health", "transport", "travel", "stay", "entertainment", "utilities", "shopping"))
            for (String w : CATEGORY_WORDS.get(cat))
                if (lower.contains(w)) return cat;
        return null;
    }
}
