package app.splitmint.groups;

import app.splitmint.security.CurrentUser;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InviteController {
    private final InviteService invites;

    public InviteController(InviteService invites) { this.invites = invites; }

    @GetMapping("/api/groups/{id}/invite-link")
    public InviteService.LinkStatus status(@PathVariable UUID id) { return invites.status(CurrentUser.id(), id); }

    /** Makes a new join link; any older link for the table stops working. The token is shown only now. */
    @PostMapping("/api/groups/{id}/invite-link")
    public InviteService.NewLink create(@PathVariable UUID id) { return invites.create(CurrentUser.id(), id); }

    @DeleteMapping("/api/groups/{id}/invite-link")
    public ResponseEntity<Void> revoke(@PathVariable UUID id) {
        invites.revoke(CurrentUser.id(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/invites/{token}")
    public InviteService.Preview preview(@PathVariable String token) { return invites.preview(CurrentUser.id(), token); }

    @PostMapping("/api/invites/{token}/join")
    public Map<String, UUID> join(@PathVariable String token) { return Map.of("groupId", invites.join(CurrentUser.id(), token)); }
}
