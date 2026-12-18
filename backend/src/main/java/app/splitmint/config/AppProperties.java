package app.splitmint.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "splitmint")
public record AppProperties(
        String baseUrl,
        String mailFrom,
        boolean mailEnabled,
        String encryptionKey,
        boolean secureCookies,
        String uploadDir,
        boolean devMode) {
}
