package edu.campus.maintenance.notifications;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.ConcurrentHashMap;
import edu.campus.maintenance.security.Actor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Maps M3 account names to identity ids for the public in-app inbox (D). D addresses a user by
 * numeric id, while M3 stores account names in its own scope tables.
 *
 * <p>The mapping is never read from identity/session tables. A row is recorded from the verified
 * {@code /auth/me} response of a real M3 request, or written by a trusted administrator task. When
 * an account has never used M3 and no administrator row exists, the mapping stays unknown and the
 * outbox keeps the item pending instead of inventing an id.</p>
 */
@Service
public class IdentityLink {
    private static final Logger log = LoggerFactory.getLogger(IdentityLink.class);
    private final JdbcTemplate db;
    private final ConcurrentHashMap<String, Long> known = new ConcurrentHashMap<>();
    public IdentityLink(JdbcTemplate db) { this.db = db; }

    /** Called after a verified identity response; a storage failure must never block authentication. */
    public void remember(Actor actor) {
        if (actor == null || actor.id() < 1 || actor.username() == null || actor.username().isBlank()) return;
        if (Long.valueOf(actor.id()).equals(known.get(actor.username()))) return;
        try {
            db.update("""
                INSERT INTO m3_identity_link(username,user_id,linked_at,source) VALUES (?,?,?,'SESSION')
                ON CONFLICT (username) DO UPDATE SET user_id=EXCLUDED.user_id,linked_at=EXCLUDED.linked_at,source='SESSION'
                WHERE m3_identity_link.user_id IS DISTINCT FROM EXCLUDED.user_id
                """, actor.username(), actor.id(), OffsetDateTime.now(ZoneOffset.UTC));
            known.put(actor.username(), actor.id());
        } catch (RuntimeException e) {
            known.remove(actor.username());
            log.warn("M3 identity link unavailable ({})", e.getClass().getSimpleName());
        }
    }

    /** Trusted resolution for a recipient name; null means the account has no verified mapping yet. */
    public Long resolve(String username) {
        if (username == null || username.isBlank()) return null;
        Long cached = known.get(username);
        if (cached != null) return cached;
        var found = db.queryForList("SELECT user_id FROM m3_identity_link WHERE username=?", Long.class, username);
        if (found.isEmpty()) return null;
        known.put(username, found.getFirst());
        return found.getFirst();
    }

    /** Drops the in-process cache, for example after an administrator changes a mapping. */
    public void forget() { known.clear(); }
}
