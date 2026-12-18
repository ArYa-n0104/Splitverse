package app.splitmint.common;

import java.util.Locale;
import java.util.regex.Pattern;

public final class Validation {
    // Pragmatic email check; the verification email is the real test.
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@<>()\\[\\]\\\\,;:\"]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$");

    private Validation() {}

    public static String email(String raw) {
        if (raw == null) throw ApiException.badRequest("invalid_email", "Enter a valid email address");
        String e = raw.trim().toLowerCase(Locale.ROOT);
        if (e.length() > 254 || !EMAIL.matcher(e).matches())
            throw ApiException.badRequest("invalid_email", "Enter a valid email address");
        return e;
    }

    /** Trims, collapses whitespace and strips control characters from free text. */
    public static String text(String raw, int max, boolean required, String field) {
        if (raw == null || raw.isBlank()) {
            if (required) throw ApiException.badRequest("invalid_" + field, "Please fill in the " + field);
            return null;
        }
        String s = raw.replaceAll("[\\p{Cc}&&[^\\n]]", "").strip();
        if (s.length() > max) throw ApiException.badRequest("invalid_" + field, "The " + field + " can be at most " + max + " characters");
        return s;
    }

    /** Escapes LIKE wildcards so a search for "100%" doesn't match everything. */
    public static String likePattern(String q) {
        return "%" + q.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
