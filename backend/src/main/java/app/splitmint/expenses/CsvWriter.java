package app.splitmint.expenses;

import java.util.List;

/** Minimal RFC 4180 CSV with protection against spreadsheet formula injection. */
public final class CsvWriter {
    private CsvWriter() {}

    public static String cell(String v) {
        if (v == null) return "";
        // A cell starting with = + - @ (or tab/CR) can run as a formula in Excel/Sheets. Prefix with '.
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 && !v.matches("-?\\d+(\\.\\d+)?")) v = "'" + v;
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) v = "\"" + v.replace("\"", "\"\"") + "\"";
        return v;
    }

    public static String row(List<String> cells) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(cell(cells.get(i)));
        }
        return sb.append("\r\n").toString();
    }
}
