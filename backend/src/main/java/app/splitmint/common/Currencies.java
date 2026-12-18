package app.splitmint.common;

import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The currencies Splitmint supports and how many minor-unit digits each one has (INR 2, JPY 0, KWD 3). */
public final class Currencies {
    public record Info(String code, String name, int digits) {}

    private static final List<String> CODES = List.of(
            "INR", "USD", "EUR", "GBP", "AED", "AUD", "CAD", "SGD", "JPY", "CNY", "HKD", "CHF", "SEK", "NOK",
            "DKK", "NZD", "ZAR", "BRL", "MXN", "THB", "MYR", "IDR", "PHP", "KRW", "LKR", "NPR", "BDT", "PKR",
            "SAR", "QAR", "KWD", "BHD", "OMR", "TRY", "PLN", "CZK", "HUF", "ILS", "EGP", "KES", "NGN", "VND");

    private static final Map<String, Info> INFO = new LinkedHashMap<>();
    static {
        for (String c : CODES) {
            Currency cur = Currency.getInstance(c);
            INFO.put(c, new Info(c, cur.getDisplayName(java.util.Locale.ENGLISH), Math.max(0, cur.getDefaultFractionDigits())));
        }
    }

    private Currencies() {}

    public static List<Info> all() { return List.copyOf(INFO.values()); }

    public static boolean supported(String code) { return code != null && INFO.containsKey(code); }

    public static String require(String code) {
        if (!supported(code)) throw ApiException.badRequest("unsupported_currency", "That currency isn't supported");
        return code;
    }

    public static int digits(String code) { return INFO.get(code).digits(); }

    /** Formats minor units for emails, CSV and activity text, e.g. 123456 INR -> "INR 1234.56". */
    public static String format(String code, long minor) {
        int d = digits(code);
        String sign = minor < 0 ? "-" : "";
        long abs = Math.abs(minor);
        if (d == 0) return code + " " + sign + abs;
        long pow = (long) Math.pow(10, d);
        return code + " " + sign + (abs / pow) + "." + String.format("%0" + d + "d", abs % pow);
    }
}
