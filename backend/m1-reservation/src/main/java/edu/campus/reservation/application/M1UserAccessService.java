package edu.campus.reservation.application;

import java.util.List;
import java.util.Locale;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class M1UserAccessService {
    public record UserAccess(List<String> roles, List<String> permissions, List<String> roomScopes) {}

    private final JdbcTemplate db;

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
        db.update("""
            UPDATE m1_user_role SET user_id = ?, display_name = ?
            WHERE username_normalized = ?
              AND (user_id IS DISTINCT FROM ? OR display_name IS DISTINCT FROM ?)
            """, identity.id(), identity.displayName(), normalized, identity.id(), identity.displayName());
    }
}
