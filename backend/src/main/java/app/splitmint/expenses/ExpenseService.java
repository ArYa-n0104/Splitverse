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
import tools.jackson.databind.json.JsonMapper;

@Service
public class ExpenseService {
    private final app.splitmint.groups.BudgetService budgets;
    public static final int PAGE_SIZE = 30;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;
    private final Access access;
    private final UserRepository users;
    private final ActivityService activity;
    private final ReceiptStorage storage;

    public ExpenseService(JdbcClient jdbc, Access access, UserRepository users, ActivityService activity, ReceiptStorage storage,
                          app.splitmint.groups.BudgetService budgets) {
        this.budgets = budgets;
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
        this.activity = activity;
        this.storage = storage;
    }

    record Row(UUID id, UUID groupId, String kind, String description, String category, String currency, long totalMinor,
               String splitType, LocalDate expenseDate, String notes, String repeatInterval, LocalDate nextRepeatOn,
               UUID recurringSourceId, UUID receiptId, UUID createdBy, OffsetDateTime createdAt, OffsetDateTime updatedAt,
               OffsetDateTime deletedAt, long version, String paymentMethod, String paymentStatus) {}

    private record Validated(String description, String category, String currency, long total, LocalDate date, String notes,
                             SplitType type, Repeat repeat, Map<UUID, Long> paid, Map<UUID, Long> owed, Map<UUID, Long> inputs) {}

