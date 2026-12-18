package app.splitmint.expenses;

import app.splitmint.activity.ActivityService;
import app.splitmint.balances.PairwiseLedger;
import app.splitmint.common.ApiException;
import app.splitmint.common.Currencies;
import app.splitmint.common.Validation;
import app.splitmint.expenses.ExpenseDtos.*;
import app.splitmint.people.Access;
import app.splitmint.people.UserRepository;
import app.splitmint.people.UserSummary;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExpenseService {
    public static final int PAGE_SIZE = 30;

    private final JdbcClient jdbc;
    private final Access access;
    private final UserRepository users;
    private final ActivityService activity;
    private final ReceiptStorage storage;

    public ExpenseService(JdbcClient jdbc, Access access, UserRepository users, ActivityService activity, ReceiptStorage storage) {
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
        this.activity = activity;
        this.storage = storage;
    }

    record Row(UUID id, UUID groupId, String kind, String description, String category, String currency, long totalMinor,
               String splitType, LocalDate expenseDate, String notes, String repeatInterval, LocalDate nextRepeatOn,
               UUID recurringSourceId, UUID receiptId, UUID createdBy, OffsetDateTime createdAt, OffsetDateTime updatedAt,
               OffsetDateTime deletedAt, long version) {}

    private record Validated(String description, String category, String currency, long total, LocalDate date, String notes,
                             SplitType type, Repeat repeat, Map<UUID, Long> paid, Map<UUID, Long> owed, Map<UUID, Long> inputs) {}

    private static final String COLS = "id, group_id, kind, description, category, currency, total_minor, split_type, expense_date, notes, "
            + "repeat_interval, next_repeat_on, recurring_source_id, receipt_id, created_by, created_at, updated_at, deleted_at, version";

    // ------------------------------------------------------------------ reads

    Optional<Row> find(UUID id) {
        return jdbc.sql("SELECT " + COLS + " FROM expenses WHERE id = ?").param(id).query(Row.class).optional();
    }

    /** Loads an expense the user may see, or 404s. Group expenses: any current member. Others: anyone involved. */
    Row loadVisible(UUID me, UUID id) {
        Row e = find(id).orElseThrow(() -> ApiException.notFound("Expense"));
        boolean ok = e.groupId() != null ? access.isGroupMember(e.groupId(), me) : isParticipant(id, me);
        if (!ok) throw ApiException.notFound("Expense");
        return e;
    }

    private boolean isParticipant(UUID expenseId, UUID me) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM expense_payers WHERE expense_id = :e AND user_id = :me)
                    OR EXISTS (SELECT 1 FROM expense_shares WHERE expense_id = :e AND user_id = :me)""")
                .param("e", expenseId).param("me", me).query(Boolean.class).single();
    }

    public ExpenseDetail get(UUID me, UUID id) {
        Row e = loadVisible(me, id);
        List<Line> payers = jdbc.sql("SELECT user_id, amount_minor, NULL::bigint AS input_value FROM expense_payers WHERE expense_id = ? ORDER BY amount_minor DESC")
                .param(id).query(Line.class).list();
        List<Line> shares = jdbc.sql("SELECT user_id, amount_minor, input_value FROM expense_shares WHERE expense_id = ? ORDER BY amount_minor DESC")
                .param(id).query(Line.class).list();
        List<Comment> comments = jdbc.sql("""
                SELECT id, author_id, body, created_at, author_id = :me AS mine FROM comments
                WHERE expense_id = :e AND deleted_at IS NULL ORDER BY created_at""")
                .param("e", id).param("me", me).query(Comment.class).list();
        ReceiptInfo receipt = e.receiptId() == null ? null :
                jdbc.sql("SELECT content_type, size_bytes FROM receipts WHERE id = ?").param(e.receiptId()).query(ReceiptInfo.class).single();
        Set<UUID> ids = new LinkedHashSet<>();
        payers.forEach(l -> ids.add(l.userId()));
        shares.forEach(l -> ids.add(l.userId()));
        comments.forEach(c -> ids.add(c.authorId()));
        ids.add(e.createdBy());
        return new ExpenseDetail(e.id(), e.kind(), e.description(), e.category(), e.currency(), e.totalMinor(), e.expenseDate(),
                e.notes(), SplitType.valueOf(e.splitType()), e.groupId(), groupName(e.groupId()), payers, shares,
                e.repeatInterval(), e.nextRepeatOn(), e.recurringSourceId(), receipt, comments, e.createdBy(),
                e.createdAt(), e.updatedAt(), e.deletedAt(), e.version(), users.summaries(ids));
    }

    /** Lists expenses visible to me, optionally only one group's, or only ones shared with one person. */
    public ExpensePage list(UUID me, UUID groupId, UUID friendId, boolean includeDeleted, int page) {
        StringBuilder where = new StringBuilder(Access.EXPENSE_VISIBLE);
        Map<String, Object> p = new HashMap<>();
        p.put("me", me);
        if (groupId != null) {
            access.requireGroupMember(groupId, me);
            where.append(" AND e.group_id = :g");
            p.put("g", groupId);
        }
        if (friendId != null) {
            where.append("""
                     AND (EXISTS (SELECT 1 FROM expense_payers x WHERE x.expense_id = e.id AND x.user_id = :f)
                          OR EXISTS (SELECT 1 FROM expense_shares x WHERE x.expense_id = e.id AND x.user_id = :f))
                     AND (EXISTS (SELECT 1 FROM expense_payers x WHERE x.expense_id = e.id AND x.user_id = :me)
                          OR EXISTS (SELECT 1 FROM expense_shares x WHERE x.expense_id = e.id AND x.user_id = :me))""");
            p.put("f", friendId);
        }
        if (!includeDeleted) where.append(" AND e.deleted_at IS NULL");
        return page(where.toString(), p, Math.max(page, 0));
    }

    public ExpensePage search(UUID me, String q) {
        String query = Validation.text(q, 100, true, "search");
        Map<String, Object> p = new HashMap<>();
        p.put("me", me);
        p.put("q", Validation.likePattern(query));
        return page(Access.EXPENSE_VISIBLE + " AND e.deleted_at IS NULL AND (lower(e.description) LIKE :q ESCAPE '\\' OR lower(coalesce(e.notes,'')) LIKE :q ESCAPE '\\')", p, 0);
    }

    private ExpensePage page(String where, Map<String, Object> params, int page) {
        var spec = jdbc.sql("""
                SELECT e.id, e.kind, e.description, e.category, e.currency, e.total_minor, e.expense_date AS date,
                       e.group_id, g.name AS group_name, NULL AS payer_ids,
                       COALESCE((SELECT amount_minor FROM expense_payers WHERE expense_id = e.id AND user_id = :me), 0) AS my_paid,
                       COALESCE((SELECT amount_minor FROM expense_shares WHERE expense_id = e.id AND user_id = :me), 0) AS my_owed,
                       e.receipt_id IS NOT NULL AS has_receipt,
                       (SELECT count(*) FROM comments c WHERE c.expense_id = e.id AND c.deleted_at IS NULL) AS comment_count,
                       e.repeat_interval AS repeat, e.deleted_at
                FROM expenses e LEFT JOIN expense_groups g ON g.id = e.group_id
                WHERE %s
                ORDER BY e.expense_date DESC, e.created_at DESC
                LIMIT :limit OFFSET :offset""".formatted(where));
        for (var en : params.entrySet()) spec = spec.param(en.getKey(), en.getValue());
        List<ExpenseSummary> rows = new ArrayList<>(spec.param("limit", PAGE_SIZE + 1).param("offset", page * PAGE_SIZE)
                .query(ExpenseSummary.class).list());
        boolean more = rows.size() > PAGE_SIZE;
        if (more) rows = rows.subList(0, PAGE_SIZE);
        if (rows.isEmpty()) return new ExpensePage(List.of(), List.of(), false);

        List<UUID> ids = rows.stream().map(ExpenseSummary::id).toList();
        record P(UUID expenseId, UUID userId) {}
        Map<UUID, List<UUID>> payers = new HashMap<>();
        jdbc.sql("SELECT expense_id, user_id FROM expense_payers WHERE expense_id IN (:ids) AND amount_minor > 0 ORDER BY amount_minor DESC")
                .param("ids", ids).query(P.class).list()
                .forEach(x -> payers.computeIfAbsent(x.expenseId(), k -> new ArrayList<>()).add(x.userId()));
        Set<UUID> people = new LinkedHashSet<>();
        List<ExpenseSummary> out = new ArrayList<>();
        for (ExpenseSummary s : rows) {
            List<UUID> pay = payers.getOrDefault(s.id(), List.of());
            people.addAll(pay);
            out.add(new ExpenseSummary(s.id(), s.kind(), s.description(), s.category(), s.currency(), s.totalMinor(), s.date(),
                    s.groupId(), s.groupName(), pay, s.myPaid(), s.myOwed(), s.hasReceipt(), s.commentCount(), s.repeat(), s.deletedAt()));
        }
        // Payments name the receiver too.
        jdbc.sql("SELECT expense_id, user_id FROM expense_shares WHERE expense_id IN (:ids)").param("ids", ids)
                .query(P.class).list().forEach(x -> people.add(x.userId()));
        return new ExpensePage(out, users.summaries(people), more);
    }

    // ------------------------------------------------------------------ writes

    @Transactional
    public UUID create(UUID me, ExpenseRequest r, String idemKey) {
        UUID id = UUID.randomUUID();
        Validated v = validate(me, r, id);
        insert(id, r.groupId(), "EXPENSE", v, me, null);
        if (idemKey != null)
            jdbc.sql("INSERT INTO idempotency_keys(user_id, idem_key, expense_id) VALUES (?,?,?)").params(me, idemKey, id).update();
        activity.record(me, "EXPENSE_ADDED", r.groupId(), id,
                name(me) + " added \"" + v.description() + "\" (" + Currencies.format(v.currency(), v.total()) + ")" + inGroup(r.groupId()),
                audience(r.groupId(), v));
        return id;
    }

    public Optional<UUID> findByIdempotencyKey(UUID me, String key) {
        return jdbc.sql("SELECT expense_id FROM idempotency_keys WHERE user_id = ? AND idem_key = ?").params(me, key).query(UUID.class).optional();
    }

    @Transactional
    public void update(UUID me, UUID id, ExpenseRequest r) {
        Row e = loadVisible(me, id);
        if (e.deletedAt() != null) throw ApiException.conflict("deleted", "Restore this expense before editing it");
        if ("PAYMENT".equals(e.kind())) throw ApiException.badRequest("is_payment", "Payments can be deleted and recorded again, not edited");
        if (!java.util.Objects.equals(e.groupId(), r.groupId()))
            throw ApiException.badRequest("group_change", "An expense can't be moved to another group");
        if (r.version() == null) throw ApiException.badRequest("version_required", "Missing version");
        Validated v = validate(me, r, id);
        int n = jdbc.sql("""
                UPDATE expenses SET description = ?, category = ?, currency = ?, total_minor = ?, split_type = ?, expense_date = ?,
                       notes = ?, repeat_interval = ?, next_repeat_on = ?, updated_at = now(), version = version + 1
                WHERE id = ? AND version = ?""")
                .params(v.description(), v.category(), v.currency(), v.total(), v.type().name(), v.date(), v.notes(),
                        v.repeat().name(), nextRepeat(v.repeat(), v.date()), id, r.version())
                .update();
        if (n == 0) throw ApiException.conflict("stale_version", "Someone else changed this expense a moment ago. Reload to see their changes.");
        jdbc.sql("DELETE FROM expense_payers WHERE expense_id = ?").param(id).update();
        jdbc.sql("DELETE FROM expense_shares WHERE expense_id = ?").param(id).update();
        insertLines(id, v);
        writeLedger(id);
        activity.record(me, "EXPENSE_UPDATED", e.groupId(), id,
                name(me) + " updated \"" + v.description() + "\" (" + Currencies.format(v.currency(), v.total()) + ")" + inGroup(e.groupId()),
                audience(e.groupId(), v, participants(id)));
    }

    @Transactional
    public void delete(UUID me, UUID id) {
        Row e = loadVisible(me, id);
        if (e.deletedAt() != null) return;
        Set<UUID> involved = participants(id);
        jdbc.sql("UPDATE expenses SET deleted_at = now(), version = version + 1 WHERE id = ?").param(id).update();
        writeLedger(id);
        activity.record(me, "EXPENSE_DELETED", e.groupId(), id,
                name(me) + " deleted \"" + e.description() + "\"" + inGroup(e.groupId()), audienceFor(e.groupId(), involved));
    }

    @Transactional
    public void restore(UUID me, UUID id) {
        Row e = loadVisible(me, id);
        if (e.deletedAt() == null) return;
        Set<UUID> involved = participants(id);
        if (e.groupId() != null) {
            var members = new java.util.HashSet<>(access.groupMemberIds(e.groupId()));
            if (!members.containsAll(involved))
                throw ApiException.conflict("member_left", "Someone in this expense has left the group, so it can't be restored");
        }
        jdbc.sql("UPDATE expenses SET deleted_at = NULL, version = version + 1 WHERE id = ?").param(id).update();
        writeLedger(id);
        activity.record(me, "EXPENSE_RESTORED", e.groupId(), id,
                name(me) + " restored \"" + e.description() + "\"" + inGroup(e.groupId()), audienceFor(e.groupId(), involved));
    }

    /** Settle up: a payment is an expense with one payer and one person who "owes" it, so it cancels the debt. */
    @Transactional
    public UUID recordPayment(UUID me, PaymentRequest r, String idemKey) {
        if (r.fromUserId().equals(r.toUserId())) throw ApiException.badRequest("same_person", "Choose two different people");
        String currency = Currencies.require(r.currency());
        if (r.amountMinor() <= 0 || r.amountMinor() > Allocation.MAX_TOTAL) throw ApiException.badRequest("invalid_amount", "Enter an amount greater than zero");
        if (r.groupId() != null) {
            access.requireGroupMember(r.groupId(), me);
            var members = access.groupMemberIds(r.groupId());
            if (!members.contains(r.fromUserId()) || !members.contains(r.toUserId()))
                throw ApiException.badRequest("not_member", "Both people need to be in the group");
        } else {
            if (!me.equals(r.fromUserId()) && !me.equals(r.toUserId()))
                throw ApiException.badRequest("not_involved", "You can only record payments you made or received");
            UUID other = me.equals(r.fromUserId()) ? r.toUserId() : r.fromUserId();
            if (!access.isConnected(me, other)) throw ApiException.notFound("Person");
        }
        LocalDate date = checkDate(r.date() == null ? LocalDate.now() : r.date());
        Validated v = new Validated("Payment", "general", currency, r.amountMinor(), date,
                Validation.text(r.notes(), 1000, false, "note"), SplitType.EXACT, Repeat.NONE,
                Map.of(r.fromUserId(), r.amountMinor()), Map.of(r.toUserId(), r.amountMinor()), Map.of(r.toUserId(), r.amountMinor()));
        UUID id = UUID.randomUUID();
        insert(id, r.groupId(), "PAYMENT", v, me, null);
        if (idemKey != null)
            jdbc.sql("INSERT INTO idempotency_keys(user_id, idem_key, expense_id) VALUES (?,?,?)").params(me, idemKey, id).update();
        activity.record(me, "PAYMENT_RECORDED", r.groupId(), id,
                name(r.fromUserId()) + " paid " + name(r.toUserId()) + " " + Currencies.format(currency, r.amountMinor()) + inGroup(r.groupId()),
                audience(r.groupId(), v));
        return id;
    }

    // ------------------------------------------------------------------ comments & receipts

    @Transactional
    public void addComment(UUID me, UUID expenseId, String body) {
        Row e = loadVisible(me, expenseId);
        String text = Validation.text(body, 1000, true, "comment");
        jdbc.sql("INSERT INTO comments(expense_id, author_id, body) VALUES (?,?,?)").params(expenseId, me, text).update();
        String preview = text.length() > 60 ? text.substring(0, 57) + "..." : text;
        activity.record(me, "COMMENT_ADDED", e.groupId(), expenseId,
                name(me) + " commented on \"" + e.description() + "\": " + preview, audienceFor(e.groupId(), participants(expenseId)));
    }

    @Transactional
    public void deleteComment(UUID me, UUID commentId) {
        record C(UUID expenseId, UUID authorId) {}
        C c = jdbc.sql("SELECT expense_id, author_id FROM comments WHERE id = ? AND deleted_at IS NULL").param(commentId)
                .query(C.class).optional().orElseThrow(() -> ApiException.notFound("Comment"));
        loadVisible(me, c.expenseId());
        if (!c.authorId().equals(me)) throw ApiException.forbidden("You can only delete your own comments");
        jdbc.sql("UPDATE comments SET deleted_at = now() WHERE id = ?").param(commentId).update();
    }

    @Transactional
    public void attachReceipt(UUID me, UUID expenseId, byte[] data) {
        Row e = loadVisible(me, expenseId);
        if (e.deletedAt() != null) throw ApiException.conflict("deleted", "Restore this expense first");
        ReceiptStorage.Stored s = storage.store(data);
        UUID rid = UUID.randomUUID();
        jdbc.sql("INSERT INTO receipts(id, uploaded_by, content_type, size_bytes, sha256, storage_key) VALUES (?,?,?,?,?,?)")
                .params(rid, me, s.contentType(), s.size(), s.sha256(), s.storageKey()).update();
        jdbc.sql("UPDATE expenses SET receipt_id = ?, updated_at = now() WHERE id = ?").params(rid, expenseId).update();
        if (e.receiptId() != null) removeReceiptRow(e.receiptId());
        activity.record(me, "RECEIPT_ADDED", e.groupId(), expenseId,
                name(me) + " added a receipt to \"" + e.description() + "\"", audienceFor(e.groupId(), participants(expenseId)));
    }

    public record ReceiptFile(byte[] data, String contentType) {}

    public ReceiptFile receipt(UUID me, UUID expenseId) {
        Row e = loadVisible(me, expenseId);
        if (e.receiptId() == null) throw ApiException.notFound("Receipt");
        record R(String storageKey, String contentType) {}
        R r = jdbc.sql("SELECT storage_key, content_type FROM receipts WHERE id = ?").param(e.receiptId()).query(R.class).single();
        return new ReceiptFile(storage.read(r.storageKey()), r.contentType());
    }

    @Transactional
    public void removeReceipt(UUID me, UUID expenseId) {
        Row e = loadVisible(me, expenseId);
        if (e.receiptId() == null) return;
        jdbc.sql("UPDATE expenses SET receipt_id = NULL, updated_at = now() WHERE id = ?").param(expenseId).update();
        removeReceiptRow(e.receiptId());
    }

    private void removeReceiptRow(UUID receiptId) {
        String key = jdbc.sql("SELECT storage_key FROM receipts WHERE id = ?").param(receiptId).query(String.class).single();
        jdbc.sql("DELETE FROM receipts WHERE id = ? AND NOT EXISTS (SELECT 1 FROM expenses WHERE receipt_id = ?)").params(receiptId, receiptId).update();
        storage.delete(key);
    }

    // ------------------------------------------------------------------ recurring

    /** Creates the next copy of a repeating expense. Called by RecurringJob inside a locked transaction. */
    void createOccurrence(UUID templateId) {
        Row t = find(templateId).orElseThrow();
        Repeat repeat = Repeat.parse(t.repeatInterval());
        LocalDate on = t.nextRepeatOn();
        if (repeat == Repeat.NONE || on == null || t.deletedAt() != null) return;
        Map<UUID, Long> paid = lines("expense_payers", templateId);
        Map<UUID, Long> owed = lines("expense_shares", templateId);
        Set<UUID> involved = new LinkedHashSet<>(paid.keySet());
        involved.addAll(owed.keySet());
        if (t.groupId() != null && !(access.isGroupMember(t.groupId(), t.createdBy())
                && new java.util.HashSet<>(access.groupMemberIds(t.groupId())).containsAll(involved))) {
            // The group changed under the template; stop repeating rather than bill someone who left.
            jdbc.sql("UPDATE expenses SET repeat_interval = 'NONE', next_repeat_on = NULL WHERE id = ?").param(templateId).update();
            return;
        }
        Map<UUID, Long> inputs = new LinkedHashMap<>();
        jdbc.sql("SELECT user_id, amount_minor, input_value FROM expense_shares WHERE expense_id = ?").param(templateId)
                .query(Line.class).list().forEach(l -> inputs.put(l.userId(), l.inputValue()));
        Validated v = new Validated(t.description(), t.category(), t.currency(), t.totalMinor(), on, t.notes(),
                SplitType.valueOf(t.splitType()), Repeat.NONE, paid, owed, inputs);
        UUID id = UUID.randomUUID();
        insert(id, t.groupId(), "EXPENSE", v, t.createdBy(), templateId);
        jdbc.sql("UPDATE expenses SET next_repeat_on = ? WHERE id = ?").params(repeat.next(on), templateId).update();
        activity.record(t.createdBy(), "EXPENSE_REPEATED", t.groupId(), id,
                "Repeating expense \"" + t.description() + "\" (" + Currencies.format(t.currency(), t.totalMinor()) + ") was added for " + on + inGroup(t.groupId()),
                audience(t.groupId(), v));
    }

    // ------------------------------------------------------------------ internals

    private Validated validate(UUID me, ExpenseRequest r, UUID expenseId) {
        String description = Validation.text(r.description(), 140, true, "description");
        String category = Categories.require(r.category());
        String currency = Currencies.require(r.currency());
        String notes = Validation.text(r.notes(), 1000, false, "note");
        LocalDate date = checkDate(r.date());
        Repeat repeat = Repeat.parse(r.repeat());
        long total = r.totalMinor();
        if (total <= 0 || total > Allocation.MAX_TOTAL) throw ApiException.badRequest("invalid_amount", "Enter an amount greater than zero");

        Map<UUID, Long> paid = SplitCalculator.paid(total, r.payers().stream()
                .map(p -> new SplitCalculator.PayerInput(p.userId(), p.amountMinor())).toList());
        Map<UUID, Long> owedAll = SplitCalculator.owed(total, r.splitType(), r.shares().stream()
                .map(s -> new SplitCalculator.ShareInput(s.userId(), s.value())).toList(), expenseId.hashCode());

        Set<UUID> involved = new LinkedHashSet<>(paid.keySet());
        involved.addAll(owedAll.keySet());
        if (r.groupId() != null) {
            access.requireGroupMember(r.groupId(), me);
            if (!new java.util.HashSet<>(access.groupMemberIds(r.groupId())).containsAll(involved))
                throw ApiException.badRequest("not_member", "Everyone in the expense needs to be in the group");
        } else {
            if (!involved.contains(me))
                throw ApiException.badRequest("not_involved", "Expenses outside a group must include you");
            for (UUID u : involved)
                if (!access.areFriends(me, u)) throw ApiException.badRequest("not_friend", "Add people as friends before sharing an expense with them");
        }

        Map<UUID, Long> paid2 = new LinkedHashMap<>();
        paid.forEach((u, a) -> { if (a > 0) paid2.put(u, a); });
        Map<UUID, Long> owed = new LinkedHashMap<>();
        Map<UUID, Long> inputs = new LinkedHashMap<>();
        for (ShareDto s : r.shares()) {
            long a = owedAll.get(s.userId());
            if (a > 0 || r.splitType() == SplitType.EQUAL) {
                owed.put(s.userId(), a);
                inputs.put(s.userId(), r.splitType() == SplitType.EQUAL ? null : s.value());
            }
        }
        return new Validated(description, category, currency, total, date, notes, r.splitType(), repeat, paid2, owed, inputs);
    }

    private static LocalDate checkDate(LocalDate d) {
        if (d == null || d.isBefore(LocalDate.of(2000, 1, 1)) || d.isAfter(LocalDate.now().plusYears(1)))
            throw ApiException.badRequest("invalid_date", "Choose a date between 2000 and next year");
        return d;
    }

    private static LocalDate nextRepeat(Repeat r, LocalDate date) {
        if (r == Repeat.NONE) return null;
        LocalDate next = r.next(date);
        // Don't back-fill a long history if someone sets a repeating expense far in the past.
        while (next.isBefore(LocalDate.now().minusDays(1))) next = r.next(next);
        return next;
    }

    private void insert(UUID id, UUID groupId, String kind, Validated v, UUID createdBy, UUID sourceId) {
        jdbc.sql("""
                INSERT INTO expenses(id, group_id, kind, description, category, currency, total_minor, split_type, expense_date,
                                     notes, repeat_interval, next_repeat_on, recurring_source_id, created_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)""")
                .params(id, groupId, kind, v.description(), v.category(), v.currency(), v.total(), v.type().name(), v.date(),
                        v.notes(), v.repeat().name(), nextRepeat(v.repeat(), v.date()), sourceId, createdBy)
                .update();
        insertLines(id, v);
        writeLedger(id);
    }

    private void insertLines(UUID id, Validated v) {
        v.paid().forEach((u, a) -> jdbc.sql("INSERT INTO expense_payers(expense_id, user_id, amount_minor) VALUES (?,?,?)").params(id, u, a).update());
        v.owed().forEach((u, a) -> jdbc.sql("INSERT INTO expense_shares(expense_id, user_id, amount_minor, input_value) VALUES (?,?,?,?)")
                .params(id, u, a, v.inputs().get(u)).update());
    }

    /** Rebuilds this expense's rows in the pairwise ledger (empty if it's deleted). */
    void writeLedger(UUID id) {
        jdbc.sql("DELETE FROM ledger_entries WHERE expense_id = ?").param(id).update();
        Row e = find(id).orElseThrow();
        if (e.deletedAt() != null) return;
        for (PairwiseLedger.Edge edge : PairwiseLedger.edges(lines("expense_payers", id), lines("expense_shares", id))) {
            jdbc.sql("INSERT INTO ledger_entries(expense_id, group_id, debtor_id, creditor_id, currency, amount_minor) VALUES (?,?,?,?,?,?)")
                    .params(id, e.groupId(), edge.debtor(), edge.creditor(), e.currency(), edge.amount()).update();
        }
    }

    private Map<UUID, Long> lines(String table, UUID id) {
        Map<UUID, Long> m = new LinkedHashMap<>();
        jdbc.sql("SELECT user_id, amount_minor, NULL::bigint AS input_value FROM " + table + " WHERE expense_id = ?").param(id)
                .query(Line.class).list().forEach(l -> m.put(l.userId(), l.amountMinor()));
        return m;
    }

    private Set<UUID> participants(UUID id) {
        Set<UUID> s = new LinkedHashSet<>(lines("expense_payers", id).keySet());
        s.addAll(lines("expense_shares", id).keySet());
        return s;
    }

    private Collection<UUID> audience(UUID groupId, Validated v, Set<UUID> extra) {
        Set<UUID> s = new LinkedHashSet<>(v.paid().keySet());
        s.addAll(v.owed().keySet());
        s.addAll(extra);
        return audienceFor(groupId, s);
    }

    private Collection<UUID> audience(UUID groupId, Validated v) { return audience(groupId, v, Set.of()); }

    private Collection<UUID> audienceFor(UUID groupId, Collection<UUID> involved) {
        return groupId != null ? access.groupMemberIds(groupId) : involved;
    }

    private String name(UUID userId) { return users.require(userId).displayName(); }

    private String groupName(UUID groupId) {
        if (groupId == null) return null;
        return jdbc.sql("SELECT name FROM expense_groups WHERE id = ?").param(groupId).query(String.class).single();
    }

    private String inGroup(UUID groupId) { return groupId == null ? "" : " in " + groupName(groupId); }
}
