package app.splitmint.expenses;

import java.util.Optional;

/** Decides a file's type from its first bytes, never from the name or the browser's Content-Type. */
public final class FileSniffer {
    private FileSniffer() {}

    public static Optional<String> detect(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) return Optional.of("image/jpeg");
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) return Optional.of("image/png");
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') return Optional.of("application/pdf");
        return Optional.empty();
    }
}
