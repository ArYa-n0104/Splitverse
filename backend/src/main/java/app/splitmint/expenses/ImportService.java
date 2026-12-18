package app.splitmint.expenses;

import app.splitmint.activity.ActivityService;
import app.splitmint.common.ApiException;
import app.splitmint.groups.BudgetService;
import app.splitmint.people.Access;
import app.splitmint.people.UserRepository;
import app.splitmint.people.UserSummary;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports a Splitwise CSV export into a table in two steps. The preview reads the file and saves
 * nothing. The person then matches each name in the file to someone in the table, and only the
 * commit, which reads the file again, writes anything. The same file can't be imported twice.
 */
@Service
public class ImportService {
    private final JdbcClient jdbc;
    private final Access access;
    private final UserRepository users;
    private final ExpenseService expenses;
    private final ActivityService activity;
    private final BudgetService budgets;

    public ImportService(JdbcClient jdbc, Access access, UserRepository users, ExpenseService expenses,
                         ActivityService activity, BudgetService budgets) {
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
        this.expenses = expenses;
        this.activity = activity;
        this.budgets = budgets;
    }

    /** A name from the file, whether any row uses it, and the member it most likely is (matched by name). */
    public record Person(String name, boolean used, UUID suggestedUserId) {}

    public record SampleRow(LocalDate date, String description, String category, String currency, long costMinor, boolean payment) {}

    public record Preview(String sha256, List<Person> people, int expenses, int payments, int skipped, List<String> currencies,
                          LocalDate from, LocalDate to, List<SampleRow> sample, boolean totalsChecked, boolean alreadyImported,
                          List<UserSummary> members) {}

    public record Result(UUID batchId, int expenses, int payments) {}

    public Preview preview(UUID me, UUID groupId, byte[] data) {
        access.requireGroupMember(groupId, me);
        SplitwiseCsv.Parsed p = SplitwiseCsv.parse(data);
        String sha = sha256(data);
        List<UUID> memberIds = access.groupMemberIds(groupId);
        List<UserSummary> members = users.summaries(memberIds);
        boolean[] used = used(p);
        List<Person> people = new ArrayList<>();
        for (int i = 0; i < p.names().size(); i++) people.add(new Person(p.names().get(i), used[i], suggest(p.names().get(i), members)));
        int payments = (int) p.rows().stream().filter(SplitwiseCsv.Row::payment).count();
        List<SampleRow> sample = p.rows().stream().limit(8).map(r -> new SampleRow(r.date(), r.description(),
                SplitwiseCsv.category(r.category()), r.currency(), r.costMinor(), r.payment())).toList();
        TreeSet<LocalDate> dates = new TreeSet<>();
        p.rows().forEach(r -> dates.add(r.date()));
        return new Preview(sha, people, p.rows().size() - payments, payments, p.skipped(),
                p.rows().stream().map(SplitwiseCsv.Row::currency).distinct().sorted().toList(), dates.first(), dates.last(),
                sample, p.totalsChecked(), alreadyImported(groupId, sha), members);
    }

    @Transactional
    public Result commit(UUID me, UUID groupId, byte[] data, Map<String, UUID> mapping) {
        access.requireGroupMember(groupId, me);
        SplitwiseCsv.Parsed p = SplitwiseCsv.parse(data);
        String sha = sha256(data);
        if (alreadyImported(groupId, sha)) throw ApiException.conflict("already_imported", "This file was already imported into this table");
        Set<UUID> members = new HashSet<>(access.groupMemberIds(groupId));
        boolean[] used = used(p);
        UUID[] who = new UUID[p.names().size()];
        Set<UUID> taken = new HashSet<>();
        for (int i = 0; i < who.length; i++) {
            if (!used[i]) continue;
            String name = p.names().get(i);
            UUID u = mapping == null ? null : mapping.get(name);
            if (u == null) throw ApiException.badRequest("unmapped", "Choose who \"" + name + "\" is in this table");
            if (!members.contains(u)) throw ApiException.badRequest("not_member", "Everyone you match needs to be in this table");
            if (!taken.add(u)) throw ApiException.badRequest("mapped_twice", "Two names from the file are matched to the same person");
            who[i] = u;
        }
        UUID batch = UUID.randomUUID();
        int payments = (int) p.rows().stream().filter(SplitwiseCsv.Row::payment).count();
        jdbc.sql("""
                INSERT INTO import_batches(id, group_id, source, file_sha256, imported_by, expenses, payments)
                VALUES (?,?,'SPLITWISE',?,?,?,?)""").params(batch, groupId, sha, me, p.rows().size() - payments, payments).update();
        for (SplitwiseCsv.Row r : p.rows()) {
            Map<UUID, Long> paid = new LinkedHashMap<>(), owed = new LinkedHashMap<>();
            long pos = 0, neg = 0;
            for (int i = 0; i < who.length; i++) {
                long n = r.nets()[i];
                if (n > 0) { paid.put(who[i], n); pos += n; }
                if (n < 0) { owed.put(who[i], -n); neg += -n; }
            }
            // Fold a rounding cent into the biggest share so paid and owed match exactly.
            if (pos != neg) {
                UUID biggest = owed.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
                if (biggest == null || owed.get(biggest) + (pos - neg) <= 0)
                    throw ApiException.badRequest("import_invalid", "Line " + r.line() + " doesn't add up");
                owed.merge(biggest, pos - neg, Long::sum);
            }
            boolean payment = r.payment() && paid.size() == 1 && owed.size() == 1;
            expenses.insertImported(me, groupId, batch, payment, payment ? "Payment" : r.description(),
                    payment ? "general" : SplitwiseCsv.category(r.category()), r.currency(), r.date(), paid, owed);
        }
        String table = jdbc.sql("SELECT name FROM expense_groups WHERE id = ?").param(groupId).query(String.class).single();
        activity.record(me, "IMPORTED", groupId, null,
                users.require(me).displayName() + " imported " + (p.rows().size() - payments) + " expenses and " + payments
                        + " payments from a Splitwise export into " + table, access.groupMemberIds(groupId));
        budgets.check(me, groupId);
        return new Result(batch, p.rows().size() - payments, payments);
    }

    private static boolean[] used(SplitwiseCsv.Parsed p) {
        boolean[] used = new boolean[p.names().size()];
        for (SplitwiseCsv.Row r : p.rows()) for (int i = 0; i < used.length; i++) used[i] |= r.nets()[i] != 0;
        return used;
    }

    private boolean alreadyImported(UUID groupId, String sha) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM import_batches WHERE group_id = ? AND file_sha256 = ?)")
                .params(groupId, sha).query(Boolean.class).single();
    }

    /** Suggests a member whose name matches exactly, or whose first name matches only one member. */
    static UUID suggest(String name, List<UserSummary> members) {
        String n = name.trim().toLowerCase();
        for (UserSummary m : members) if (m.displayName().trim().equalsIgnoreCase(n)) return m.id();
        String first = n.split("\\s+")[0];
        Map<String, List<UUID>> byFirst = new HashMap<>();
        for (UserSummary m : members) byFirst.computeIfAbsent(m.displayName().trim().toLowerCase().split("\\s+")[0], k -> new ArrayList<>()).add(m.id());
        List<UUID> hit = byFirst.get(first);
        return hit != null && hit.size() == 1 ? hit.get(0) : null;
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
