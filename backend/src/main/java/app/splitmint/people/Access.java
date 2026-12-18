package app.splitmint.people;

import app.splitmint.common.ApiException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Every authorization question in one place. Callers ask with the signed-in user's id; anything
 * they may not see is reported as "not found" so ids can't be probed.
 */
@Component
public class Access {
    private final JdbcClient jdbc;

    public Access(JdbcClient jdbc) { this.jdbc = jdbc; }

    public boolean isGroupMember(UUID groupId, UUID userId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM group_members gm JOIN expense_groups g ON g.id = gm.group_id
                               WHERE gm.group_id = ? AND gm.user_id = ? AND g.deleted_at IS NULL)""")
                .params(groupId, userId).query(Boolean.class).single();
    }

    public void requireGroupMember(UUID groupId, UUID userId) {
        if (groupId == null || !isGroupMember(groupId, userId)) throw ApiException.notFound("Group");
    }

    public boolean isGroupOwner(UUID groupId, UUID userId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM group_members WHERE group_id = ? AND user_id = ? AND role = 'OWNER')")
                .params(groupId, userId).query(Boolean.class).single();
    }

    public List<UUID> groupMemberIds(UUID groupId) {
        return jdbc.sql("SELECT user_id FROM group_members WHERE group_id = ?").param(groupId).query(UUID.class).list();
    }

    public boolean areFriends(UUID a, UUID b) {
        if (a.equals(b)) return true;
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM friendships WHERE user_a = LEAST(?::uuid, ?::uuid) AND user_b = GREATEST(?::uuid, ?::uuid))")
                .params(a, b, a, b).query(Boolean.class).single();
    }

    /** True if the two people are friends, share a live group, or share any expense. */
    public boolean isConnected(UUID me, UUID other) {
        if (me.equals(other) || areFriends(me, other)) return true;
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM group_members a JOIN group_members b ON a.group_id = b.group_id
                               JOIN expense_groups g ON g.id = a.group_id
                               WHERE a.user_id = ? AND b.user_id = ? AND g.deleted_at IS NULL)
                    OR EXISTS (SELECT 1 FROM ledger_entries WHERE (debtor_id = ? AND creditor_id = ?) OR (debtor_id = ? AND creditor_id = ?))""")
                .params(me, other, me, other, other, me).query(Boolean.class).single();
    }

    /** SQL fragment: expense e is visible to :me. */
    public static final String EXPENSE_VISIBLE = """
            ((e.group_id IS NOT NULL AND EXISTS (SELECT 1 FROM group_members gm JOIN expense_groups g ON g.id = gm.group_id
                                                 WHERE gm.group_id = e.group_id AND gm.user_id = :me AND g.deleted_at IS NULL))
             OR (e.group_id IS NULL AND (EXISTS (SELECT 1 FROM expense_payers p WHERE p.expense_id = e.id AND p.user_id = :me)
                                      OR EXISTS (SELECT 1 FROM expense_shares s WHERE s.expense_id = e.id AND s.user_id = :me))))""";
}
