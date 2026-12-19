package app.splitmint.groups;

import app.splitmint.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/groups")
public class GroupController {
    private final BudgetService budgets;
    private final GroupService groups;

    public GroupController(GroupService groups, BudgetService budgets) {
        this.budgets = budgets; this.groups = groups; }

    public record CreateRequest(@NotBlank @Size(max = 80) String name, @Size(max = 16) String kind,
                                @Size(min = 3, max = 3) String defaultCurrency, @Size(max = 50) List<@Valid MemberRequest> members) {}
    public record MemberRequest(@NotBlank @Size(max = 254) String email, @Size(max = 80) String name) {}
    public record BudgetRequest(Long amountMinor, @Size(min = 3, max = 3) String currency) {}
    public record UpdateRequest(@Size(max = 80) String name, @Size(max = 16) String kind,
                                @Size(min = 3, max = 3) String defaultCurrency, Boolean simplifyDebts,
                                Boolean editApproval, Boolean tripMode) {}

    @GetMapping
    public List<GroupService.GroupListItem> list() { return groups.list(CurrentUser.id()); }

    @PostMapping
    public ResponseEntity<GroupService.GroupDetail> create(@Valid @RequestBody CreateRequest r) {
        UUID me = CurrentUser.id();
        List<GroupService.NewMember> members = r.members() == null ? List.of()
                : r.members().stream().map(m -> new GroupService.NewMember(m.email(), m.name())).toList();
        UUID id = groups.create(me, r.name(), r.kind(), r.defaultCurrency(), members);
        return ResponseEntity.status(HttpStatus.CREATED).body(groups.detail(me, id));
    }

    @GetMapping("/{id}")
    public GroupService.GroupDetail get(@PathVariable UUID id) { return groups.detail(CurrentUser.id(), id); }

    /** Sets the table's budget, or removes it when amountMinor is null. */
    @PutMapping("/{id}/budget")
    public GroupService.GroupDetail budget(@PathVariable UUID id, @RequestBody BudgetRequest r) {
        budgets.set(CurrentUser.id(), id, r.amountMinor(), r.currency());
        return groups.detail(CurrentUser.id(), id);
    }

    @PatchMapping("/{id}")
    public GroupService.GroupDetail update(@PathVariable UUID id, @Valid @RequestBody UpdateRequest r) {
        groups.update(CurrentUser.id(), id, r.name(), r.kind(), r.defaultCurrency(), r.simplifyDebts(), r.editApproval(), r.tripMode());
        return groups.detail(CurrentUser.id(), id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        groups.delete(CurrentUser.id(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/members")
    public GroupService.GroupDetail addMember(@PathVariable UUID id, @Valid @RequestBody MemberRequest r) {
        groups.addMember(CurrentUser.id(), id, r.email(), r.name());
        return groups.detail(CurrentUser.id(), id);
    }

    @DeleteMapping("/{id}/members/{userId}")
    public ResponseEntity<Void> removeMember(@PathVariable UUID id, @PathVariable UUID userId) {
        groups.removeMember(CurrentUser.id(), id, userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/export.csv")
    public ResponseEntity<byte[]> export(@PathVariable UUID id) {
        byte[] body = ("\uFEFF" + groups.exportCsv(CurrentUser.id(), id)).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("splitmint-group.csv").build().toString())
                .body(body);
    }
}
