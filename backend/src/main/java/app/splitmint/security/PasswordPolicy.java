package app.splitmint.security;

import app.splitmint.common.ApiException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * NIST SP 800-63B style: length over complexity rules, and no well-known passwords.
 * (No forced symbols/rotation - those make passwords weaker in practice.)
 */
@Component
public class PasswordPolicy {
    public static final int MIN = 10, MAX = 128;
    private final Set<String> common = new HashSet<>();

    public PasswordPolicy() {
        try (var in = getClass().getResourceAsStream("/common-passwords.txt")) {
            if (in != null) {
                new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines()
                        .map(String::trim).filter(s -> !s.isEmpty() && !s.startsWith("#"))
                        .forEach(s -> common.add(s.toLowerCase(Locale.ROOT)));
            }
        } catch (Exception ignored) {
            // the list is a bonus check; length rules still apply
        }
    }

    public void check(String password, String email, String displayName) {
        if (password == null || password.length() < MIN)
            throw ApiException.badRequest("weak_password", "Use at least " + MIN + " characters");
        if (password.length() > MAX)
            throw ApiException.badRequest("weak_password", "Use at most " + MAX + " characters");
        String lower = password.toLowerCase(Locale.ROOT);
        if (common.contains(lower))
            throw ApiException.badRequest("weak_password", "That password is too common. Try a short phrase only you would know");
        if (lower.chars().distinct().count() < 4)
            throw ApiException.badRequest("weak_password", "Use a few more different characters");
        if (email != null) {
            String local = email.split("@")[0].toLowerCase(Locale.ROOT);
            if (local.length() >= 4 && lower.contains(local))
                throw ApiException.badRequest("weak_password", "Your password shouldn't contain your email address");
        }
    }
}
