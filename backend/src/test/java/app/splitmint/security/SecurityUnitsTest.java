package app.splitmint.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.splitmint.common.ApiException;
import app.splitmint.common.Validation;
import app.splitmint.config.AppProperties;
import app.splitmint.expenses.CsvWriter;
import app.splitmint.expenses.FileSniffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class SecurityUnitsTest {

    /** Test vectors from RFC 6238 appendix B (SHA-1, 8 digits). */
    @Test
    void totpMatchesRfc6238() {
        byte[] secret = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        assertThat(Totp.code(secret, Totp.stepAt(59), 8)).isEqualTo("94287082");
        assertThat(Totp.code(secret, Totp.stepAt(1111111109), 8)).isEqualTo("07081804");
        assertThat(Totp.code(secret, Totp.stepAt(1111111111), 8)).isEqualTo("14050471");
        assertThat(Totp.code(secret, Totp.stepAt(1234567890), 8)).isEqualTo("89005924");
        assertThat(Totp.code(secret, Totp.stepAt(2000000000), 8)).isEqualTo("69279037");
        assertThat(Totp.code(secret, Totp.stepAt(20000000000L), 8)).isEqualTo("65353130");
    }

    @Test
    void totpAllowsOneStepOfDriftOnly() {
        byte[] secret = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        long now = 1_700_000_000L;
        String code = Totp.code(secret, Totp.stepAt(now), 6);
        assertThat(Totp.verify(secret, code, now)).isEqualTo(Totp.stepAt(now));
        assertThat(Totp.verify(secret, code, now + 30)).isEqualTo(Totp.stepAt(now));
        assertThat(Totp.verify(secret, code, now + 90)).isEqualTo(-1);
        assertThat(Totp.verify(secret, "12345", now)).isEqualTo(-1);
        assertThat(Totp.verify(secret, "abcdef", now)).isEqualTo(-1);
    }

    @Test
    void base32RoundTrips() {
        byte[] data = new byte[20];
        new java.security.SecureRandom().nextBytes(data);
        assertThat(Totp.fromBase32(Totp.base32(data))).isEqualTo(data);
    }

    @Test
    void csvNeutralisesFormulas() {
        assertThat(CsvWriter.cell("=HYPERLINK(\"http://x\")")).startsWith("\"'=");
        assertThat(CsvWriter.cell("+1")).isEqualTo("'+1");
        assertThat(CsvWriter.cell("@SUM(A1)")).isEqualTo("'@SUM(A1)");
        assertThat(CsvWriter.cell("-12.50")).isEqualTo("-12.50");
        assertThat(CsvWriter.cell("a,b")).isEqualTo("\"a,b\"");
        assertThat(CsvWriter.row(List.of("x", "say \"hi\""))).isEqualTo("x,\"say \"\"hi\"\"\"\r\n");
    }

    @Test
    void uploadsAreCheckedByContentNotName() {
        assertThat(FileSniffer.detect(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0})).contains("image/jpeg");
        assertThat(FileSniffer.detect(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})).contains("image/png");
        assertThat(FileSniffer.detect("%PDF-1.7".getBytes())).contains("application/pdf");
        assertThat(FileSniffer.detect("<svg onload=alert(1)>".getBytes())).isEmpty();
        assertThat(FileSniffer.detect("<html><script>".getBytes())).isEmpty();
        assertThat(FileSniffer.detect(new byte[0])).isEmpty();
    }

    @Test
    void secretsAreEncryptedWithFreshNonces() {
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        CryptoBox box = new CryptoBox(props(key, false));
        String a = box.encrypt("JBSWY3DPEHPK3PXP"), b = box.encrypt("JBSWY3DPEHPK3PXP");
        assertThat(a).isNotEqualTo(b);
        assertThat(box.decrypt(a)).isEqualTo("JBSWY3DPEHPK3PXP");
        String tampered = Base64.getEncoder().encodeToString(flipLast(Base64.getDecoder().decode(a)));
        assertThatThrownBy(() -> box.decrypt(tampered)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesToStartWithoutAKeyOutsideDevMode() {
        assertThatThrownBy(() -> new CryptoBox(props(null, false))).hasMessageContaining("APP_ENCRYPTION_KEY");
        assertThatThrownBy(() -> new CryptoBox(props(Base64.getEncoder().encodeToString(new byte[16]), false))).hasMessageContaining("32 bytes");
    }

    @Test
    void passwordPolicy() {
        PasswordPolicy p = new PasswordPolicy();
        p.check("a long passphrase 42", "asha@example.com", "Asha");
        assertThatThrownBy(() -> p.check("short", "a@b.co", "A")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> p.check("password123", "a@b.co", "A")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> p.check("asha@example.com", "asha@example.com", "Asha")).isInstanceOf(ApiException.class);
    }

    @Test
    void inputCleaning() {
        assertThat(Validation.email("  Asha@Example.COM ")).isEqualTo("asha@example.com");
        assertThatThrownBy(() -> Validation.email("not-an-email")).isInstanceOf(ApiException.class);
        assertThat(Validation.text("hi\u0000\u0007 there\nfriend", 80, true, "x")).isEqualTo("hi there\nfriend");
        assertThat(Validation.likePattern("50%_off\\")).isEqualTo("%50\\%\\_off\\\\%");
    }

    private static byte[] flipLast(byte[] b) { b[b.length - 1] ^= 1; return b; }

    private static AppProperties props(String key, boolean dev) {
        return new AppProperties("http://localhost", "x@y.z", false, key, false, "/tmp", dev, false);
    }
}
