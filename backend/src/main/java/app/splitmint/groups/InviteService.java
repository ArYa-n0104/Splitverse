package app.splitmint.groups;

import app.splitmint.activity.ActivityService;
import app.splitmint.auth.MailService;
import app.splitmint.common.ApiException;
import app.splitmint.common.Tokens;
import app.splitmint.people.Access;
import app.splitmint.people.PeopleService;
import app.splitmint.people.UserRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Join links for a table, to share as a QR code or on WhatsApp. Only the table's owner makes or turns off a
 * link. A link lasts 7 days, a table has one live link at a time (a new one replaces the old), and joining
 * needs a signed-in, confirmed account. Only a hash of the token is stored.
 */
@Service
public class InviteService {
    static final Duration LIFETIME = Duration.ofDays(7);

    private final JdbcClient jdbc;
    private final Access access;
    private final UserRepository users;
    private final PeopleService people;
    private final ActivityService activity;
    private final MailService mail;

    public InviteService(JdbcClient jdbc, Access access, UserRepository users, PeopleService people,
                         ActivityService activity, MailService mail) {
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
        this.people = people;
        this.activity = activity;
        this.mail = mail;
    }

    public record LinkStatus(boolean active, OffsetDateTime expiresAt, int joins) {}
    public record NewLink(String url, String token, OffsetDateTime expiresAt) {}
    public record Preview(UUID groupId, String groupName, int memberCount, String invitedBy, boolean alreadyMember) {}

    private void requireOwner(UUID groupId, UUID me) {
        access.requireGroupMember(groupId, me);
        if (!access.isGroupOwner(groupId, me))
            throw ApiException.forbidden("Only the person who made this table can share a join link");
    }

    public LinkStatus status(UUID me, UUID groupId) {
        access.requireGroupMember(groupId, me);
        record R(OffsetDateTime expiresAt, int joins) {}
        return jdbc.sql("""
                SELECT expires_at, joins FROM group_invite_links
                WHERE group_id = ? AND revoked_at IS NULL AND expires_at > now() ORDER BY created_at DESC LIMIT 1""")
                .param(groupId).query(R.class).optional()
                .map(r -> new LinkStatus(true, r.expiresAt(), r.joins())).orElse(new LinkStatus(false, null, 0));
    }

    @Transactional
    public NewLink create(UUID me, UUID groupId) {
        requireOwner(groupId, me);
        revokeAll(groupId);
        String token = Tokens.newToken();
        OffsetDateTime expires = OffsetDateTime.now().plus(LIFETIME);
        jdbc.sql("INSERT INTO group_invite_links(group_id, token_hash, created_by, expires_at) VALUES (?,?,?,?)")
                .params(groupId, Tokens.sha256Hex(token), me, expires).update();
        return new NewLink(mail.link("/join/" + token), token, expires);
    }

    @Transactional
    public void revoke(UUID me, UUID groupId) {
        requireOwner(groupId, me);
        revokeAll(groupId);
    }

    private void revokeAll(UUID groupId) {
        jdbc.sql("UPDATE group_invite_links SET revoked_at = now() WHERE group_id = ? AND revoked_at IS NULL").param(groupId).update();
    }

    private record Live(UUID id, UUID groupId, UUID createdBy) {}

    private Live live(String token) {
        return jdbc.sql("""
                SELECT l.id, l.group_id, l.created_by FROM group_invite_links l JOIN expense_groups g ON g.id = l.group_id
                WHERE l.token_hash = ? AND l.revoked_at IS NULL AND l.expires_at > now() AND g.deleted_at IS NULL""")
                .param(Tokens.sha256Hex(token == null ? "" : token)).query(Live.class).optional()
                .orElseThrow(() -> new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "invite_invalid",
                        "This join link has expired or was turned off. Ask for a new one."));
    }

    public Preview preview(UUID me, String token) {
        Live l = live(token);
        String name = jdbc.sql("SELECT name FROM expense_groups WHERE id = ?").param(l.groupId()).query(String.class).single();
        return new Preview(l.groupId(), name, access.groupMemberIds(l.groupId()).size(), users.require(l.createdBy()).displayName(),
                access.isGroupMember(l.groupId(), me));
    }

    @Transactional
    public UUID join(UUID me, String token) {
        Live l = live(token);
        if (access.isGroupMember(l.groupId(), me)) return l.groupId();
        if (access.groupMemberIds(l.groupId()).size() >= 100) throw ApiException.badRequest("group_full", "Groups can have up to 100 people");
        jdbc.sql("INSERT INTO group_members(group_id, user_id, role) VALUES (?,?,'MEMBER') ON CONFLICT DO NOTHING").params(l.groupId(), me).update();
        jdbc.sql("UPDATE group_invite_links SET joins = joins + 1 WHERE id = ?").param(l.id()).update();
        people.befriend(me, l.createdBy());   // the same as being added by them
        String name = jdbc.sql("SELECT name FROM expense_groups WHERE id = ?").param(l.groupId()).query(String.class).single();
        activity.record(me, "MEMBER_JOINED", l.groupId(), null, users.require(me).displayName() + " joined " + name + " with a link",
                access.groupMemberIds(l.groupId()));
        return l.groupId();
    }
}
