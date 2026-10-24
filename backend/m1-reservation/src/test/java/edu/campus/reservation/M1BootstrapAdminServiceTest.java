package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1BootstrapAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class M1BootstrapAdminServiceTest {
    @Test
    void emptyConfigurationDoesNotReadOrChangeBootstrapState() {
        BootstrapJdbcTemplate db = new BootstrapJdbcTemplate();

        service(db, "").initializeIfEligible(new CurrentIdentity(1, "ordinary-user", "普通用户", "CS"));

        assertEquals(0, db.markerReads);
        assertEquals(0, db.roleAssignments);
        assertFalse(db.consumed);
    }

    @Test
    void matchingIdentityConsumesTheBootstrapOnceWithNormalizedUsername() {
        BootstrapJdbcTemplate db = new BootstrapJdbcTemplate();

        service(db, "First-Admin").initializeIfEligible(new CurrentIdentity(77, "FIRST-ADMIN", "首位管理员", "CS"));

        assertTrue(db.consumed);
        assertEquals("first-admin", db.consumedBy);
        assertEquals("first-admin", db.assignedUsername);
        assertEquals(77L, db.assignedUserId);
        assertEquals("首位管理员", db.assignedDisplayName);
        assertEquals(1, db.roleAssignments);
    }

    @Test
    void aConsumedBootstrapCannotGrantAnotherAdministrator() {
        BootstrapJdbcTemplate db = new BootstrapJdbcTemplate();
        db.consumed = true;
        db.consumedBy = "first-admin";

        service(db, "second-admin").initializeIfEligible(new CurrentIdentity(88, "second-admin", "其他用户", "CS"));

        assertTrue(db.consumed);
        assertEquals("first-admin", db.consumedBy);
        assertEquals(0, db.roleAssignments);
    }

    @Test
    void observedConsumptionSkipsTheStateQueryOnSubsequentRequests() {
        BootstrapJdbcTemplate db = new BootstrapJdbcTemplate();
        db.consumed = true;
        M1BootstrapAdminService service = service(db, "first-admin");

        service.initializeIfEligible(new CurrentIdentity(1, "first-admin", "管理员", "CS"));
        assertEquals(1, db.markerReads);

        service.initializeIfEligible(new CurrentIdentity(1, "first-admin", "管理员", "CS"));
        assertEquals(1, db.markerReads);
        assertEquals(0, db.roleAssignments);
    }

    @Test
    void missingM1AdminRoleDoesNotConsumeTheBootstrap() {
        BootstrapJdbcTemplate db = new BootstrapJdbcTemplate();
        db.adminRoleExists = false;

        assertThrows(org.springframework.dao.DataRetrievalFailureException.class,
            () -> service(db, "first-admin").initializeIfEligible(
                new CurrentIdentity(77, "first-admin", "首位管理员", "CS")));

        assertFalse(db.consumed);
        assertEquals(0, db.roleAssignments);
    }

    private static M1BootstrapAdminService service(BootstrapJdbcTemplate db, String configuredUsername) {
        return new M1BootstrapAdminService(db, configuredUsername);
    }

    private static final class BootstrapJdbcTemplate extends JdbcTemplate {
        private boolean consumed;
        private boolean adminRoleExists = true;
        private int markerReads;
        private int roleAssignments;
        private String consumedBy;
        private String assignedUsername;
        private Long assignedUserId;
        private String assignedDisplayName;

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType) {
            return readMarker(sql, requiredType);
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            return readMarker(sql, requiredType);
        }

        private <T> T readMarker(String sql, Class<T> requiredType) {
            if (!sql.startsWith("SELECT consumed_at IS NOT NULL FROM m1_bootstrap_state")) {
                throw new AssertionError("Unexpected query: " + sql);
            }
            markerReads++;
            return requiredType.cast(Boolean.valueOf(consumed));
        }

        @Override
        public int update(String sql, Object... args) {
            if (sql.startsWith("INSERT INTO m1_user_role")) {
                if (!adminRoleExists) return 0;
                assignedUsername = (String) args[0];
                assignedUserId = ((Number) args[1]).longValue();
                assignedDisplayName = (String) args[2];
                roleAssignments++;
                return 1;
            }
            if (sql.startsWith("UPDATE m1_bootstrap_state")) {
                consumed = true;
                consumedBy = (String) args[0];
                return 1;
            }
            throw new AssertionError("Unexpected update: " + sql);
        }
    }
}
