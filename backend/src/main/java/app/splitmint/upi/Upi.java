package app.splitmint.upi;

import app.splitmint.common.ApiException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * UPI deep links (the NPCI "upi://pay" format that every UPI app understands). Splitmint never sees
 * or moves money: the link only opens the payer's own UPI app with the payee and amount filled in.
 */
public final class Upi {
    /** handle@provider, e.g. meera.iyer@okhdfc or 9876543210@ybl. */
    private static final Pattern VPA = Pattern.compile("^[a-z0-9][a-z0-9._-]{1,63}@[a-z][a-z0-9]{1,31}$");
    /** Most UPI apps cap a single payment at 1,00,000 INR. */
    public static final long MAX_MINOR = 1_00_000_00L;

    private Upi() {}

    public static String normalizeVpa(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String v = raw.strip().toLowerCase(Locale.ROOT);
        if (!VPA.matcher(v).matches())
            throw ApiException.badRequest("invalid_upi_id", "Enter a UPI ID like name@bank");
        return v;
    }

    /** Builds upi://pay?pa=..&pn=..&am=..&cu=INR&tn=.. with every value percent-encoded. */
    public static String payUri(String vpa, String payeeName, long amountMinor, String note) {
        if (amountMinor <= 0) throw ApiException.badRequest("invalid_amount", "Enter an amount above zero");
        if (amountMinor > MAX_MINOR)
            throw ApiException.badRequest("upi_limit", "UPI payments are usually capped at ₹1,00,000. Pay in parts, or record a bank transfer.");
        String amount = (amountMinor / 100) + "." + String.format("%02d", amountMinor % 100);
        StringBuilder sb = new StringBuilder("upi://pay?pa=").append(enc(vpa))
                .append("&pn=").append(enc(clip(payeeName, 50)))
                .append("&am=").append(amount)
                .append("&cu=INR");
        if (note != null && !note.isBlank()) sb.append("&tn=").append(enc(clip(note, 50)));
        return sb.toString();
    }

    private static String clip(String s, int max) {
        String clean = s.replaceAll("[\\p{Cc}]", " ").strip();
        return clean.length() <= max ? clean : clean.substring(0, max);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
