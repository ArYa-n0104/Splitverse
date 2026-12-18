package app.splitmint.groups;

import app.splitmint.activity.ActivityService;
import app.splitmint.common.ApiException;
import app.splitmint.common.Currencies;
import app.splitmint.people.UserRepository;
import app.splitmint.people.Access;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Optional spending limit for a table. Spending is the total of the table's expenses (not settle-up payments)
 * in the budget's currency. Everyone in the table gets one in-app warning when spending reaches 80%, and one
 * more at 100%. If spending drops back (an expense is deleted, or the budget is raised) the warning can fire again.
 */
@Service
public class BudgetService {
    public static final long MAX_BUDGET = 100_000_000_000L;   // 1,000,000,000.00 in a two-decimal currency
    public record Budget(long amountMinor, String currency, long spentMinor, int percent, int level) {}

    private final JdbcClient jdbc;
    private final Access access;
    private final ActivityService activity;
    private final UserRepository users;

    public BudgetService(JdbcClient jdbc, Access access, ActivityService activity, UserRepository users) {
        this.jdbc = jdbc;
        this.access = access;
        this.activity = activity;
        this.users = users;
    }

    private record Row(String name, Long budgetMinor, String budgetCurrency, int budgetAlertLevel) {}

    private Row row(UUID groupId) {
        return jdbc.sql("SELECT name, budget_minor, budget_currency, budget_alert_level FROM expense_groups WHERE id = ?")
                .param(groupId).query(Row.class).single();
    }

    public Budget status(UUID groupId) {
        Row r = row(groupId);
        if (r.budgetMinor() == null) return null;
        long spent = spent(groupId, r.budgetCurrency());
        return new Budget(r.budgetMinor(), r.budgetCurrency(), spent, percent(spent, r.budgetMinor()), level(spent, r.budgetMinor()));
    }

    @Transactional
    public void set(UUID me, UUID groupId, Long amountMinor, String currency) {
        access.requireGroupMember(groupId, me);
        String who = users.require(me).displayName();
        String name = row(groupId).name();
        if (amountMinor == null) {
            jdbc.sql("UPDATE expense_groups SET budget_minor = NULL, budget_currency = NULL, budget_alert_level = 0 WHERE id = ?")
                    .param(groupId).update();
            activity.record(me, "BUDGET_REMOVED", groupId, null, who + " removed the budget for " + name, access.groupMemberIds(groupId));
            return;
        }
        if (amountMinor <= 0 || amountMinor > MAX_BUDGET) throw ApiException.badRequest("invalid_budget", "Enter a budget above zero");
        String cur = Currencies.require(currency);
        jdbc.sql("UPDATE expense_groups SET budget_minor = ?, budget_currency = ?, budget_alert_level = 0 WHERE id = ?")
                .params(amountMinor, cur, groupId).update();
        activity.record(me, "BUDGET_SET", groupId, null,
                who + " set a budget of " + Currencies.format(cur, amountMinor) + " for " + name, access.groupMemberIds(groupId));
        check(me, groupId);
    }

    /** Called after anything that changes a table's spending. Sends a warning when a new level is crossed. */
    public void check(UUID actor, UUID groupId) {
        if (groupId == null) return;
        Row r = row(groupId);
        if (r.budgetMinor() == null) return;
        long spent = spent(groupId, r.budgetCurrency());
        int level = level(spent, r.budgetMinor());
        if (level == r.budgetAlertLevel()) return;
        jdbc.sql("UPDATE expense_groups SET budget_alert_level = ? WHERE id = ?").params(level, groupId).update();
        if (level < r.budgetAlertLevel()) return;
        String used = Currencies.format(r.budgetCurrency(), spent) + " of " + Currencies.format(r.budgetCurrency(), r.budgetMinor());
        String text = level >= 100
                ? r.name() + " has gone over its budget: " + used + " spent"
                : r.name() + " has used " + percent(spent, r.budgetMinor()) + "% of its budget: " + used;
        activity.record(actor, "BUDGET_WARNING", groupId, null, text, access.groupMemberIds(groupId));
    }

    private long spent(UUID groupId, String currency) {
        return jdbc.sql("""
                SELECT COALESCE(sum(total_minor), 0) FROM expenses
                WHERE group_id = ? AND kind = 'EXPENSE' AND deleted_at IS NULL AND currency = ?""")
                .params(groupId, currency).query(Long.class).single();
    }

    static int percent(long spent, long budget) {
        return (int) Math.min(999, spent * 100 / budget);
    }

    static int level(long spent, long budget) {
        if (spent >= budget) return 100;
        if (spent * 100 >= budget * 80) return 80;
        return 0;
    }
}
