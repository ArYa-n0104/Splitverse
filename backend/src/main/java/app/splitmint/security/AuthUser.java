package app.splitmint.security;

import java.io.Serializable;
import java.security.Principal;
import java.util.UUID;

/** The signed-in person, kept in the server-side session. getName() is the id, which Spring Session indexes. */
public record AuthUser(UUID id, String email) implements Principal, Serializable {
    @Override
    public String getName() { return id.toString(); }
}
