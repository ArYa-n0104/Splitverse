package app.splitmint.people;

import java.util.UUID;

/** What other people may see about a user they share a group or friendship with. */
public record UserSummary(UUID id, String displayName, String email, boolean invited, boolean hasUpi) {}
