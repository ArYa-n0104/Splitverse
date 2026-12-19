package app.splitmint.demo;

import app.splitmint.auth.SessionService;
import app.splitmint.common.ApiException;
import app.splitmint.common.Tokens;
import app.splitmint.expenses.ExpenseDtos.Conversion;
import app.splitmint.expenses.ExpenseDtos.ExpenseRequest;
import app.splitmint.expenses.ExpenseDtos.PayerDto;
import app.splitmint.expenses.ExpenseDtos.PaymentRequest;
import app.splitmint.expenses.ExpenseDtos.ShareDto;
import app.splitmint.expenses.ExpenseService;
import app.splitmint.expenses.SplitType;
import app.splitmint.groups.BudgetService;
import app.splitmint.groups.GroupService;
import app.splitmint.people.PeopleService;
import app.splitmint.security.AuditService;
import app.splitmint.security.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Try it without signing up". Each visitor gets their own small world: four made-up people with tables,
 * expenses and a pending UPI payment, under addresses on a reserved domain that can never receive mail.
 * Nobody else sees it, it can't reach real accounts, and an hourly job deletes it once it's a day old.
 */
@Service
public class DemoService {
    private static final Logger log = LoggerFactory.getLogger(DemoService.class);
    /** A reserved top-level domain (RFC 2606): no real inbox can exist here. */
    public static final String DOMAIN = "@demo.splitmint.invalid";
    public static final String SESSION_FLAG = "splitmint.demo";
    static final Duration LIFETIME = Duration.ofHours(24);

    private final JdbcClient jdbc;
    private final GroupService groups;
    private final ExpenseService expenses;
    private final BudgetService budgets;
    private final PeopleService people;
    private final SessionService sessions;
    private final AuditService audit;
    private final boolean enabled;
    private final int dailyLimit;

    public DemoService(JdbcClient jdbc, GroupService groups, ExpenseService expenses, BudgetService budgets, PeopleService people,
                       SessionService sessions, AuditService audit,
                       @Value("${splitmint.demo.enabled:true}") boolean enabled,
                       @Value("${splitmint.demo.daily-limit:200}") int dailyLimit) {
        this.jdbc = jdbc;
        this.groups = groups;
        this.expenses = expenses;
        this.budgets = budgets;
        this.people = people;
        this.sessions = sessions;
        this.audit = audit;
        this.enabled = enabled;
        this.dailyLimit = dailyLimit;
    }

    public boolean enabled() { return enabled; }

    public static boolean isDemoEmail(String email) {
        return email != null && email.toLowerCase(java.util.Locale.ROOT).endsWith(DOMAIN);
    }

