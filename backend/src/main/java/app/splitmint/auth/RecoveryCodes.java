package app.splitmint.auth;

import app.splitmint.common.Tokens;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** One-time backup codes for when the authenticator app is lost. Only hashes are stored. */
@Component
public class RecoveryCodes {
    private static final String ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";   // no 0/o/1/l/i
    private final JdbcClient jdbc;

    public RecoveryCodes(JdbcClient jdbc) { this.jdbc = jdbc; }

    public List<String> regenerate(UUID userId) {
        jdbc.sql("DELETE FROM recovery_codes WHERE user_id = ?").param(userId).update();
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < 10; k++) {
                if (k == 5) sb.append('-');
                sb.append(ALPHABET.charAt(Tokens.randomInt(ALPHABET.length())));
            }
            codes.add(sb.toString());
            jdbc.sql("INSERT INTO recovery_codes(user_id, code_hash) VALUES (?, ?)")
                    .params(userId, Tokens.sha256Hex(normalize(sb.toString()))).update();
        }
        return codes;
    }

    public boolean use(UUID userId, String code) {
        String n = normalize(code);
        if (n.length() != 10) return false;
        return jdbc.sql("UPDATE recovery_codes SET used_at = now() WHERE user_id = ? AND code_hash = ? AND used_at IS NULL")
                .params(userId, Tokens.sha256Hex(n)).update() == 1;
    }

    public void deleteAll(UUID userId) {
        jdbc.sql("DELETE FROM recovery_codes WHERE user_id = ?").param(userId).update();
    }

    public int remaining(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM recovery_codes WHERE user_id = ? AND used_at IS NULL").param(userId).query(Integer.class).single();
    }

    private static String normalize(String code) {
        return code == null ? "" : code.toLowerCase().replaceAll("[^a-z0-9]", "");
    }
}
