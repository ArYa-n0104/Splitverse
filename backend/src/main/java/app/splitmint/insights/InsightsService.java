package app.splitmint.insights;

import app.splitmint.common.ApiException;
import app.splitmint.common.Currencies;
import app.splitmint.people.Access;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Spending by month and category. For a table: what the table spent, and your share of it.
 * For you: your own share across every table and one-to-one expense. Payments (settling up)
 * are money moving between people, not spending, so they are left out. Each currency is
 * reported on its own; nothing is converted.
 */
@Service
public class InsightsService {
    private final JdbcClient jdbc;
    private final Access access;

    public InsightsService(JdbcClient jdbc, Access access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    public record Month(String month, long totalMinor, long myShareMinor) {}
    public record Category(String category, long totalMinor, long myShareMinor) {}
    public record Person(UUID userId, String name, long paidMinor, long shareMinor) {}
    public record Table(UUID groupId, String name, long myShareMinor) {}
    public record Insights(String scope, String currency, List<String> currencies, int months, LocalDate from,
                           long totalMinor, long myShareMinor, List<Month> byMonth, List<Category> byCategory,
                           List<Person> byPerson, List<Table> byTable) {}

    public Insights forGroup(UUID me, UUID groupId, String currency, int months) {
        access.requireGroupMember(groupId, me);
        int m = clampMonths(months);
        LocalDate from = windowStart(m);
        List<String> currencies = jdbc.sql("""
                SELECT currency FROM expenses WHERE group_id = ? AND kind = 'EXPENSE' AND deleted_at IS NULL
                GROUP BY currency ORDER BY sum(total_minor) DESC""").param(groupId).query(String.class).list();
        String cur = pickCurrency(currency, currencies);
        if (cur == null) return empty("group", m, from);

        String base = """
                FROM expenses e
                LEFT JOIN expense_shares s ON s.expense_id = e.id AND s.user_id = :me
                WHERE e.group_id = :g AND e.kind = 'EXPENSE' AND e.deleted_at IS NULL
                  AND e.currency = :cur AND e.expense_date >= :from""";
        List<Month> byMonth = jdbc.sql("""
                WITH months AS (SELECT generate_series(CAST(:from AS date), date_trunc('month', current_date)::date, interval '1 month')::date AS m),
                     agg AS (SELECT date_trunc('month', e.expense_date)::date AS m, SUM(e.total_minor) AS total,
                                    COALESCE(SUM(s.amount_minor), 0) AS mine %s GROUP BY 1)
                SELECT to_char(months.m, 'YYYY-MM') AS month, COALESCE(agg.total, 0) AS total_minor, COALESCE(agg.mine, 0) AS my_share_minor
                FROM months LEFT JOIN agg ON agg.m = months.m ORDER BY months.m""".formatted(base))
                .param("me", me).param("g", groupId).param("cur", cur).param("from", from).query(Month.class).list();
        List<Category> byCategory = jdbc.sql("""
                SELECT e.category, SUM(e.total_minor) AS total_minor, COALESCE(SUM(s.amount_minor), 0) AS my_share_minor
                %s GROUP BY 1 ORDER BY 2 DESC""".formatted(base))
                .param("me", me).param("g", groupId).param("cur", cur).param("from", from).query(Category.class).list();
        List<Person> byPerson = jdbc.sql("""
                SELECT u.id AS user_id, u.display_name AS name,
                       COALESCE((SELECT SUM(p.amount_minor) FROM expense_payers p JOIN expenses e ON e.id = p.expense_id
                                 WHERE p.user_id = u.id AND e.group_id = :g AND e.kind = 'EXPENSE' AND e.deleted_at IS NULL
                                   AND e.currency = :cur AND e.expense_date >= :from), 0) AS paid_minor,
                       COALESCE((SELECT SUM(s.amount_minor) FROM expense_shares s JOIN expenses e ON e.id = s.expense_id
                                 WHERE s.user_id = u.id AND e.group_id = :g AND e.kind = 'EXPENSE' AND e.deleted_at IS NULL
                                   AND e.currency = :cur AND e.expense_date >= :from), 0) AS share_minor
                FROM group_members gm JOIN users u ON u.id = gm.user_id
                WHERE gm.group_id = :g ORDER BY share_minor DESC, u.display_name""")
                .param("g", groupId).param("cur", cur).param("from", from).query(Person.class).list();
        long total = byMonth.stream().mapToLong(Month::totalMinor).sum();
        long mine = byMonth.stream().mapToLong(Month::myShareMinor).sum();
        return new Insights("group", cur, currencies, m, from, total, mine, byMonth, byCategory, byPerson, List.of());
    }

    public Insights forMe(UUID me, String currency, int months) {
        int m = clampMonths(months);
        LocalDate from = windowStart(m);
        List<String> currencies = jdbc.sql("""
                SELECT e.currency FROM expense_shares s JOIN expenses e ON e.id = s.expense_id
                WHERE s.user_id = ? AND e.kind = 'EXPENSE' AND e.deleted_at IS NULL
                GROUP BY e.currency ORDER BY sum(s.amount_minor) DESC""").param(me).query(String.class).list();
        String cur = pickCurrency(currency, currencies);
        if (cur == null) return empty("me", m, from);

        // A share in a table you've since left still counts: it was your spending.
        String base = """
                FROM expense_shares s JOIN expenses e ON e.id = s.expense_id
                WHERE s.user_id = :me AND e.kind = 'EXPENSE' AND e.deleted_at IS NULL
                  AND e.currency = :cur AND e.expense_date >= :from""";
        List<Month> byMonth = jdbc.sql("""
                WITH months AS (SELECT generate_series(CAST(:from AS date), date_trunc('month', current_date)::date, interval '1 month')::date AS m),
                     agg AS (SELECT date_trunc('month', e.expense_date)::date AS m, SUM(s.amount_minor) AS mine %s GROUP BY 1)
                SELECT to_char(months.m, 'YYYY-MM') AS month, COALESCE(agg.mine, 0) AS total_minor, COALESCE(agg.mine, 0) AS my_share_minor
                FROM months LEFT JOIN agg ON agg.m = months.m ORDER BY months.m""".formatted(base))
                .param("me", me).param("cur", cur).param("from", from).query(Month.class).list();
        List<Category> byCategory = jdbc.sql("""
                SELECT e.category, SUM(s.amount_minor) AS total_minor, SUM(s.amount_minor) AS my_share_minor
                %s GROUP BY 1 ORDER BY 2 DESC""".formatted(base))
                .param("me", me).param("cur", cur).param("from", from).query(Category.class).list();
        List<Table> byTable = jdbc.sql("""
                SELECT e.group_id, COALESCE(g.name, 'Between people') AS name, SUM(s.amount_minor) AS my_share_minor
                FROM expense_shares s JOIN expenses e ON e.id = s.expense_id LEFT JOIN expense_groups g ON g.id = e.group_id
                WHERE s.user_id = :me AND e.kind = 'EXPENSE' AND e.deleted_at IS NULL
                  AND e.currency = :cur AND e.expense_date >= :from
                GROUP BY 1, 2 ORDER BY 3 DESC""")
                .param("me", me).param("cur", cur).param("from", from).query(Table.class).list();
        long mine = byMonth.stream().mapToLong(Month::myShareMinor).sum();
        return new Insights("me", cur, currencies, m, from, mine, mine, byMonth, byCategory, List.of(), byTable);
    }

    static int clampMonths(int months) {
        if (months < 1 || months > 24) throw ApiException.badRequest("invalid_months", "Choose between 1 and 24 months");
        return months;
    }

    static LocalDate windowStart(int months) {
        return LocalDate.now().withDayOfMonth(1).minusMonths(months - 1L);
    }

    private static String pickCurrency(String requested, List<String> available) {
        if (requested != null && !requested.isBlank()) {
            String c = Currencies.require(requested);
            return available.contains(c) ? c : (available.isEmpty() ? null : c);
        }
        return available.isEmpty() ? null : available.get(0);
    }

    private static Insights empty(String scope, int m, LocalDate from) {
        return new Insights(scope, null, List.of(), m, from, 0, 0, List.of(), List.of(), List.of(), List.of());
    }
}