    /** Builds a fresh demo world and signs this browser into it. */
    @Transactional
    public void start(HttpServletRequest req, HttpServletResponse res) {
        if (!enabled) throw ApiException.notFound("Demo");
        int today = jdbc.sql("SELECT count(*) FROM users WHERE email LIKE 'you.%' AND demo_expires_at IS NOT NULL AND created_at > now() - interval '1 day'")
                .query(Integer.class).single();
        if (today >= dailyLimit)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "demo_busy",
                    "The demo is very busy today. Try again tomorrow, or make a free account in a minute.");
        UUID me = seed();
        sessions.signIn(new AuthUser(me, emailOf(me)), req, res, false);
        req.getSession().setAttribute(SESSION_FLAG, Boolean.TRUE);
        audit.record(null, "DEMO_STARTED", req, null);
    }

    private String emailOf(UUID id) {
        return jdbc.sql("SELECT email FROM users WHERE id = ?").param(id).query(String.class).single();
    }

    private UUID person(String tag, String key, String name, String upi, OffsetDateTime until) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO users(id, email, display_name, status, default_currency, demo_expires_at, upi_id, reminder_emails, monthly_summary)
                VALUES (?, ?, ?, 'ACTIVE', 'INR', ?, ?, FALSE, FALSE)""")
                .params(id, key + "." + tag + DOMAIN, name, until, upi).update();
        return id;
    }

    UUID seed() {
        String tag = Tokens.newToken().substring(0, 10).toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "x");
        OffsetDateTime until = OffsetDateTime.now().plus(LIFETIME);
        // The UPI IDs use a handle no bank issues, so a scanned demo QR can't send money to anyone.
        UUID meera = person(tag, "you", "Meera Iyer", "meera@splitmint-demo", until);
        UUID kabir = person(tag, "kabir", "Kabir Shah", "kabir@splitmint-demo", until);
        UUID tara = person(tag, "tara", "Tara Fernandes", "tara@splitmint-demo", until);
        UUID ishaan = person(tag, "ishaan", "Ishaan Rao", null, until);
        for (UUID u : List.of(kabir, tara, ishaan)) people.befriend(meera, u);
        LocalDate today = LocalDate.now();

        UUID flat = groups.create(meera, "Flat 4B", "HOME", "INR", List.of());
        join(flat, kabir, tara);
        add(meera, flat, "December rent", "rent", 4_500_000, today.minusDays(18), meera, List.of(meera, kabir, tara), "MONTHLY");
        add(meera, flat, "Wi-Fi", "utilities", 99_900, today.minusDays(16), meera, List.of(meera, kabir, tara), "MONTHLY");
        add(kabir, flat, "Electricity bill", "utilities", 318_700, today.minusDays(14), kabir, List.of(meera, kabir, tara), null);
        add(tara, flat, "Groceries from the market", "groceries", 214_050, today.minusDays(7), tara, List.of(meera, kabir, tara), null);
        add(kabir, flat, "Chai and samosas", "food", 34_000, today.minusDays(2), kabir, List.of(meera, kabir, tara), null);
        add(meera, flat, "Pizza night", "food", 156_000, today.minusDays(1), meera, List.of(meera, kabir, tara), null);

        UUID goa = groups.create(meera, "Goa trip", "TRIP", "INR", List.of());
        join(goa, kabir, tara, ishaan);
        List<UUID> four = List.of(meera, kabir, tara, ishaan);
        add(ishaan, goa, "Train tickets", "transport", 1_236_000, today.minusDays(30), ishaan, four, null);
        UUID stay = add(tara, goa, "Homestay, 3 nights", "stay", 2_400_000, today.minusDays(29), tara, four, null);
        add(kabir, goa, "Scooter rental", "transport", 300_000, today.minusDays(28), kabir, four, null);
        expenses.create(meera, new ExpenseRequest(goa, "Beach shack dinner", "food", "INR", 684_000, today.minusDays(27), null,
                SplitType.EQUAL, List.of(new PayerDto(meera, 400_000), new PayerDto(kabir, 284_000)),
                four.stream().map(u -> new ShareDto(u, null)).toList(), null, null, null), null);
        expenses.addComment(tara, stay, "Booked the one five minutes from the beach.");
        expenses.recordPayment(meera, new PaymentRequest(goa, kabir, meera, "INR", 200_000, today.minusDays(20), null, "OTHER"), null);
        expenses.recordPayment(tara, new PaymentRequest(goa, tara, meera, "INR", 100_000, today.minusDays(1), null, "UPI"), null);
        budgets.set(meera, goa, 6_000_000L, "INR");

        UUID bkk = groups.create(meera, "Bangkok, March", "TRIP", "INR", List.of());
        join(bkk, ishaan);
        jdbc.sql("UPDATE expense_groups SET convert_to_home = TRUE WHERE id = ?").param(bkk).update();
        converted(ishaan, bkk, "Hostel, 2 nights", "stay", 360_000, "2.45", today.minusDays(5), ishaan, List.of(meera, ishaan));
        converted(meera, bkk, "Street food at Yaowarat", "food", 85_000, "2.45", today.minusDays(4), meera, List.of(meera, ishaan));
        log.debug("Demo world {} ready until {}", tag, until);
        return meera;
    }

    private void join(UUID group, UUID... who) {
        for (UUID u : who)
            jdbc.sql("INSERT INTO group_members(group_id, user_id, role) VALUES (?,?,'MEMBER') ON CONFLICT DO NOTHING").params(group, u).update();
    }

    private UUID add(UUID by, UUID group, String what, String category, long total, LocalDate date, UUID payer, List<UUID> sharers, String repeat) {
        return expenses.create(by, new ExpenseRequest(group, what, category, "INR", total, date, null, SplitType.EQUAL,
                List.of(new PayerDto(payer, total)), sharers.stream().map(u -> new ShareDto(u, null)).toList(), repeat, null, null), null);
    }

    /** A trip-mode expense first entered in Thai baht and kept in rupees, with the rate used. */
    private void converted(UUID by, UUID group, String what, String category, long baht, String rate, LocalDate date, UUID payer, List<UUID> sharers) {
        long inr = app.splitmint.expenses.FxService.convert(baht, "THB", "INR", new java.math.BigDecimal(rate));
        expenses.create(by, new ExpenseRequest(group, what, category, "INR", inr, date, null, SplitType.EQUAL,
                List.of(new PayerDto(payer, inr)), sharers.stream().map(u -> new ShareDto(u, null)).toList(), null, null,
                new Conversion("THB", baht, rate, date, "manual")), null);
    }

    // ------------------------------------------------------------------ clean-up

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() { deleteExpired(); }

    @Scheduled(cron = "${splitmint.demo.cleanup-cron:0 40 * * * *}")
    public void hourly() { deleteExpired(); }

    /** Deletes every demo world that has run out, with everything in it. Real accounts are never touched. */
    @Transactional
    public int deleteExpired() {
        List<UUID> gone = jdbc.sql("SELECT id FROM users WHERE demo_expires_at IS NOT NULL AND demo_expires_at < now() AND email LIKE ?")
                .param("%" + DOMAIN).query(UUID.class).list();
        if (gone.isEmpty()) return 0;
        var p = java.util.Map.of("u", gone);
        String groupsOf = "SELECT id FROM expense_groups WHERE created_by IN (:u)";
        jdbc.sql("DELETE FROM expenses WHERE group_id IN (" + groupsOf + ") OR created_by IN (:u)").params(p).update();
        jdbc.sql("DELETE FROM import_batches WHERE group_id IN (" + groupsOf + ") OR imported_by IN (:u)").params(p).update();
        jdbc.sql("DELETE FROM receipts WHERE uploaded_by IN (:u)").params(p).update();
        jdbc.sql("DELETE FROM activities WHERE actor_id IN (:u) OR group_id IN (" + groupsOf + ")").params(p).update();
        jdbc.sql("DELETE FROM group_invite_links WHERE group_id IN (" + groupsOf + ")").params(p).update();
        jdbc.sql("DELETE FROM expense_groups WHERE created_by IN (:u)").params(p).update();
        jdbc.sql("DELETE FROM users WHERE id IN (:u)").params(p).update();
        for (UUID u : gone) sessions.revokeAll(u, null);
        log.info("Deleted {} expired demo people", gone.size());
        return gone.size();
    }
}