    private static final String COLS = "id, group_id, kind, description, category, currency, total_minor, split_type, expense_date, notes, "
            + "repeat_interval, next_repeat_on, recurring_source_id, receipt_id, created_by, created_at, updated_at, deleted_at, version, payment_method, payment_status";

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
                e.createdAt(), e.updatedAt(), e.deletedAt(), e.version(), users.summaries(ids),
                e.paymentMethod(), e.paymentStatus(), openChange(me, id), conversion(id));
    }

    private Conversion conversion(UUID id) {
        record F(String fxCurrency, Long fxTotalMinor, java.math.BigDecimal fxRate, LocalDate fxRateDate, String fxSource) {}
        F f = jdbc.sql("SELECT fx_currency, fx_total_minor, fx_rate, fx_rate_date, fx_source FROM expenses WHERE id = ?")
                .param(id).query(F.class).single();
        return f.fxCurrency() == null ? null
                : new Conversion(f.fxCurrency(), f.fxTotalMinor(), f.fxRate().stripTrailingZeros().toPlainString(), f.fxRateDate(), f.fxSource());
    }

    /**
     * Trip mode. The client converts every amount into the table's currency, so balances and settling up work
     * as usual; here we check that the converted total really is the original times the rate, and keep both.
     */
    private void checkConversion(ExpenseRequest r) {
        Conversion c = r.conversion();
        if (c == null) return;
        if (r.groupId() == null) throw ApiException.badRequest("conversion_needs_table", "Converting currencies is part of a table's trip mode");
        record G(String defaultCurrency, boolean convertToHome) {}
        G g = jdbc.sql("SELECT default_currency, convert_to_home FROM expense_groups WHERE id = ?").param(r.groupId()).query(G.class).single();
        if (!g.convertToHome()) throw ApiException.badRequest("trip_mode_off", "Turn on trip mode for this table first");
        if (!g.defaultCurrency().equals(r.currency()))
            throw ApiException.badRequest("conversion_currency", "Converted expenses are kept in the table's currency, " + g.defaultCurrency());
        String from = Currencies.require(c.currency());
        if (from.equals(r.currency())) throw ApiException.badRequest("conversion_currency", "Pick a different currency to convert from");
        java.math.BigDecimal rate = FxService.parseRate(c.rate());
        long expected = FxService.convert(c.totalMinor(), from, r.currency(), rate);
        if (expected != r.totalMinor())
            throw ApiException.badRequest("conversion_mismatch", "The converted amount doesn't match the rate. Try again.");
        if (c.source() != null && !List.of("frankfurter", "manual").contains(c.source()))
            throw ApiException.badRequest("conversion_source", "Unknown rate source");
    }

    private void saveConversion(UUID id, ExpenseRequest r) {
        Conversion c = r.conversion();
        jdbc.sql("UPDATE expenses SET fx_currency = ?, fx_total_minor = ?, fx_rate = ?, fx_rate_date = ?, fx_source = ? WHERE id = ?")
                .params(c == null ? null : c.currency(), c == null ? null : c.totalMinor(),
                        c == null ? null : FxService.parseRate(c.rate()), c == null ? null : (c.rateDate() == null ? r.date() : c.rateDate()),
                        c == null ? null : (c.source() == null ? "manual" : c.source()), id)
                .update();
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
                       e.repeat_interval AS repeat, e.deleted_at, e.payment_status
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
                    s.groupId(), s.groupName(), pay, s.myPaid(), s.myOwed(), s.hasReceipt(), s.commentCount(), s.repeat(), s.deletedAt(), s.paymentStatus()));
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
        checkConversion(r);
        insert(id, r.groupId(), "EXPENSE", v, me, null);
        saveConversion(id, r);
        revision(id, "ADDED", me, null, describe(snap(v)));
        if (idemKey != null)
            jdbc.sql("INSERT INTO idempotency_keys(user_id, idem_key, expense_id) VALUES (?,?,?)").params(me, idemKey, id).update();
        activity.record(me, "EXPENSE_ADDED", r.groupId(), id,
                name(me) + " added \"" + v.description() + "\" (" + Currencies.format(v.currency(), v.total()) + ")" + inGroup(r.groupId()),
                audience(r.groupId(), v));
        budgets.check(me, r.groupId());
        return id;
    }

    public Optional<UUID> findByIdempotencyKey(UUID me, String key) {
        return jdbc.sql("SELECT expense_id FROM idempotency_keys WHERE user_id = ? AND idem_key = ?").params(me, key).query(UUID.class).optional();
    }

    /**
     * Edits an expense. Returns the change request instead when the table asks for edits to be
     * approved; the expense itself then stays as it was until someone else who is affected approves.
     */
    @Transactional
    public PendingChange update(UUID me, UUID id, ExpenseRequest r) {
        Row e = loadVisible(me, id);
        if (e.deletedAt() != null) throw ApiException.conflict("deleted", "Restore this expense before editing it");
        if ("PAYMENT".equals(e.kind())) throw ApiException.badRequest("is_payment", "Payments can be deleted and recorded again, not edited");
        if (!java.util.Objects.equals(e.groupId(), r.groupId()))
            throw ApiException.badRequest("group_change", "An expense can't be moved to another group");
        if (r.version() == null) throw ApiException.badRequest("version_required", "Missing version");
        if (r.version() != e.version()) throw stale();
        requireNoOpenChange(id);
        Validated v = validate(me, r, id);
        checkConversion(r);
        Snap before = snap(id);
        List<String> changes = diff(before, snap(v));
        if (changes.isEmpty()) {
            saveConversion(id, r);
            return null;
        }
        Set<UUID> affected = new LinkedHashSet<>(before.paid().keySet());
        affected.addAll(before.owed().keySet());
        affected.addAll(v.paid().keySet());
        affected.addAll(v.owed().keySet());
        if (needsApproval(e.groupId(), me, affected)) {
            String payload = JSON.writeValueAsString(r);
            return requestChange(me, e, "EDIT", payload, changes);
        }
        applyUpdate(me, e, r.version(), v, before, changes, null);
        saveConversion(id, r);
        return null;
    }

    private void applyUpdate(UUID actor, Row e, long version, Validated v, Snap before, List<String> changes, UUID approvedBy) {
        UUID id = e.id();
        int n = jdbc.sql("""
                UPDATE expenses SET description = ?, category = ?, currency = ?, total_minor = ?, split_type = ?, expense_date = ?,
                       notes = ?, repeat_interval = ?, next_repeat_on = ?, updated_at = now(), version = version + 1
                WHERE id = ? AND version = ?""")
                .params(v.description(), v.category(), v.currency(), v.total(), v.type().name(), v.date(), v.notes(),
                        v.repeat().name(), nextRepeat(v.repeat(), v.date()), id, version)
                .update();
        if (n == 0) throw stale();
        Set<UUID> before_ = new LinkedHashSet<>(before.paid().keySet());
        before_.addAll(before.owed().keySet());
        jdbc.sql("DELETE FROM expense_payers WHERE expense_id = ?").param(id).update();
        jdbc.sql("DELETE FROM expense_shares WHERE expense_id = ?").param(id).update();
        insertLines(id, v);
        writeLedger(id);
        revision(id, "EDITED", actor, approvedBy, changes);
        String by = approvedBy == null ? name(actor) : name(approvedBy) + " approved " + name(actor) + "'s change and";
        activity.record(approvedBy == null ? actor : approvedBy, "EXPENSE_UPDATED", e.groupId(), id,
                by + " changed \"" + v.description() + "\"" + inGroup(e.groupId()) + ": " + summary(changes),
                audience(e.groupId(), v, before_));   // people taken out of the split hear about it too
        budgets.check(actor, e.groupId());
    }

    @Transactional
    public PendingChange delete(UUID me, UUID id) {
        Row e = loadVisible(me, id);
        if (e.deletedAt() != null) return null;
        requireNoOpenChange(id);
        if (needsApproval(e.groupId(), me, participants(id)))
            return requestChange(me, e, "DELETE", null, List.of("Delete this " + ("PAYMENT".equals(e.kind()) ? "payment" : "expense")));
        applyDelete(me, e, null);
        return null;
    }

    private void applyDelete(UUID actor, Row e, UUID approvedBy) {
        UUID id = e.id();
        Set<UUID> involved = participants(id);
        jdbc.sql("UPDATE expenses SET deleted_at = now(), version = version + 1 WHERE id = ?").param(id).update();
        writeLedger(id);
        revision(id, "DELETED", actor, approvedBy, List.of("Deleted"));
        String by = approvedBy == null ? name(actor) : name(approvedBy) + " approved " + name(actor) + "'s request and";
        activity.record(approvedBy == null ? actor : approvedBy, "EXPENSE_DELETED", e.groupId(), id,
                by + " deleted \"" + e.description() + "\"" + inGroup(e.groupId()), audienceFor(e.groupId(), involved));
        budgets.check(actor, e.groupId());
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
        revision(id, "RESTORED", me, null, List.of("Restored"));
        activity.record(me, "EXPENSE_RESTORED", e.groupId(), id,
                name(me) + " restored \"" + e.description() + "\"" + inGroup(e.groupId()), audienceFor(e.groupId(), involved));
        budgets.check(me, e.groupId());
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
        boolean upi = "UPI".equalsIgnoreCase(r.method());
        if (r.method() != null && !upi && !"OTHER".equalsIgnoreCase(r.method()))
            throw ApiException.badRequest("invalid_method", "Payment method must be UPI or OTHER");
        if (upi) {
            if (!"INR".equals(currency)) throw ApiException.badRequest("upi_inr_only", "UPI payments are in rupees only");
            if (!me.equals(r.fromUserId())) throw ApiException.badRequest("upi_payer_only", "Only the person who paid can mark a UPI payment");
        }
        // A UPI payment is marked by the payer, and the app can't see the bank. It waits for the
        // person who got the money to confirm it. A payment marked by the receiver counts at once.
        String status = upi && !me.equals(r.toUserId()) ? "PENDING" : "CONFIRMED";
        UUID id = UUID.randomUUID();
        insert(id, r.groupId(), "PAYMENT", v, me, null);
        jdbc.sql("UPDATE expenses SET payment_method = ?, payment_status = ? WHERE id = ?").params(upi ? "UPI" : "OTHER", status, id).update();
        writeLedger(id);
        revision(id, "ADDED", me, null, List.of(name(r.fromUserId()) + " paid " + name(r.toUserId()) + " "
                + Currencies.format(currency, r.amountMinor()) + (upi ? " by UPI" : "")));
        if (idemKey != null)
            jdbc.sql("INSERT INTO idempotency_keys(user_id, idem_key, expense_id) VALUES (?,?,?)").params(me, idemKey, id).update();
        String amount = Currencies.format(currency, r.amountMinor());
        if ("PENDING".equals(status))
            activity.record(me, "PAYMENT_PENDING", r.groupId(), id,
                    name(r.fromUserId()) + " says they paid " + name(r.toUserId()) + " " + amount + " by UPI" + inGroup(r.groupId())
                            + ". It counts once " + name(r.toUserId()) + " confirms it.",
                    audience(r.groupId(), v));
        else
            activity.record(me, "PAYMENT_RECORDED", r.groupId(), id,
                    name(r.fromUserId()) + " paid " + name(r.toUserId()) + " " + amount + inGroup(r.groupId()),
                    audience(r.groupId(), v));
        return id;
    }

    /** Pending and disputed payments I sent or should confirm, newest first. */
    public List<PendingPayment> pendingPayments(UUID me) {
        return jdbc.sql("""
                SELECT e.id, e.group_id, g.name AS group_name, e.currency, e.total_minor AS amount_minor, e.expense_date AS date,
                       p.user_id AS from_user_id, s.user_id AS to_user_id, e.payment_status AS status, e.created_at,
                       uf.display_name AS from_name, ut.display_name AS to_name
                FROM expenses e
                JOIN expense_payers p ON p.expense_id = e.id
                JOIN expense_shares s ON s.expense_id = e.id
                JOIN users uf ON uf.id = p.user_id
                JOIN users ut ON ut.id = s.user_id
                LEFT JOIN expense_groups g ON g.id = e.group_id
                WHERE e.kind = 'PAYMENT' AND e.deleted_at IS NULL AND e.payment_status IN ('PENDING', 'DISPUTED')
                  AND (p.user_id = :me OR s.user_id = :me)
                ORDER BY e.created_at DESC LIMIT 50""")
                .param("me", me).query(PendingPayment.class).list();
    }

    /** The person who got the money says it arrived (it now counts) or that it didn't (it stays out of balances). */
    @Transactional
    public void answerPayment(UUID me, UUID id, boolean arrived) {
        Row e = loadVisible(me, id);
        if (!"PAYMENT".equals(e.kind()) || e.deletedAt() != null) throw ApiException.notFound("Payment");
        UUID to = lines("expense_shares", id).keySet().iterator().next();
        UUID from = lines("expense_payers", id).keySet().iterator().next();
        if (!me.equals(to)) throw ApiException.forbidden("Only the person who got the money can confirm it");
        String want = arrived ? "CONFIRMED" : "DISPUTED";
        if (want.equals(e.paymentStatus())) return;
        if ("CONFIRMED".equals(e.paymentStatus()))
            throw ApiException.conflict("already_confirmed", "This payment is already confirmed. Ask the payer to delete it if it was a mistake.");
        jdbc.sql("UPDATE expenses SET payment_status = ?, version = version + 1, updated_at = now() WHERE id = ?").params(want, id).update();
        writeLedger(id);
        String amount = Currencies.format(e.currency(), e.totalMinor());
        activity.record(me, arrived ? "PAYMENT_CONFIRMED" : "PAYMENT_DISPUTED", e.groupId(), id,
                arrived ? name(me) + " confirmed getting " + amount + " from " + name(from) + inGroup(e.groupId())
                        : name(me) + " says the " + amount + " UPI payment from " + name(from) + " didn't arrive" + inGroup(e.groupId()),
                audienceFor(e.groupId(), Set.of(me, from)));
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
        revision(id, "ADDED", t.createdBy(), null, describe(snap(v)));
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
                                     notes, repeat_interval, next_repeat_on, recurring_source_id, created_by, payment_method, payment_status)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""")
                .params(id, groupId, kind, v.description(), v.category(), v.currency(), v.total(), v.type().name(), v.date(),
                        v.notes(), v.repeat().name(), nextRepeat(v.repeat(), v.date()), sourceId, createdBy,
                        "PAYMENT".equals(kind) ? "OTHER" : null, "PAYMENT".equals(kind) ? "CONFIRMED" : null)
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
        // A payment only moves balances once the person who got the money has confirmed it.
        if (e.paymentStatus() != null && !"CONFIRMED".equals(e.paymentStatus())) return;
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

    /** Adds one row from an imported file: exact amounts, already validated by the importer. */
    UUID insertImported(UUID me, UUID groupId, UUID batchId, boolean payment, String description, String category,
                        String currency, LocalDate date, Map<UUID, Long> paid, Map<UUID, Long> owed) {
        long total = paid.values().stream().mapToLong(Long::longValue).sum();
        Map<UUID, Long> inputs = new LinkedHashMap<>(owed);
        Validated v = new Validated(description, category, currency, total, date, null, SplitType.EXACT, Repeat.NONE, paid, owed, inputs);
        UUID id = UUID.randomUUID();
        insert(id, groupId, payment ? "PAYMENT" : "EXPENSE", v, me, null);
        jdbc.sql("UPDATE expenses SET import_batch_id = ? WHERE id = ?").params(batchId, id).update();
        revision(id, "IMPORTED", me, null, payment
                ? List.of(people(currency, paid) + " paid " + people(currency, owed), "Imported from a Splitwise export")
                : List.of(Currencies.format(currency, total) + ", paid by " + people(currency, paid),
                          "Owed: " + people(currency, owed), "Imported from a Splitwise export"));
        return id;
    }

    // ------------------------------------------------------------------ history and approvals

    record Snap(String description, String category, String currency, long total, LocalDate date, String notes,
                String splitType, Map<UUID, Long> paid, Map<UUID, Long> owed) {}

    private Snap snap(UUID id) {
        Row e = find(id).orElseThrow();
        return new Snap(e.description(), e.category(), e.currency(), e.totalMinor(), e.expenseDate(), e.notes(), e.splitType(),
                lines("expense_payers", id), lines("expense_shares", id));
    }

    private static Snap snap(Validated v) {
        return new Snap(v.description(), v.category(), v.currency(), v.total(), v.date(), v.notes(), v.type().name(), v.paid(), v.owed());
    }

    private static ApiException stale() {
        return ApiException.conflict("stale_version", "Someone else changed this expense a moment ago. Reload to see their changes.");
    }

    /** The lines shown for a new expense in its history. */
    List<String> describe(Snap s) {
        List<String> out = new ArrayList<>();
        out.add(Currencies.format(s.currency(), s.total()) + ", paid by " + people(s.currency(), s.paid()));
        out.add("Split " + splitWord(s.splitType()) + ": " + people(s.currency(), s.owed()));
        return out;
    }

    /** Plain-words differences between two versions of an expense, e.g. "Amount: ₹600.00 → ₹900.00". */
    List<String> diff(Snap a, Snap b) {
        List<String> out = new ArrayList<>();
        if (!a.description().equals(b.description())) out.add("Description: \"" + a.description() + "\" → \"" + b.description() + "\"");
        if (a.total() != b.total() || !a.currency().equals(b.currency()))
            out.add("Amount: " + Currencies.format(a.currency(), a.total()) + " → " + Currencies.format(b.currency(), b.total()));
        if (!a.date().equals(b.date())) out.add("Date: " + a.date() + " → " + b.date());
        if (!a.category().equals(b.category())) out.add("Category: " + a.category() + " → " + b.category());
        if (!java.util.Objects.equals(blankToNull(a.notes()), blankToNull(b.notes()))) out.add("Notes changed");
        if (!a.splitType().equals(b.splitType())) out.add("Split: " + splitWord(a.splitType()) + " → " + splitWord(b.splitType()));
        // One payer who paid the whole amount before and after: the amount line already says it.
        boolean samePayer = a.paid().size() == 1 && a.paid().keySet().equals(b.paid().keySet());
        if (!samePayer && (!a.paid().equals(b.paid()) || !a.currency().equals(b.currency())))
            out.add("Paid by: " + people(a.currency(), a.paid()) + " → " + people(b.currency(), b.paid()));
        Set<UUID> all = new LinkedHashSet<>(a.owed().keySet());
        all.addAll(b.owed().keySet());
        for (UUID u : all) {
            Long x = a.owed().get(u), y = b.owed().get(u);
            if (x == null) out.add(name(u) + " added to the split (" + Currencies.format(b.currency(), y) + ")");
            else if (y == null) out.add(name(u) + " taken out of the split");
            else if (!x.equals(y) || !a.currency().equals(b.currency()))
                out.add(name(u) + "'s share: " + Currencies.format(a.currency(), x) + " → " + Currencies.format(b.currency(), y));
        }
        return out;
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }

    private static String splitWord(String t) {
        return switch (t) {
            case "EQUAL" -> "equally";
            case "EXACT" -> "by exact amounts";
            case "PERCENT" -> "by percentages";
            case "SHARES" -> "by shares";
            case "ADJUSTMENT" -> "with adjustments";
            default -> t.toLowerCase();
        };
    }

    private String people(String currency, Map<UUID, Long> m) {
        List<String> parts = new ArrayList<>();
        m.forEach((u, v) -> parts.add(name(u) + " " + Currencies.format(currency, v)));
        return String.join(", ", parts);
    }

    private static String summary(List<String> changes) {
        if (changes.size() <= 3) return String.join("; ", changes);
        return String.join("; ", changes.subList(0, 3)) + "; and " + (changes.size() - 3) + " more";
    }

    void revision(UUID id, String action, UUID by, UUID approvedBy, List<String> changes) {
        jdbc.sql("""
                INSERT INTO expense_revisions(expense_id, version, action, changed_by, approved_by, changes)
                SELECT id, version, ?, ?, ?, ? FROM expenses WHERE id = ?""")
                .params(action, by, approvedBy, String.join("\n", changes), id).update();
    }

    public History history(UUID me, UUID id) {
        loadVisible(me, id);
        record H(long version, String action, UUID changedBy, UUID approvedBy, OffsetDateTime changedAt, String changes) {}
        List<HistoryEntry> entries = new ArrayList<>();
        Set<UUID> ids = new LinkedHashSet<>();
        jdbc.sql("SELECT version, action, changed_by, approved_by, changed_at, changes FROM expense_revisions WHERE expense_id = ? ORDER BY id DESC")
                .param(id).query(H.class).list().forEach(h -> {
                    entries.add(new HistoryEntry(h.version(), h.action(), h.changedBy(), h.approvedBy(), h.changedAt(), List.of(h.changes().split("\n"))));
                    ids.add(h.changedBy());
                    if (h.approvedBy() != null) ids.add(h.approvedBy());
                });
        return new History(entries, users.summaries(ids));
    }

    private boolean editApproval(UUID groupId) {
        return groupId != null && jdbc.sql("SELECT edit_approval FROM expense_groups WHERE id = ?").param(groupId).query(Boolean.class).single();
    }

    /** Who may approve a change: other current members who are in the expense (before or after), plus the table's owner. */
    private Set<UUID> approvers(UUID groupId, UUID requester, Set<UUID> affected) {
        Set<UUID> members = new java.util.HashSet<>(access.groupMemberIds(groupId));
        Set<UUID> s = new LinkedHashSet<>();
        for (UUID u : affected) if (members.contains(u)) s.add(u);
        UUID owner = jdbc.sql("SELECT created_by FROM expense_groups WHERE id = ?").param(groupId).query(UUID.class).single();
        if (members.contains(owner)) s.add(owner);
        s.remove(requester);
        return s;
    }

    private boolean needsApproval(UUID groupId, UUID me, Set<UUID> affected) {
        return editApproval(groupId) && !approvers(groupId, me, affected).isEmpty();
    }

    private void requireNoOpenChange(UUID id) {
        boolean open = jdbc.sql("SELECT EXISTS (SELECT 1 FROM expense_change_requests WHERE expense_id = ? AND status = 'PENDING')")
                .param(id).query(Boolean.class).single();
        if (open) throw ApiException.conflict("change_pending", "A change to this expense is waiting for approval. Approve, turn down or cancel it first.");
    }

    private PendingChange requestChange(UUID me, Row e, String kind, String payload, List<String> changes) {
        UUID rid = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO expense_change_requests(id, expense_id, group_id, kind, payload, base_version, changes, requested_by)
                VALUES (?,?,?,?,?::jsonb,?,?,?)""")
                .params(rid, e.id(), e.groupId(), kind, payload, e.version(), String.join("\n", changes), me).update();
        String what = "DELETE".equals(kind) ? "delete \"" + e.description() + "\"" : "change \"" + e.description() + "\": " + summary(changes);
        activity.record(me, "CHANGE_REQUESTED", e.groupId(), e.id(),
                name(me) + " asked to " + what + inGroup(e.groupId()) + ". Someone else in it needs to approve.",
                access.groupMemberIds(e.groupId()));
        return openChange(me, e.id());
    }

    private record CR(UUID id, UUID expenseId, UUID groupId, String kind, String payload, long baseVersion, String changes,
                      UUID requestedBy, OffsetDateTime requestedAt, String status) {}

    private static final String CR_COLS = "id, expense_id, group_id, kind, payload::text AS payload, base_version, changes, requested_by, requested_at, status";

    private PendingChange toPending(UUID me, CR c, String description) {
        Set<UUID> affected = participants(c.expenseId());
        if (c.payload() != null) {
            ExpenseRequest r = JSON.readValue(c.payload(), ExpenseRequest.class);
            r.payers().forEach(p -> affected.add(p.userId()));
            r.shares().forEach(x -> affected.add(x.userId()));
        }
        boolean canDecide = approvers(c.groupId(), c.requestedBy(), affected).contains(me);
        return new PendingChange(c.id(), c.expenseId(), description, c.kind(), c.requestedBy(), c.requestedAt(),
                List.of(c.changes().split("\n")), canDecide, me.equals(c.requestedBy()));
    }

    private PendingChange openChange(UUID me, UUID expenseId) {
        return jdbc.sql("SELECT " + CR_COLS + " FROM expense_change_requests WHERE expense_id = ? AND status = 'PENDING'")
                .param(expenseId).query(CR.class).optional()
                .map(c -> toPending(me, c, find(expenseId).orElseThrow().description())).orElse(null);
    }

    /** Open change requests in a table. */
    public ChangeList changes(UUID me, UUID groupId) {
        access.requireGroupMember(groupId, me);
        List<PendingChange> out = new ArrayList<>();
        Set<UUID> ids = new LinkedHashSet<>();
        jdbc.sql("SELECT " + CR_COLS + " FROM expense_change_requests WHERE group_id = ? AND status = 'PENDING' ORDER BY requested_at")
                .param(groupId).query(CR.class).list().forEach(c -> {
                    out.add(toPending(me, c, find(c.expenseId()).orElseThrow().description()));
                    ids.add(c.requestedBy());
                });
        return new ChangeList(out, users.summaries(ids));
    }

    /**
     * Approve or turn down a change request. The person who asked can only cancel it.
     * Returns the request's new status; STALE means the expense changed after it was asked for.
     */
    @Transactional
    public String decide(UUID me, UUID requestId, boolean approve) {
        CR c = jdbc.sql("SELECT " + CR_COLS + " FROM expense_change_requests WHERE id = ? FOR UPDATE").param(requestId)
                .query(CR.class).optional().orElseThrow(() -> ApiException.notFound("Change"));
        Row e = loadVisible(me, c.expenseId());
        if (!"PENDING".equals(c.status())) throw ApiException.conflict("already_decided", "This change was already dealt with");
        String status;
        if (me.equals(c.requestedBy())) {
            if (approve) throw ApiException.forbidden("Someone else needs to approve your change");
            status = "CANCELLED";
        } else {
            if (!toPending(me, c, e.description()).canDecide())
                throw ApiException.forbidden("Only someone in this expense, or the table's owner, can approve changes to it");
            if (!approve) status = "REJECTED";
            else if (e.version() != c.baseVersion() || e.deletedAt() != null) status = "STALE";
            else status = "APPROVED";
        }
        jdbc.sql("UPDATE expense_change_requests SET status = ?, decided_by = ?, decided_at = now() WHERE id = ?")
                .params(status, me, requestId).update();
        switch (status) {
            case "APPROVED" -> {
                if ("DELETE".equals(c.kind())) applyDelete(c.requestedBy(), e, me);
                else {
                    ExpenseRequest r = JSON.readValue(c.payload(), ExpenseRequest.class);
                    Validated v = validate(c.requestedBy(), r, e.id());
                    Snap before = snap(e.id());
                    applyUpdate(c.requestedBy(), e, c.baseVersion(), v, before, diff(before, snap(v)), me);
                    saveConversion(e.id(), r);
                }
            }
            case "REJECTED" -> activity.record(me, "CHANGE_REJECTED", e.groupId(), e.id(),
                    name(me) + " turned down " + name(c.requestedBy()) + "'s change to \"" + e.description() + "\"" + inGroup(e.groupId()),
                    access.groupMemberIds(e.groupId()));
            case "CANCELLED" -> activity.record(me, "CHANGE_CANCELLED", e.groupId(), e.id(),
                    name(me) + " cancelled their change to \"" + e.description() + "\"" + inGroup(e.groupId()),
                    access.groupMemberIds(e.groupId()));
            default -> { }
        }
        return status;
    }
}
