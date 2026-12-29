package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.IdentityClient;
import edu.campus.reservation.security.M1CsrfService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@EnabledIfEnvironmentVariable(named = "M1_TEST_DB_DISPOSABLE", matches = "(?i)true")
@SpringBootTest(properties = {
    "m1.security.csrf-secret=test-only-secret-with-more-than-thirty-two-bytes",
    "m1.checkin.hmac-secret=test-only-check-in-hmac-secret-at-least-32-bytes",
    "m1.bootstrap-admin-username=", "m1.scheduler.enabled=false"
})
@AutoConfigureMockMvc
class M1BuildingRoomStatisticsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired M1CsrfService csrf;
    @MockitoBean IdentityClient identity;
    private String admin;
    private String scoped;
    private String student;
    private String manager;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = M1TestDatabaseGuard.requireDisposable(System.getenv("TEST_DB_URL"),
            System.getenv("M1_TEST_DB_DISPOSABLE"));
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("M1_DB_USER", "campus_m1"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("M1_DB_PASSWORD", ""));
    }

    @BeforeEach
    void setup() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        admin = "admin-" + suffix;
        scoped = "stats-" + suffix;
        student = "student-" + suffix;
        manager = "manager-" + suffix;
        when(identity.authenticate(anyString())).thenAnswer(invocation -> {
            String session = invocation.getArgument(0);
            String username = session.equals("admin-session") ? admin
                : session.equals("stats-session") ? scoped
                : session.equals("student-session") ? student
                : session.equals("manager-session") ? manager : "guest-" + suffix;
            return new CurrentIdentity(42, username, username, "CS");
        });
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) "
            + "SELECT ?, 42, ?, role_id FROM m1_role WHERE role_code = 'M1_ADMIN'", admin, admin);
        String role = "STATS_" + suffix.toUpperCase();
        db.update("INSERT INTO m1_role(role_code, name) VALUES (?, 'Statistics test')", role);
        db.update("INSERT INTO m1_role_permission(role_id, permission_code) "
            + "SELECT role_id, 'm1:statistics:read' FROM m1_role WHERE role_code = ?", role);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) "
            + "SELECT ?, 42, ?, role_id FROM m1_role WHERE role_code = ?", scoped, scoped, role);
        String availabilityRole = "AVAIL_" + suffix.toUpperCase();
        db.update("INSERT INTO m1_role(role_code, name) VALUES (?, 'Student test')", availabilityRole);
        db.update("INSERT INTO m1_role_permission(role_id, permission_code) "
            + "SELECT role_id, 'm1:availability:read' FROM m1_role WHERE role_code = ?", availabilityRole);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) "
            + "SELECT ?, 42, ?, role_id FROM m1_role WHERE role_code = ?", student, student, availabilityRole);
        String roomRole = "ROOMS_" + suffix.toUpperCase();
        db.update("INSERT INTO m1_role(role_code, name) VALUES (?, 'Room manager test')", roomRole);
        db.update("INSERT INTO m1_role_permission(role_id, permission_code) "
            + "SELECT role_id, 'm1:rooms:manage' FROM m1_role WHERE role_code = ?", roomRole);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) "
            + "SELECT ?, 42, ?, role_id FROM m1_role WHERE role_code = ?", manager, manager, roomRole);
    }

    @Test
    void buildingDictionaryRequiresSessionAndIsAvailableToStudents() throws Exception {
        mvc.perform(get("/api/v1/m1/buildings")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/m1/buildings").cookie(new Cookie("SESSION", "guest-session")))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/m1/buildings").cookie(new Cookie("SESSION", "student-session")))
            .andExpect(status().isOk())
            .andExpect(content().json("""
                [{"buildingCode":"JA","buildingName":"A教学楼"},
                 {"buildingCode":"JB","buildingName":"智华楼"}]
                """, true));
        mvc.perform(get("/api/v1/m1/buildings").cookie(new Cookie("SESSION", "admin-session")))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/m1/buildings").cookie(new Cookie("SESSION", "stats-session")))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/m1/buildings").cookie(new Cookie("SESSION", "manager-session")))
            .andExpect(status().isOk());
    }

    @Test
    void creationPersistsExactlyTwelveSeatsAndDuplicateDoesNotAddAny() throws Exception {
        String code = numericRoom("JA");
        String body = roomBody(code, ",\"buildingCode\":\"JA\",\"seatCount\":12");
        mvc.perform(adminPost(body)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.buildingCode").value("JA"));
        List<String> seats = db.queryForList("SELECT seat_code FROM m1_seat WHERE room_code = ? ORDER BY seat_code",
            String.class, code);
        assertEquals(List.of(code + "-01", code + "-02", code + "-03", code + "-04", code + "-05",
            code + "-06", code + "-07", code + "-08", code + "-09", code + "-10", code + "-11", code + "-12"), seats);
        mvc.perform(adminPost(body)).andExpect(status().isConflict());
        assertEquals(12, db.queryForObject("SELECT count(*) FROM m1_seat WHERE room_code = ?", Integer.class, code));
    }

    @Test
    void invalidOrMismatchedSeatInputsAreRejected() throws Exception {
        String code = numericRoom("JA");
        for (String fields : List.of(",\"buildingCode\":\"JA\",\"seatCount\":0",
            ",\"buildingCode\":\"JA\",\"seatCount\":1.5",
            ",\"buildingCode\":\"JA\",\"seatCount\":2147483648",
            ",\"buildingCode\":\"JA\",\"seatCount\":100001",
            ",\"buildingCode\":\"JB\",\"seatCount\":2",
            ",\"buildingCode\":\"ZZ\",\"seatCount\":2",
            ",\"seatCount\":2",
            ",\"buildingCode\":\"JA\"")) {
            mvc.perform(adminPost(roomBody(code, fields))).andExpect(status().isBadRequest());
        }
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_room WHERE room_code = ?", Integer.class, code));
    }

    @Test
    void createsMoreThanTenThousandSeatsWithoutAnUndocumentedLimit() throws Exception {
        String code = numericRoom("JA");
        mvc.perform(adminPost(roomBody(code, ",\"buildingCode\":\"JA\",\"seatCount\":10001")))
            .andExpect(status().isCreated());
        assertEquals(10001, db.queryForObject("SELECT count(*) FROM m1_seat WHERE room_code = ?", Integer.class, code));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_seat WHERE seat_code = ?", Integer.class, code + "-10001"));
    }

    @Test
    void sameNumberInDifferentBuildingsCreatesDistinctRoomsAndSeats() throws Exception {
        String suffix = "00" + numericRoom("JA").substring(2);
        String ja = "JA" + suffix;
        String jb = "JB" + suffix;
        mvc.perform(adminPost(roomBody(ja, ",\"buildingCode\":\"JA\",\"seatCount\":1")))
            .andExpect(status().isCreated());
        mvc.perform(adminPost(roomBody(jb, ",\"buildingCode\":\"JB\",\"seatCount\":1")))
            .andExpect(status().isCreated());
        assertEquals(List.of(ja + "-01", jb + "-01"), db.queryForList(
            "SELECT seat_code FROM m1_seat WHERE room_code IN (?, ?) ORDER BY seat_code", String.class, ja, jb));
    }

    @Test
    void statisticsOnlyUserCannotCreateRoomsOrSeats() throws Exception {
        String code = numericRoom("JA");
        mvc.perform(post("/api/v1/m1/admin/rooms").cookie(new Cookie("SESSION", "stats-session"))
                .header("Origin", "http://127.0.0.1:5173")
                .header("X-M1-CSRF", csrf.issue("stats-session").token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(roomBody(code, ",\"buildingCode\":\"JA\",\"seatCount\":2")))
            .andExpect(status().isForbidden());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_room WHERE room_code = ?", Integer.class, code));
    }

    @Test
    void simultaneousCreationCreatesOneRoomAndOneSetOfSeats() throws Exception {
        String code = numericRoom("JB");
        String body = roomBody(code, ",\"buildingCode\":\"JB\",\"seatCount\":12");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> mvc.perform(adminPost(body)).andReturn().getResponse().getStatus());
            var second = executor.submit(() -> mvc.perform(adminPost(body)).andReturn().getResponse().getStatus());
            assertEquals(List.of(201, 409), java.util.stream.Stream.of(first.get(), second.get()).sorted().toList());
        }
        assertEquals(12, db.queryForObject("SELECT count(*) FROM m1_seat WHERE room_code = ?", Integer.class, code));
    }

    @Test
    void generatedSeatsContributeToOpenHoursUntilWholeRoomIsBlocked() throws Exception {
        String code = numericRoom("JA");
        mvc.perform(adminPost(roomBody(code, ",\"buildingCode\":\"JA\",\"seatCount\":12")))
            .andExpect(status().isCreated());
        Cookie session = new Cookie("SESSION", "admin-session");
        mvc.perform(get("/api/v1/m1/admin/statistics").param("from", "2026-12-14")
                .param("to", "2026-12-14").param("roomCode", code).cookie(session))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].openSeatHours").value(12.0));
        db.update("""
            INSERT INTO m1_occupancy_block(source, source_id, source_version, room_code, state, starts_at, ends_at, reason)
            VALUES ('M2', ?, 1, ?, 'ACTIVE', '2026-12-14 09:00:00+08', '2026-12-14 10:00:00+08', 'test')
            """, UUID.randomUUID().toString(), code);
        mvc.perform(get("/api/v1/m1/admin/statistics").param("from", "2026-12-14")
                .param("to", "2026-12-14").param("roomCode", code).cookie(session))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].openSeatHours").value(0.0));
    }

    @Test
    void seatConflictRollsBackRoomOpeningHoursAndOtherSeats() throws Exception {
        String code = numericRoom("JA");
        String legacy = "LEGACY-" + UUID.randomUUID();
        db.update("INSERT INTO m1_room(room_code,name,active) VALUES (?, 'existing', true)", legacy);
        db.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type,active) VALUES (?, ?, 'NONE', true)",
            code + "-02", legacy);
        mvc.perform(adminPost(roomBody(code, ",\"buildingCode\":\"JA\",\"seatCount\":3")))
            .andExpect(status().isConflict());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_room WHERE room_code = ?", Integer.class, code));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_seat WHERE seat_code = ?", Integer.class, code + "-01"));
    }

    @Test
    void legacyClientCanCreateRoomWithoutBuildingOrSeats() throws Exception {
        String code = "LEGACY-" + UUID.randomUUID();
        mvc.perform(adminPost(roomBody(code, ""))).andExpect(status().isCreated());
        assertNull(db.queryForObject("SELECT building_code FROM m1_room WHERE room_code = ?", String.class, code));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_seat WHERE room_code = ?", Integer.class, code));
    }

    @Test
    void statisticsSelectorAndResultsRestrictBuildingsAndRoomScopes() throws Exception {
        String ja = numericRoom("JA");
        String jb = numericRoom("JB");
        String hidden = numericRoom("JB");
        String legacy = "LEGACY-" + UUID.randomUUID();
        for (String code : List.of(ja, jb, hidden, legacy)) {
            db.update("INSERT INTO m1_room(room_code,name,active) VALUES (?, 'test room', true)", code);
        }
        for (String code : List.of(ja, jb, legacy)) {
            db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)", scoped, code);
        }
        Cookie session = new Cookie("SESSION", "stats-session");
        mvc.perform(get("/api/v1/m1/admin/statistics/rooms").param("buildingCode", "JB").cookie(session))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].roomCode").value(jb));
        mvc.perform(get("/api/v1/m1/admin/statistics/rooms").cookie(session))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
        mvc.perform(get("/api/v1/m1/admin/statistics").param("from", "2026-12-14")
                .param("to", "2026-12-14").param("buildingCode", "JB").cookie(session))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].roomCode").value(jb))
            .andExpect(jsonPath("$[0].buildingName").value("智华楼"));
        mvc.perform(get("/api/v1/m1/admin/statistics").param("from", "2026-12-14")
                .param("to", "2026-12-14").param("roomCode", hidden).cookie(session))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/m1/admin/statistics/rooms").cookie(new Cookie("SESSION", "student-session")))
            .andExpect(status().isForbidden());
    }

    @Test
    void creatorCanOnlyInitializeNewRoomsAndCannotEditEvenTheirOwnRoom() throws Exception {
        String code = numericRoom("JA");
        String body = roomBody(code, ",\"buildingCode\":\"JA\",\"seatCount\":2");
        String rooms = "/api/v1/m1/admin/rooms";
        Cookie session = new Cookie("SESSION", "manager-session");
        mvc.perform(asManager(post(rooms), body)).andExpect(status().isForbidden());
        db.update("DELETE FROM m1_user_role WHERE username_normalized = ?", manager);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) "
            + "SELECT ?, 42, ?, role_id FROM m1_role WHERE role_code = 'M1_ROOM_CREATOR'", manager, manager);
        mvc.perform(get("/api/v1/m1/buildings").cookie(session)).andExpect(status().isOk());
        mvc.perform(asManager(post(rooms), roomBody(code, ""))).andExpect(status().isBadRequest());
        mvc.perform(asManager(post(rooms), body)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.roomCode").value(code));
        mvc.perform(asManager(post(rooms), body)).andExpect(status().isConflict());
        assertEquals(List.of(code + "-01", code + "-02"), db.queryForList(
            "SELECT seat_code FROM m1_seat WHERE room_code = ? ORDER BY seat_code", String.class, code));
        for (String path : List.of("rooms", "seats", "settings", "roles", "role-assignments", "statistics/rooms")) {
            mvc.perform(get("/api/v1/m1/admin/" + path).cookie(session)).andExpect(status().isForbidden());
        }
        mvc.perform(asManager(patch(rooms + "/" + code), roomBody(code, "").replace("Test", "Edit")))
            .andExpect(status().isForbidden());
        assertEquals("Test", db.queryForObject("SELECT name FROM m1_room WHERE room_code = ?", String.class, code));
        db.update("DELETE FROM m1_user_role WHERE username_normalized = ?", manager);
        mvc.perform(asManager(post(rooms), body)).andExpect(status().isForbidden());
    }

    private MockHttpServletRequestBuilder asManager(MockHttpServletRequestBuilder request, String body) {
        return request.cookie(new Cookie("SESSION", "manager-session"))
            .header("Origin", "http://127.0.0.1:5173")
            .header("X-M1-CSRF", csrf.issue("manager-session").token())
            .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder adminPost(String body) {
        return post("/api/v1/m1/admin/rooms").cookie(new Cookie("SESSION", "admin-session"))
            .header("Origin", "http://127.0.0.1:5173")
            .header("X-M1-CSRF", csrf.issue("admin-session").token())
            .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String roomBody(String code, String extra) {
        return "{\"roomCode\":\"" + code + "\",\"name\":\"Test\",\"active\":true,"
            + "\"allowedDepartmentCode\":null,\"openingWindows\":[{\"dayOfWeek\":1,"
            + "\"opensAt\":\"09:00\",\"closesAt\":\"10:00\"}]" + extra + "}";
    }

    private String numericRoom(String building) {
        return building + Long.toUnsignedString(UUID.randomUUID().getLeastSignificantBits()).substring(0, 12);
    }
}
