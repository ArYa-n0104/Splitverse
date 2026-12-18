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
        boolean devMode,
        /** With mail switched off, write each email to the server log so the owner can pass links on by hand. */
        boolean mailLog) {
}
