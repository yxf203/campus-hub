package edu.campus.reservation.application;

import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class M1BootstrapAdminService {
    private final JdbcTemplate db;
    private final String configuredUsername;

    public M1BootstrapAdminService(
        JdbcTemplate db,
        @Value("${m1.bootstrap-admin-username:}") String configuredUsername
    ) {
        this.db = db;
        this.configuredUsername = normalize(configuredUsername);
    }

    @Transactional
    public void initializeIfEligible(CurrentIdentity identity) {
        if (configuredUsername.isEmpty()) return;

        Boolean alreadyConsumed = db.queryForObject(
            "SELECT consumed_at IS NOT NULL FROM m1_bootstrap_state WHERE singleton_id = 1", Boolean.class);
        if (Boolean.TRUE.equals(alreadyConsumed) || !configuredUsername.equals(normalize(identity.username()))) return;

        Boolean consumed = db.queryForObject(
            "SELECT consumed_at IS NOT NULL FROM m1_bootstrap_state WHERE singleton_id = 1 FOR UPDATE",
            Boolean.class);
        if (Boolean.TRUE.equals(consumed)) return;

        int assigned = db.update("""
            INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id, assigned_by_username)
            SELECT ?, ?, ?, role_id, NULL FROM m1_role WHERE role_code = 'M1_ADMIN'
            ON CONFLICT (username_normalized, role_id) DO UPDATE
            SET user_id = EXCLUDED.user_id, display_name = EXCLUDED.display_name
            """, configuredUsername, identity.id(), identity.displayName());
        if (assigned != 1) throw new DataRetrievalFailureException("M1_ADMIN bootstrap role is missing");

        db.update("""
            UPDATE m1_bootstrap_state
            SET consumed_at = now(), consumed_by_username = ?
            WHERE singleton_id = 1 AND consumed_at IS NULL
            """, configuredUsername);
    }

    private static String normalize(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }
}
