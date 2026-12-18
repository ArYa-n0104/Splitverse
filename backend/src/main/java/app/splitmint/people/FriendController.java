package app.splitmint.people;

import app.splitmint.activity.ActivityService;
import app.splitmint.balances.BalanceService;
import app.splitmint.common.ApiException;
import app.splitmint.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class FriendController {
    private final PeopleService people;
    private final UserRepository users;
    private final BalanceService balances;
    private final Access access;
    private final ActivityService activity;

    public FriendController(PeopleService people, UserRepository users, BalanceService balances, Access access, ActivityService activity) {
        this.people = people;
        this.users = users;
        this.balances = balances;
        this.access = access;
        this.activity = activity;
    }

    public record AddFriendRequest(@NotBlank @Size(max = 254) String email, @Size(max = 80) String name) {}
    public record Person(UserSummary user, boolean friend, List<BalanceService.Amount> balance) {}
    public record Totals(String currency, long owedToMe, long iOwe) {}
    public record Dashboard(List<Totals> totals, List<Person> people) {}

    /** Friends plus anyone I have an open balance with (e.g. someone else added us to the same group). */
    @GetMapping("/friends")
    public List<Person> friends() {
        UUID me = CurrentUser.id();
        Map<UUID, List<BalanceService.Amount>> bal = balances.balancesByPerson(me);
        Set<UUID> friendIds = new LinkedHashSet<>(people.friendIds(me));
        Set<UUID> all = new LinkedHashSet<>(friendIds);
        all.addAll(bal.keySet());
        List<Person> out = new ArrayList<>();
        for (UserSummary u : users.summaries(all)) out.add(new Person(u, friendIds.contains(u.id()), bal.getOrDefault(u.id(), List.of())));
        return out;
    }

    @PostMapping("/friends")
    @Transactional
    public Person add(@Valid @RequestBody AddFriendRequest r) {
        UUID me = CurrentUser.id();
        UUID id = people.findOrInvite(me, r.email(), r.name(), "as a friend");
        boolean already = access.areFriends(me, id);
        people.befriend(me, id);
        if (!already)
            activity.record(me, "FRIEND_ADDED", null, null,
                    users.require(me).displayName() + " and " + users.require(id).displayName() + " are now friends on Splitmint", List.of(id));
        return new Person(users.summary(id), true, balances.balancesByPerson(me).getOrDefault(id, List.of()));
    }

    @GetMapping("/friends/{id}")
    public Person get(@PathVariable UUID id) {
        UUID me = CurrentUser.id();
        if (!access.isConnected(me, id) || me.equals(id)) throw ApiException.notFound("Person");
        return new Person(users.summary(id), access.areFriends(me, id), balances.balancesByPerson(me).getOrDefault(id, List.of()));
    }

    @DeleteMapping("/friends/{id}")
    public ResponseEntity<Void> remove(@PathVariable UUID id) {
        UUID me = CurrentUser.id();
        if (!access.areFriends(me, id)) throw ApiException.notFound("Friend");
        if (!balances.balancesByPerson(me).getOrDefault(id, List.of()).isEmpty())
            throw ApiException.conflict("not_settled", "Settle up before removing this friend");
        people.unfriend(me, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/dashboard")
    public Dashboard dashboard() {
        List<Person> ppl = friends();
        Map<String, long[]> t = new java.util.TreeMap<>();
        for (Person p : ppl)
            for (BalanceService.Amount a : p.balance()) {
                long[] x = t.computeIfAbsent(a.currency(), k -> new long[2]);
                if (a.amount() > 0) x[0] += a.amount(); else x[1] += -a.amount();
            }
        List<Totals> totals = new ArrayList<>();
        t.forEach((c, x) -> totals.add(new Totals(c, x[0], x[1])));
        return new Dashboard(totals, ppl.stream().filter(p -> !p.balance().isEmpty()).toList());
    }
}
