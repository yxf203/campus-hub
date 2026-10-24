package edu.campus.reservation.application;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class M1UserAccessService {
    public record UserAccess(List<String> roles, List<String> permissions, List<String> roomScopes) {}

    private static final long SNAPSHOT_SYNC_TTL_NANOS = Duration.ofSeconds(60).toNanos();

    private final JdbcTemplate db;
    private final Map<String, Snapshot> syncedSnapshots = new ConcurrentHashMap<>();

    public M1UserAccessService(JdbcTemplate db) {
        this.db = db;
    }

    public UserAccess findFor(String username) {
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        List<String> roles = db.queryForList("""
            SELECT DISTINCT r.role_code
            FROM m1_user_role ur
            JOIN m1_role r ON r.role_id = ur.role_id
            WHERE ur.username_normalized = ? AND r.active = true
            ORDER BY r.role_code
            """, String.class, normalized);
        List<String> permissions = db.queryForList("""
            SELECT DISTINCT rp.permission_code
            FROM m1_user_role ur
            JOIN m1_role r ON r.role_id = ur.role_id
            JOIN m1_role_permission rp ON rp.role_id = r.role_id
            WHERE ur.username_normalized = ? AND r.active = true
            ORDER BY rp.permission_code
            """, String.class, normalized);
        List<String> roomScopes = db.queryForList("""
            SELECT DISTINCT urs.room_code
            FROM m1_user_role ur
            JOIN m1_role r ON r.role_id = ur.role_id
            JOIN m1_user_room_scope urs ON urs.username_normalized = ur.username_normalized
            WHERE ur.username_normalized = ? AND r.active = true
            ORDER BY urs.room_code
            """, String.class, normalized);
        return new UserAccess(roles, permissions, roomScopes);
    }

    public void refreshIdentitySnapshot(CurrentIdentity identity) {
        String normalized = identity.username().trim().toLowerCase(Locale.ROOT);
        long now = System.nanoTime();
        Snapshot cached = syncedSnapshots.get(normalized);
        // The snapshot back-fills m1_user_role rows that were assigned by username
        // before the identity resolved (V006). It must therefore keep running
        // periodically, but not on every request: skip within a short TTL and re-run
        // once it lapses so a newly assigned role is filled within the TTL window.
        if (cached != null && cached.id() == identity.id()
            && Objects.equals(cached.displayName(), identity.displayName())
            && now - cached.syncedAtNanos() < SNAPSHOT_SYNC_TTL_NANOS) {
            return;
        }
        db.update("""
            UPDATE m1_user_role SET user_id = ?, display_name = ?
            WHERE username_normalized = ?
              AND (user_id IS DISTINCT FROM ? OR display_name IS DISTINCT FROM ?)
            """, identity.id(), identity.displayName(), normalized, identity.id(), identity.displayName());
        syncedSnapshots.put(normalized, new Snapshot(identity.id(), identity.displayName(), now));
    }

    private record Snapshot(long id, String displayName, long syncedAtNanos) {}
}
