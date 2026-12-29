package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import java.util.Set;
import java.util.stream.Collectors;
import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1BootstrapAdminService;
import edu.campus.reservation.application.M1UserAccessService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(properties = {
    "m1.security.csrf-secret=test-only-secret-with-more-than-thirty-two-bytes",
    "m1.checkin.hmac-secret=test-only-check-in-hmac-secret-at-least-32-bytes",
    "m1.bootstrap-admin-username=",
    "m1.scheduler.enabled=false"
})
class M1DatabaseSchemaIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired M1BootstrapAdminService bootstrapAdmin;
    @Autowired M1UserAccessService userAccess;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = M1TestDatabaseGuard.requireDisposable(
            System.getenv("TEST_DB_URL"), System.getenv("M1_TEST_DB_DISPOSABLE"));
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("M1_DB_USER", "campus_m1"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("M1_DB_PASSWORD", ""));
    }

    @Test
    void migrationCreatesM1OwnedTablesAndSettingsStayWithinTheSupportedRange() {
        Set<String> tables = db.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name LIKE 'm1\\_%' ESCAPE '\\'
                """, String.class).stream().collect(Collectors.toSet());
        assertTrue(tables.containsAll(Set.of(
            "m1_room", "m1_opening_hour", "m1_seat", "m1_booking", "m1_booking_event",
            "m1_no_show", "m1_settings", "m1_permission", "m1_role", "m1_role_permission",
            "m1_user_role", "m1_bootstrap_state", "m1_occupancy_block",
            "m1_outbox", "m1_security_attempt")));
        Integer maxHours = db.queryForObject(
            "SELECT max_continuous_hours FROM m1_settings WHERE singleton_id = 1", Integer.class);
        assertTrue(maxHours >= 1 && maxHours <= 24);
    }

    @Test
    void bookingPublicIdIsUuidAndUnique() {
        assertTrue(db.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM information_schema.columns
              WHERE table_schema = 'public' AND table_name = 'm1_booking'
                AND column_name = 'public_id' AND data_type = 'uuid'
            )
            """, Boolean.class));
        assertTrue(db.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM pg_constraint
              WHERE conrelid = 'm1_booking'::regclass
                AND conname = 'm1_booking_public_id_key' AND contype = 'u'
            )
            """, Boolean.class));
    }

    @Test
    void runtimeRoleCannotCreateTablesOrReadIdentityCredentials() {
        assertEquals("campus_m1", db.queryForObject("SELECT current_user", String.class));
        assertThrows(org.springframework.dao.DataAccessException.class,
            () -> db.execute("CREATE TABLE public.m1_forbidden_runtime_ddl(id integer)"));
        assertThrows(org.springframework.dao.DataAccessException.class,
            () -> db.queryForObject("SELECT password_hash FROM iam_user LIMIT 1", String.class));
        assertThrows(org.springframework.dao.DataAccessException.class,
            () -> db.queryForObject("SELECT * FROM spring_session LIMIT 1", (rs, row) -> rs.getString(1)));
    }

    @Test
    void databasePermissionCatalogMatchesTheFixedApiCatalog() {
        Set<String> permissionCodes = db.queryForList(
                "SELECT permission_code FROM m1_permission ORDER BY permission_code", String.class)
            .stream().collect(Collectors.toSet());
        assertEquals(Set.of(
            "m1:availability:read", "m1:booking:create", "m1:booking:self:read",
            "m1:booking:self:cancel", "m1:booking:self:check-in", "m1:rooms:create", "m1:rooms:manage",
            "m1:seats:manage", "m1:statistics:read",
            "m1:roles:manage", "m1:checkin-code:read"), permissionCodes);
    }

    @Test
    void absentBootstrapConfigurationNeverGrantsM1Administrator() {
        String username = "unconfigured-admin-" + UUID.randomUUID().toString().substring(0, 12);
        java.time.OffsetDateTime consumedAtBefore = db.queryForObject(
            "SELECT consumed_at FROM m1_bootstrap_state WHERE singleton_id = 1", java.time.OffsetDateTime.class);
        String consumedByBefore = db.queryForObject(
            "SELECT consumed_by_username FROM m1_bootstrap_state WHERE singleton_id = 1", String.class);

        bootstrapAdmin.initializeIfEligible(new CurrentIdentity(91, username, "普通用户", "CS"));

        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_user_role WHERE username_normalized = ?", Integer.class, username));
        assertEquals(consumedAtBefore, db.queryForObject(
            "SELECT consumed_at FROM m1_bootstrap_state WHERE singleton_id = 1", java.time.OffsetDateTime.class));
        assertEquals(consumedByBefore, db.queryForObject(
            "SELECT consumed_by_username FROM m1_bootstrap_state WHERE singleton_id = 1", String.class));
    }

    @Test
    void deactivatedRoomAndSeatCodesCannotBeReused() {
        String roomCode = createRoom();
        String seatCode = "S-" + UUID.randomUUID();
        db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type) VALUES (?, ?, 'NONE')", seatCode, roomCode);
        db.update("UPDATE m1_room SET active = false WHERE room_code = ?", roomCode);
        db.update("UPDATE m1_seat SET active = false WHERE seat_code = ?", seatCode);

        assertThrows(org.springframework.dao.DataAccessException.class,
            () -> db.update("INSERT INTO m1_room(room_code, name) VALUES (?, 'reused')", roomCode));
        assertThrows(org.springframework.dao.DataAccessException.class,
            () -> db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type) VALUES (?, ?, 'NONE')", seatCode, roomCode));
    }

    @Test
    void openingHoursRejectOverlapButAllowAdjacentWindows() {
        String roomCode = createRoom();
        db.update("INSERT INTO m1_opening_hour(room_code, day_of_week, opens_at, closes_at) VALUES (?, 1, '09:00', '12:00')", roomCode);

        assertThrows(org.springframework.dao.DataAccessException.class,
            () -> db.update("INSERT INTO m1_opening_hour(room_code, day_of_week, opens_at, closes_at) VALUES (?, 1, '11:00', '13:00')", roomCode));
        assertEquals(1, db.update(
            "INSERT INTO m1_opening_hour(room_code, day_of_week, opens_at, closes_at) VALUES (?, 1, '12:00', '13:00')", roomCode));
    }

    @Test
    void activeBookingsRejectOverlapAndNonHourlyBoundariesButAllowAdjacentWindows() {
        String roomCode = createRoom();
        String seatCode = "S-" + UUID.randomUUID();
        db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type) VALUES (?, ?, 'NONE')", seatCode, roomCode);
        db.update("""
            INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status)
            VALUES (1, 'test-user', '测试用户', ?, ?, '2030-01-01 10:00:00+00', '2030-01-01 11:00:00+00', 'RESERVED')
            """, roomCode, seatCode);

        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("""
            INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status)
            VALUES (2, 'other-user', '其他用户', ?, ?, '2030-01-01 10:30:00+00', '2030-01-01 11:30:00+00', 'RESERVED')
            """, roomCode, seatCode));
        assertEquals(1, db.update("""
            INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status)
            VALUES (2, 'other-user', '其他用户', ?, ?, '2030-01-01 11:00:00+00', '2030-01-01 12:00:00+00', 'RESERVED')
            """, roomCode, seatCode));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("""
            INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status)
            VALUES (3, 'late-user', '迟到用户', ?, ?, '2030-01-01 12:30:00+00', '2030-01-01 13:30:00+00', 'RESERVED')
            """, roomCode, seatCode));
    }

    @Test
    void outletTypeMatchesThePublishedApiCatalog() {
        String roomCode = createRoom();
        String seatCode = "S-" + UUID.randomUUID();

        assertEquals(1, db.update(
            "INSERT INTO m1_seat(seat_code, room_code, outlet_type) VALUES (?, ?, 'MOVABLE_RAIL')", seatCode, roomCode));
    }

    @Test
    void roomScopesAreStoredPerUsernameRatherThanSharedAcrossRoleAssignments() {
        assertTrue(db.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM information_schema.tables
              WHERE table_schema = 'public' AND table_name = 'm1_user_room_scope'
            )
            """, Boolean.class));
    }

    @Test
    void usersWithTheSameRoleKeepIndependentRoomScopes() {
        String roomOne = createRoom();
        String roomTwo = createRoom();
        String userOne = "scope-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String userTwo = "scope-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String role = "SCOPE_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
        db.update("INSERT INTO m1_role(role_code, name) VALUES (?, '测试范围管理员')", role);
        db.update("INSERT INTO m1_role_permission(role_id, permission_code) SELECT role_id, 'm1:rooms:manage' FROM m1_role WHERE role_code = ?", role);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) SELECT ?, 92, ?, role_id FROM m1_role WHERE role_code = ?",
            userOne, "用户一", role);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) SELECT ?, 93, ?, role_id FROM m1_role WHERE role_code = ?",
            userTwo, "用户二", role);
        db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)", userOne, roomOne);
        db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)", userTwo, roomTwo);

        assertEquals(java.util.List.of(roomOne), userAccess.findFor(userOne).roomScopes());
        assertEquals(java.util.List.of(roomTwo), userAccess.findFor(userTwo).roomScopes());
    }

    private String createRoom() {
        String roomCode = "R-" + UUID.randomUUID();
        db.update("INSERT INTO m1_room(room_code, name, department_code) VALUES (?, '测试房间', 'CS')", roomCode);
        return roomCode;
    }

}
