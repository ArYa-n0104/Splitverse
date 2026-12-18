package app.splitmint;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Lets a host such as Neon or Render hand over one connection string,
 * postgresql://user:password@host/db?sslmode=require, in DATABASE_URL. It is turned into the JDBC
 * address, user and password that Spring expects. DB_URL, when set, wins, so nothing changes for setups
 * that already use it. The password never appears in the JDBC address or in logs.
 */
final class DatabaseUrl {
    private DatabaseUrl() {}

    static void apply(Map<String, String> env, BiConsumer<String, String> set) {
        String raw = env.get("DATABASE_URL");
        if (raw == null || raw.isBlank() || has(env, "DB_URL")) return;
        Parsed p = parse(raw.trim());
        set.accept("spring.datasource.url", p.jdbcUrl());
        if (p.user() != null) set.accept("spring.datasource.username", p.user());
        if (p.password() != null) set.accept("spring.datasource.password", p.password());
    }

    record Parsed(String jdbcUrl, String user, String password) {}

    static Parsed parse(String raw) {
        URI u;
        try {
            u = URI.create(raw);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("DATABASE_URL is not a valid address");
        }
        if (!"postgres".equals(u.getScheme()) && !"postgresql".equals(u.getScheme()))
            throw new IllegalArgumentException("DATABASE_URL must start with postgresql://");
        if (u.getHost() == null) throw new IllegalArgumentException("DATABASE_URL has no host");
        String user = null, password = null;
        if (u.getRawUserInfo() != null) {
            String[] parts = u.getRawUserInfo().split(":", 2);
            user = decode(parts[0]);
            if (parts.length > 1) password = decode(parts[1]);
        }
        String db = u.getRawPath() == null || u.getRawPath().length() <= 1 ? "postgres" : u.getRawPath().substring(1);
        StringBuilder q = new StringBuilder();
        boolean ssl = false;
        if (u.getRawQuery() != null) {
            for (String kv : u.getRawQuery().split("&")) {
                if (kv.isEmpty()) continue;
                String key = kv.split("=", 2)[0];
                // libpq-only options the Java driver doesn't know; Neon adds channel_binding by default.
                if (key.equals("channel_binding")) continue;
                if (key.equals("sslmode")) ssl = true;
                q.append(q.isEmpty() ? "?" : "&").append(kv);
            }
        }
        if (!ssl) q.append(q.isEmpty() ? "?" : "&").append("sslmode=require");
        // Neon's pooled address goes through PgBouncer in transaction mode, which can't keep
        // server-side prepared statements between transactions.
        if (u.getHost().contains("-pooler")) q.append("&prepareThreshold=0");
        String port = u.getPort() > 0 ? ":" + u.getPort() : "";
        return new Parsed("jdbc:postgresql://" + u.getHost() + port + "/" + db + q, user, password);
    }

    private static boolean has(Map<String, String> env, String key) {
        String v = env.get(key);
        return v != null && !v.isBlank();
    }

    /** Percent-decoding only: in the user part of an address a plus sign is a plus sign, not a space. */
    private static String decode(String s) { return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8); }
}
