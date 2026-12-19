package app.splitmint.groups;

import app.splitmint.activity.ActivityService;
import app.splitmint.balances.BalanceService;
import app.splitmint.common.ApiException;
import app.splitmint.common.Currencies;
import app.splitmint.common.Validation;
import app.splitmint.expenses.CsvWriter;
import app.splitmint.people.Access;
import app.splitmint.people.PeopleService;
import app.splitmint.people.UserRepository;
import app.splitmint.people.UserSummary;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GroupService {
    private final BudgetService budgets;
    static final Set<String> KINDS = Set.of("HOME", "TRIP", "COUPLE", "WORK", "OTHER");
    private final JdbcClient jdbc;
    private final Access access;
    private final PeopleService people;
    private final UserRepository users;
    private final BalanceService balances;
    private final ActivityService activity;

    public GroupService(JdbcClient jdbc, Access access, PeopleService people, UserRepository users,
                        BalanceService balances, ActivityService activity, BudgetService budgets) {
        this.budgets = budgets;
        this.jdbc = jdbc;
        this.access = access;
        this.people = people;
        this.users = users;
        this.balances = balances;
        this.activity = activity;
    }

    public record NewMember(String email, String name) {}
    public record GroupRow(UUID id, String name, String kind, String defaultCurrency, boolean simplifyDebts,
                           UUID createdBy, OffsetDateTime createdAt, boolean editApproval, boolean tripMode) {}
    public record GroupListItem(UUID id, String name, String kind, String defaultCurrency, int memberCount,
                                List<BalanceService.Amount> myBalance) {}
    public record Member(UUID userId, String role) {}
    public record GroupDetail(GroupRow group, List<Member> members, List<UserSummary> people,
                              List<BalanceService.Debt> debts, Map<String, Map<UUID, Long>> net,
                              List<BalanceService.Amount> myBalance, boolean iAmOwner, BudgetService.Budget budget) {}

    @Transactional
    public UUID create(UUID me, String rawName, String kind, String currency, List<NewMember> members) {
        String name = Validation.text(rawName, 80, true, "group name");
        String k = kind == null ? "OTHER" : kind.toUpperCase();
        if (!KINDS.contains(k)) throw ApiException.badRequest("invalid_kind", "Unknown group type");
        String cur = currency == null ? users.require(me).defaultCurrency() : Currencies.require(currency);
        if (members != null && members.size() > 50) throw ApiException.badRequest("too_many", "Add at most 50 people at once");
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO expense_groups(id, name, kind, default_currency, created_by) VALUES (?,?,?,?,?)")
                .params(id, name, k, cur, me).update();
        jdbc.sql("INSERT INTO group_members(group_id, user_id, role) VALUES (?,?,'OWNER')").params(id, me).update();
        activity.record(me, "GROUP_CREATED", id, null, users.require(me).displayName() + " created the group " + name, List.of(me));
        if (members != null) for (NewMember m : members) addMemberInternal(me, id, name, m.email(), m.name());
        return id;
    }

    public List<GroupListItem> list(UUID me) {
        record R(UUID id, String name, String kind, String defaultCurrency, int memberCount) {}
        Map<UUID, List<BalanceService.Amount>> mine = balances.myGroupNets(me);
        List<GroupListItem> out = new ArrayList<>();
        jdbc.sql("""
                SELECT g.id, g.name, g.kind, g.default_currency,
                       (SELECT count(*) FROM group_members x WHERE x.group_id = g.id) AS member_count
                FROM expense_groups g JOIN group_members gm ON gm.group_id = g.id
                WHERE gm.user_id = ? AND g.deleted_at IS NULL ORDER BY g.created_at DESC""")
                .param(me).query(R.class).list()
                .forEach(r -> out.add(new GroupListItem(r.id(), r.name(), r.kind(), r.defaultCurrency(), r.memberCount(),
                        mine.getOrDefault(r.id(), List.of()))));
        return out;
    }

    public GroupDetail detail(UUID me, UUID id) {
        access.requireGroupMember(id, me);
        GroupRow g = row(id);
        List<Member> members = jdbc.sql("SELECT user_id, role FROM group_members WHERE group_id = ? ORDER BY joined_at")
                .param(id).query(Member.class).list();
        List<BalanceService.Debt> debts = balances.groupDebts(id, g.simplifyDebts());
        Map<String, Map<UUID, Long>> net = balances.groupNet(id);
        List<BalanceService.Amount> mine = new ArrayList<>();
        net.forEach((cur, m) -> { long v = m.getOrDefault(me, 0L); if (v != 0) mine.add(new BalanceService.Amount(cur, v)); });
        Set<UUID> ids = new LinkedHashSet<>();
        members.forEach(m -> ids.add(m.userId()));
        debts.forEach(d -> { ids.add(d.from()); ids.add(d.to()); });
        net.values().forEach(m -> ids.addAll(m.keySet()));   // includes people who left with history
        return new GroupDetail(g, members, users.summaries(ids), debts, net, mine, access.isGroupOwner(id, me), budgets.status(id));
    }

    @Transactional
    public void update(UUID me, UUID id, String rawName, String kind, String currency, Boolean simplify, Boolean editApproval,
                       Boolean tripMode) {
        access.requireGroupMember(id, me);
        if (editApproval != null && editApproval != row(id).editApproval()) {
            // A safeguard any member could switch off would protect nobody, so only the owner changes it.
            if (!access.isGroupOwner(id, me))
                throw ApiException.forbidden("Only the person who made this table can change whether edits need approval");
            jdbc.sql("UPDATE expense_groups SET edit_approval = ? WHERE id = ?").params(editApproval, id).update();
        }
        String name = Validation.text(rawName, 80, false, "group name");
        String k = kind == null ? null : kind.toUpperCase();
        if (k != null && !KINDS.contains(k)) throw ApiException.badRequest("invalid_kind", "Unknown group type");
        String cur = currency == null ? null : Currencies.require(currency);
        jdbc.sql("""
                UPDATE expense_groups SET name = COALESCE(?, name), kind = COALESCE(?, kind),
                       default_currency = COALESCE(?, default_currency), simplify_debts = COALESCE(?, simplify_debts),
                       convert_to_home = COALESCE(?, convert_to_home)
                WHERE id = ?""").params(name, k, cur, simplify, tripMode, id).update();
        GroupRow g = row(id);
        activity.record(me, "GROUP_UPDATED", id, null, users.require(me).displayName() + " updated the group settings for " + g.name(),
                access.groupMemberIds(id));
    }

    @Transactional
    public UUID addMember(UUID me, UUID id, String email, String name) {
        access.requireGroupMember(id, me);
        if (access.groupMemberIds(id).size() >= 100) throw ApiException.badRequest("group_full", "Groups can have up to 100 people");
        return addMemberInternal(me, id, row(id).name(), email, name);
    }

    private UUID addMemberInternal(UUID me, UUID groupId, String groupName, String email, String name) {
        UUID uid = people.findOrInvite(me, email, name, "to the group \"" + groupName + "\"");
        int n = jdbc.sql("INSERT INTO group_members(group_id, user_id, role) VALUES (?,?,'MEMBER') ON CONFLICT DO NOTHING")
                .params(groupId, uid).update();
        people.befriend(me, uid);
        if (n == 1)
            activity.record(me, "MEMBER_ADDED", groupId, null,
                    users.require(me).displayName() + " added " + users.require(uid).displayName() + " to " + groupName,
                    access.groupMemberIds(groupId));
        return uid;
    }

    /** Leave a group, or (as owner) remove someone. Only allowed once that person is settled up. */
    @Transactional
    public void removeMember(UUID me, UUID id, UUID userId) {
        access.requireGroupMember(id, me);
        if (!me.equals(userId) && !access.isGroupOwner(id, me))
            throw ApiException.forbidden("Only the group owner can remove other people");
        if (!access.isGroupMember(id, userId)) throw ApiException.notFound("Member");
        GroupRow g = row(id);
        boolean settled = balances.groupDebts(id, g.simplifyDebts()).stream()
                .noneMatch(d -> d.from().equals(userId) || d.to().equals(userId));
        if (!settled) throw ApiException.conflict("not_settled", "Settle up first: there's still money owed to or by this person in the group");
        boolean wasOwner = access.isGroupOwner(id, userId);
        jdbc.sql("DELETE FROM group_members WHERE group_id = ? AND user_id = ?").params(id, userId).update();
        if (wasOwner) {   // hand ownership to the longest-standing member
            jdbc.sql("""
                    UPDATE group_members SET role = 'OWNER' WHERE group_id = ? AND user_id =
                      (SELECT user_id FROM group_members WHERE group_id = ? ORDER BY joined_at LIMIT 1)""").params(id, id).update();
        }
        String who = users.require(userId).displayName();
        List<UUID> audience = new ArrayList<>(access.groupMemberIds(id));
        audience.add(userId);
        activity.record(me, me.equals(userId) ? "MEMBER_LEFT" : "MEMBER_REMOVED", id, null,
                me.equals(userId) ? who + " left " + g.name() : users.require(me).displayName() + " removed " + who + " from " + g.name(),
                audience);
        if (access.groupMemberIds(id).isEmpty()) jdbc.sql("UPDATE expense_groups SET deleted_at = now() WHERE id = ?").param(id).update();
    }

    @Transactional
    public void delete(UUID me, UUID id) {
        access.requireGroupMember(id, me);
        if (!access.isGroupOwner(id, me)) throw ApiException.forbidden("Only the group owner can delete the group");
        boolean settled = balances.groupNet(id).values().stream().allMatch(m -> m.values().stream().allMatch(v -> v == 0));
        if (!settled) throw ApiException.conflict("not_settled", "Everyone needs to be settled up before the group can be deleted");
        List<UUID> audience = access.groupMemberIds(id);
        jdbc.sql("UPDATE expense_groups SET deleted_at = now() WHERE id = ?").param(id).update();
        activity.record(me, "GROUP_DELETED", id, null, users.require(me).displayName() + " deleted the group " + row(id).name(), audience);
    }

    /** CSV of every live expense with each person's net effect (paid minus owed) in their own column. */
    public String exportCsv(UUID me, UUID id) {
        access.requireGroupMember(id, me);
        record E(UUID id, LocalDate expenseDate, String description, String category, String kind, String currency, long totalMinor) {}
        record L(UUID expenseId, UUID userId, long amountMinor) {}
        List<E> rows = jdbc.sql("SELECT id, expense_date, description, category, kind, currency, total_minor FROM expenses "
                + "WHERE group_id = ? AND deleted_at IS NULL ORDER BY expense_date, created_at").param(id).query(E.class).list();
        Map<UUID, Map<UUID, Long>> net = new HashMap<>();
        jdbc.sql("SELECT p.expense_id, p.user_id, p.amount_minor FROM expense_payers p JOIN expenses e ON e.id = p.expense_id WHERE e.group_id = ?")
                .param(id).query(L.class).list().forEach(l -> net.computeIfAbsent(l.expenseId(), k -> new HashMap<>()).merge(l.userId(), l.amountMinor(), Long::sum));
        jdbc.sql("SELECT s.expense_id, s.user_id, s.amount_minor FROM expense_shares s JOIN expenses e ON e.id = s.expense_id WHERE e.group_id = ?")
                .param(id).query(L.class).list().forEach(l -> net.computeIfAbsent(l.expenseId(), k -> new HashMap<>()).merge(l.userId(), -l.amountMinor(), Long::sum));
        Set<UUID> ids = new LinkedHashSet<>(access.groupMemberIds(id));
        net.values().forEach(m -> ids.addAll(m.keySet()));
        List<UserSummary> people = users.summaries(ids);

        StringBuilder sb = new StringBuilder();
        List<String> header = new ArrayList<>(List.of("Date", "Description", "Category", "Type", "Currency", "Total"));
        people.forEach(p -> header.add(p.displayName()));
        sb.append(CsvWriter.row(header));
        for (E e : rows) {
            List<String> cells = new ArrayList<>(List.of(e.expenseDate().toString(), e.description(), e.category(),
                    e.kind().equals("PAYMENT") ? "Payment" : "Expense", e.currency(), plain(e.currency(), e.totalMinor())));
            for (UserSummary p : people) cells.add(plain(e.currency(), net.getOrDefault(e.id(), Map.of()).getOrDefault(p.id(), 0L)));
            sb.append(CsvWriter.row(cells));
        }
        return sb.toString();
    }

    private static String plain(String currency, long minor) {
        return Currencies.format(currency, minor).substring(4);
    }

    GroupRow row(UUID id) {
        return jdbc.sql("SELECT id, name, kind, default_currency, simplify_debts, created_by, created_at, edit_approval, convert_to_home AS trip_mode FROM expense_groups WHERE id = ?")
                .param(id).query(GroupRow.class).single();
    }
}
