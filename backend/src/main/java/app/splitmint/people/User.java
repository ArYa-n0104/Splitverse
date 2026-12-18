package app.splitmint.people;

import java.time.OffsetDateTime;
import java.util.UUID;

public record User(UUID id, String email, String displayName, String passwordHash, String status,
                   String defaultCurrency, String totpSecretEnc, boolean totpEnabled, Long totpLastStep,
                   int failedLogins, OffsetDateTime lockedUntil) {
    public boolean active() { return "ACTIVE".equals(status); }
}
