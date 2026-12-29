package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import javax.sql.DataSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.*;
import edu.campus.reservation.M1ReservationApplication;
import edu.campus.reservation.booking.DailyCheckInCode;
import edu.campus.reservation.booking.ReservationScheduler;
import edu.campus.reservation.notification.MailTransport;
import edu.campus.reservation.notification.VerifiedEmailProvider;
import edu.campus.reservation.security.InternalCredentialVerifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(classes = M1ReservationApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(M1SecurityIntegrationTest.IntegrationClockConfiguration.class)
class M1SecurityIntegrationTest {
    private static final String CHECKIN_TEST_SECRET = "test-only-check-in-hmac-secret-at-least-32-bytes";
    private static final AtomicInteger identityStatus = new AtomicInteger(200);
    private static final AtomicReference<String> identityBody = new AtomicReference<>(
        "{\"id\":42,\"username\":\"member\",\"displayName\":\"测试学生\",\"departmentCode\":\"CS\",\"roles\":[\"MEMBER\"],\"permissions\":[\"workspace:read\"]}");
    private static final AtomicReference<String> lastCookie = new AtomicReference<>();
    private static final AtomicInteger identityCalls = new AtomicInteger();
    private static final AtomicLong delayMillis = new AtomicLong();
    private static final AtomicReference<String> riskBody = new AtomicReference<>("{\"items\":[]}");
    private static final AtomicInteger riskStatus = new AtomicInteger(200);
    private static final HttpServer identityServer = startIdentityServer();
    private static final ObjectMapper json = new ObjectMapper();

    @LocalServerPort int port;
    @Autowired ApplicationContext applicationContext;
    @Autowired JdbcTemplate db;
    @Autowired DataSource dataSource;
    @Autowired MutableClock testClock;
    @Autowired ReservationScheduler reservationScheduler;
    @Autowired edu.campus.reservation.notification.OutboxDeliveryService outboxDeliveryService;
    @Autowired TestVerifiedEmailProvider verifiedEmailProvider;
    @Autowired TestMailTransport testMailTransport;
    private String testMemberUsername;
    private String testAdminUsername;

    @TestConfiguration(proxyBeanMethods = false)
    static class IntegrationClockConfiguration {
        @Bean
        @Primary
        MutableClock integrationClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        TestVerifiedEmailProvider integrationEmailProvider() {
            return new TestVerifiedEmailProvider();
        }

        @Bean
        @Primary
        TestMailTransport integrationMailTransport() {
            return new TestMailTransport();
        }
    }

    static final class TestVerifiedEmailProvider implements VerifiedEmailProvider {
        private final ConcurrentMap<String, String> emails = new ConcurrentHashMap<>();

        void set(String username, String email) {
            emails.put(username, email);
        }

        void clear() {
            emails.clear();
        }

        @Override
        public java.util.Optional<String> findVerifiedEmail(String username) {
            return java.util.Optional.ofNullable(emails.get(username));
        }
    }

    static final class TestMailTransport implements MailTransport {
        private final AtomicBoolean configured = new AtomicBoolean();
        private final AtomicBoolean fail = new AtomicBoolean();
        private final AtomicInteger sendAttempts = new AtomicInteger();
        private final java.util.concurrent.CopyOnWriteArrayList<MailTransport.Email> sent =
            new java.util.concurrent.CopyOnWriteArrayList<>();

        void configure(boolean value) { configured.set(value); }
        void fail(boolean value) { fail.set(value); }
        int sentCount() { return sent.size(); }
        int sendAttempts() { return sendAttempts.get(); }
        MailTransport.Email lastSent() { return sent.isEmpty() ? null : sent.getLast(); }
        void reset() { configured.set(false); fail.set(false); sendAttempts.set(0); sent.clear(); }

        @Override
        public boolean isConfigured() { return configured.get(); }

        @Override
        public void send(MailTransport.Email email) {
            sendAttempts.incrementAndGet();
            if (fail.get()) throw new IllegalStateException("test SMTP failure");
            sent.add(email);
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;
        private final ZoneId zone;

        MutableClock() {
            this(new AtomicReference<>(Instant.now()), ZoneId.of("UTC"));
        }

        private MutableClock(AtomicReference<Instant> current, ZoneId zone) {
            this.current = current;
            this.zone = zone;
        }

        void setInstant(Instant instant) {
            current.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this.zone.equals(zone) ? this : new MutableClock(current, zone);
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    private static HttpServer startIdentityServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newFixedThreadPool(4, task -> {
                Thread thread = new Thread(task);
                thread.setDaemon(true);
                return thread;
            }));
            server.createContext("/api/v1/auth/me", exchange -> {
                identityCalls.incrementAndGet();
                lastCookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
                long delay = delayMillis.get();
                if (delay > 0) {
                    try { Thread.sleep(delay); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                }
                respond(exchange, identityStatus.get(), identityBody.get());
            });
            server.createContext("/api/v1/internal/m2/booking-risks", exchange ->
                respond(exchange, riskStatus.get(), riskBody.get()));
            server.start();
            return server;
        } catch (IOException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("m1.identity.base-url", () -> "http://127.0.0.1:" + identityServer.getAddress().getPort());
        registry.add("m1.m2-risk.url", () -> "http://127.0.0.1:" + identityServer.getAddress().getPort()
            + "/api/v1/internal/m2/booking-risks");
        registry.add("m1.m2-risk.token", () -> "test-only-risk-service-token");
        registry.add("spring.datasource.url", M1SecurityIntegrationTest::testDatabaseUrl);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("M1_DB_USER", "campus_m1"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("M1_DB_PASSWORD", ""));
        registry.add("m1.identity.timeout", () -> "250ms");
        registry.add("m1.security.csrf-secret", () -> "test-only-secret-with-more-than-thirty-two-bytes");
        registry.add("m1.security.public-origin", () -> "http://127.0.0.1:5173");
        registry.add("m1.security.csrf-ttl", () -> "250ms");
        registry.add("m1.checkin.hmac-secret", () -> CHECKIN_TEST_SECRET);
        registry.add("m1.bootstrap-admin-username", () -> "");
        registry.add("m1.scheduler.enabled", () -> "false");
        registry.add("m1.internal.m2-token", () -> "m2-test-token-0123456789abcdef0123456789abcdef");
        registry.add("m1.internal.m3-token", () -> "m3-test-token-0123456789abcdef0123456789abcdef");
    }

    private static String testDatabaseUrl() {
        return M1TestDatabaseGuard.requireDisposable(
            System.getenv("TEST_DB_URL"), System.getenv("M1_TEST_DB_DISPOSABLE"));
    }

    @BeforeEach
    void resetIdentity() {
        testClock.setInstant(Instant.now());
        verifiedEmailProvider.clear();
        testMailTransport.reset();
        testMemberUsername = "test-member-" + java.util.UUID.randomUUID().toString().substring(0, 12);
        testAdminUsername = "test-admin-" + java.util.UUID.randomUUID().toString().substring(0, 12);
        identityStatus.set(200);
        identityBody.set("{\"id\":42,\"username\":\"%s\",\"displayName\":\"测试学生\",\"departmentCode\":\"CS\",\"roles\":[\"MEMBER\"],\"permissions\":[\"workspace:read\"]}"
            .formatted(testMemberUsername));
        lastCookie.set(null);
        identityCalls.set(0);
        delayMillis.set(0);
        riskBody.set("{\"items\":[]}");
        riskStatus.set(200);
    }

    private HttpResponse<String> request(String method, String path, String session, String csrf, String origin) throws Exception {
        return requestWithBody(method, path, session, csrf, origin, "{}");
    }

    private HttpResponse<String> requestWithBody(String method, String path, String session, String csrf, String origin,
        String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (session != null) builder.header("Cookie", "SESSION=" + session);
        if (csrf != null) builder.header("X-M1-CSRF", csrf);
        if (origin != null) builder.header("Origin", origin);
        if (method.equals("GET")) builder.GET();
        else builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String csrfToken(String session) throws Exception {
        HttpResponse<String> response = request("GET", "/api/v1/m1/csrf", session, null, null);
        assertEquals(200, response.statusCode());
        return json.readTree(response.body()).path("token").asText();
    }

    private HttpResponse<String> internalOccupancyRequest(String source, String sourceId, String token, String body)
        throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/api/v1/m1/internal/occupancy-blocks/" + source + "/" + sourceId))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String occupancyJson(String roomCode, String state, java.time.OffsetDateTime startsAt,
        java.time.OffsetDateTime endsAt, String reason, long sourceVersion) {
        return """
            {"roomCode":"%s","state":"%s","startsAt":"%s","endsAt":%s,"reason":"%s","sourceVersion":%d}
            """.formatted(roomCode, state, startsAt, endsAt == null ? "null" : "\"" + endsAt + "\"",
                reason, sourceVersion);
    }

    private void authenticateAsTestAdmin() {
        Long adminRoleId = db.queryForObject("SELECT role_id FROM m1_role WHERE role_code = 'M1_ADMIN'", Long.class);
        db.update("""
            INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id)
            VALUES (?, 77, '首位管理员', ?)
            ON CONFLICT (username_normalized, role_id) DO NOTHING
            """, testAdminUsername, adminRoleId);
        identityBody.set("{\"id\":77,\"username\":\"%s\",\"displayName\":\"首位管理员\",\"departmentCode\":\"CS\"}"
            .formatted(testAdminUsername));
    }

    private record TestUser(long id, String username, String displayName) {}

    private TestUser grantUserPermissions(String... permissions) {
        String roleCode = "TEST_MEMBER_" + java.util.UUID.randomUUID().toString().replace("-", "")
            .substring(0, 12).toUpperCase();
        Long roleId = db.queryForObject("""
            INSERT INTO m1_role(role_code, name) VALUES (?, 'M1 集成测试角色') RETURNING role_id
            """, Long.class, roleCode);
        for (String permission : permissions) {
            db.update("INSERT INTO m1_role_permission(role_id, permission_code) VALUES (?, ?)", roleId, permission);
        }
        TestUser user = new TestUser(1_000_000_000L + java.util.concurrent.ThreadLocalRandom.current().nextLong(1_000_000_000L),
            "t6-" + java.util.UUID.randomUUID().toString().substring(0, 12), "生命周期测试用户");
        db.update("""
            INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id)
            VALUES (?, ?, ?, ?)
            """, user.username(), user.id(), user.displayName(), roleId);
        authenticateAs(user);
        return user;
    }

    private void authenticateAs(TestUser user) {
        identityBody.set("{\"id\":%d,\"username\":\"%s\",\"displayName\":\"%s\",\"departmentCode\":\"CS\"}"
            .formatted(user.id(), user.username(), user.displayName()));
    }

    private JsonNode error(HttpResponse<String> response, int expectedStatus, String expectedCode) throws Exception {
        assertEquals(expectedStatus, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        JsonNode body = json.readTree(response.body());
        assertEquals(expectedCode, body.path("code").asText());
        assertTrue(body.path("requestId").isTextual());
        assertFalse(response.body().contains("stackTrace"));
        assertFalse(response.body().contains("SESSION="));
        return body;
    }

    private JsonNode jsonSuccess(HttpResponse<String> response, int expectedStatus) throws Exception {
        assertEquals(expectedStatus, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private JsonNode findRoomAvailability(JsonNode rooms, String roomCode) {
        for (JsonNode room : rooms) {
            if (roomCode.equals(room.path("roomCode").asText())) return room;
        }
        return null;
    }

    private record BookingFixture(String roomCode, String seatCode) {}

    private BookingFixture bookingFixture(java.time.LocalDate date, String departmentCode, String opensAt,
        String closesAt, String outletType, boolean roomActive, boolean seatActive) {
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 10).toUpperCase();
        String roomCode = "T5R-" + suffix;
        String seatCode = "T5S-" + suffix;
        db.update("INSERT INTO m1_room(room_code, name, department_code, active) VALUES (?, ?, ?, ?)",
            roomCode, "预约测试 " + suffix, departmentCode, roomActive);
        db.update("""
            INSERT INTO m1_opening_hour(room_code, day_of_week, opens_at, closes_at)
            VALUES (?, ?, ?::time, ?::time)
            """, roomCode, date.getDayOfWeek().getValue(), opensAt, closesAt);
        db.update("""
            INSERT INTO m1_seat(seat_code, room_code, outlet_type, active)
            VALUES (?, ?, ?, ?)
            """, seatCode, roomCode, outletType, seatActive);
        return new BookingFixture(roomCode, seatCode);
    }

    private java.util.UUID seedBooking(long userId, String username, String displayName, BookingFixture fixture,
        java.time.OffsetDateTime startsAt, java.time.OffsetDateTime endsAt, String status) {
        return db.queryForObject("""
            INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING public_id
            """, java.util.UUID.class, userId, username, displayName, fixture.roomCode(), fixture.seatCode(),
            startsAt, endsAt, status);
    }

    private java.time.OffsetDateTime shanghaiTime(java.time.LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(java.time.ZoneId.of("Asia/Shanghai")).toOffsetDateTime();
    }

    private record CheckInFixture(java.util.UUID bookingId, String code) {}

    private record SchedulerFixture(java.util.UUID bookingId, String username) {}

    private SchedulerFixture schedulerFixture(Instant starts, String status) {
        TestUser member = grantUserPermissions("m1:booking:self:read");
        java.time.LocalDate date = starts.atZone(ZoneId.of("Asia/Shanghai")).toLocalDate();
        BookingFixture room = bookingFixture(date, "CS", "00:00", "23:00", "NONE", true, true);
        java.time.OffsetDateTime startsAt = java.time.OffsetDateTime.ofInstant(starts, java.time.ZoneOffset.UTC);
        java.util.UUID bookingId = seedBooking(member.id(), member.username(), member.displayName(), room,
            startsAt, startsAt.plusHours(1), status);
        if ("CHECKED_IN".equals(status)) {
            db.update("UPDATE m1_booking SET checked_in_at = ? WHERE public_id = ?", startsAt, bookingId);
        }
        return new SchedulerFixture(bookingId, member.username());
    }

    private CheckInFixture checkInFixture() {
        TestUser member = grantUserPermissions("m1:booking:self:check-in");
        Instant starts = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        testClock.setInstant(starts);
        java.time.LocalDate date = starts.atZone(ZoneId.of("Asia/Shanghai")).toLocalDate();
        BookingFixture room = bookingFixture(date, "CS", "00:00", "23:00", "NONE", true, true);
        java.time.OffsetDateTime startsAt = java.time.OffsetDateTime.ofInstant(starts, java.time.ZoneOffset.UTC);
        java.util.UUID bookingId = seedBooking(member.id(), member.username(), member.displayName(), room,
            startsAt, startsAt.plusHours(1), "RESERVED");
        String code = new DailyCheckInCode(CHECKIN_TEST_SECRET, testClock).codeFor(room.roomCode(), date);
        return new CheckInFixture(bookingId, code);
    }

    private HttpRequest checkInRequest(java.util.UUID bookingId, String session, String csrf, String code) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/m1/bookings/"
                + bookingId + "/check-in"))
            .header("Cookie", "SESSION=" + session)
            .header("X-M1-CSRF", csrf)
            .header("Origin", "http://127.0.0.1:5173")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"dailyCode\":\"" + code + "\"}"))
            .build();
    }

    private String searchPath(String resource, java.time.LocalDate date, java.time.OffsetDateTime startsAt,
        int durationHours, String roomCode, String outletType) {
        String query = "?date=" + date + "&startsAt="
            + java.net.URLEncoder.encode(startsAt.toString(), StandardCharsets.UTF_8)
            + "&durationHours=" + durationHours;
        if (roomCode != null) query += "&roomCode=" + java.net.URLEncoder.encode(roomCode, StandardCharsets.UTF_8);
        if (outletType != null) query += "&outletType=" + outletType;
        return "/api/v1/m1/" + resource + query;
    }

    private String bookingJson(String seatCode, java.time.OffsetDateTime startsAt, java.time.OffsetDateTime endsAt) {
        return """
            {"seatCode":"%s","startsAt":"%s","endsAt":"%s"}
            """.formatted(seatCode, startsAt, endsAt);
    }

    private HttpResponse<String> createBooking(String session, String seatCode, java.time.OffsetDateTime startsAt,
        int durationHours) throws Exception {
        return requestWithBody("POST", "/api/v1/m1/bookings", session, csrfToken(session),
            "http://127.0.0.1:5173", bookingJson(seatCode, startsAt, startsAt.plusHours(durationHours)));
    }

    private void awaitLockWaiters(String predicate, int minimum) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        int waiters = 0;
        while (System.nanoTime() < deadline) {
            waiters = lockWaiterCount(predicate);
            if (waiters >= minimum) return;
            Thread.sleep(10);
        }
        String activity = db.queryForList("""
            SELECT pid || ':' || usename || ':' || state || ':' || coalesce(wait_event_type, '-') || '/'
                || coalesce(wait_event, '-') || ':blocks=' || pg_blocking_pids(pid)::text || ':' || coalesce(query, '-')
            FROM pg_stat_activity
            WHERE datname = current_database()
            """, String.class).toString();
        assertTrue(waiters >= minimum,
            "expected %d PostgreSQL lock waiters, found %d; active=%s".formatted(minimum, waiters, activity));
    }

    private int lockWaiterCount(String predicate) {
        return db.queryForObject("""
            SELECT count(*) FROM pg_stat_activity
            WHERE datname = current_database() AND usename = current_user
              AND wait_event_type = 'Lock' AND (%s)
            """.formatted(predicate), Integer.class);
    }

    private void awaitAdminProgress(Future<?> deactivation, String predicate) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (deactivation.isDone() || lockWaiterCount(predicate) > 0) return;
            Thread.sleep(10);
        }
        assertTrue(deactivation.isDone() || lockWaiterCount(predicate) > 0,
            "administrator request neither completed nor reached its expected row lock");
    }

    private void assertBookingSerializesWithDeactivation(BookingFixture fixture, java.time.LocalDate date,
        String adminWaitPredicate, String adminPath, String adminBody, String activeTable) throws Exception {
        authenticateAsTestAdmin();
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (Statement lock = blocker.createStatement()) {
                lock.execute("LOCK TABLE m1_booking IN SHARE MODE");
            }

            String bookingCsrf = csrfToken("admin-session");
            Future<HttpResponse<String>> booking = workers.submit(() -> requestWithBody("POST", "/api/v1/m1/bookings",
                "admin-session", bookingCsrf, "http://127.0.0.1:5173",
                bookingJson(fixture.seatCode(), startsAt, startsAt.plusHours(1))));
            awaitLockWaiters("query LIKE '%INSERT INTO m1_booking%'", 1);

            String adminCsrf = csrfToken("admin-session");
            Future<HttpResponse<String>> deactivation = workers.submit(() -> requestWithBody("PATCH", adminPath,
                "admin-session", adminCsrf, "http://127.0.0.1:5173", adminBody));
            awaitAdminProgress(deactivation, adminWaitPredicate);
            blocker.commit();

            HttpResponse<String> bookingResponse = booking.get(10, TimeUnit.SECONDS);
            HttpResponse<String> deactivationResponse = deactivation.get(10, TimeUnit.SECONDS);
            assertEquals(201, bookingResponse.statusCode(), bookingResponse.body());
            error(deactivationResponse, 409, "CONFLICT");
            String codeColumn = activeTable.equals("m1_room") ? "room_code" : "seat_code";
            assertTrue(db.queryForObject("SELECT active FROM " + activeTable + " WHERE " + codeColumn + " = ?",
                Boolean.class, activeTable.equals("m1_room") ? fixture.roomCode() : fixture.seatCode()));
            assertEquals(1, db.queryForObject("""
                SELECT count(*) FROM m1_booking WHERE seat_code = ? AND status IN ('RESERVED','CHECKED_IN')
                  AND ends_at > now()
                """, Integer.class, fixture.seatCode()));
        } finally {
            workers.shutdownNow();
        }
    }

    private void authenticateAsTestAdminForDepartment(String departmentCode) {
        authenticateAsTestAdmin();
        String departmentJson = departmentCode == null ? "null" : "\"" + departmentCode + "\"";
        identityBody.set(("{\"id\":77,\"username\":\"%s\",\"displayName\":\"首位管理员\",\"departmentCode\":%s}")
            .formatted(testAdminUsername, departmentJson));
    }

    @Test
    void missingSessionFailsClosedWithoutCallingIdentity() throws Exception {
        HttpResponse<String> response = request("GET", "/api/v1/m1/me", null, null, null);
        error(response, 401, "UNAUTHENTICATED");
        assertEquals(0, identityCalls.get());
    }

    @Test
    void verifiedSessionIsForwardedToIdentityAndM1DoesNotReuseGlobalPermissions() throws Exception {
        HttpResponse<String> response = request("GET", "/api/v1/m1/me", "opaque-session-value", null, null);
        assertEquals(200, response.statusCode());
        assertEquals("SESSION=opaque-session-value", lastCookie.get());
        JsonNode body = json.readTree(response.body());
        assertEquals(42, body.path("id").asLong());
        assertEquals(testMemberUsername, body.path("username").asText());
        assertEquals("CS", body.path("departmentCode").asText());
        assertFalse(response.body().contains("workspace:read"));
        assertFalse(response.body().contains("opaque-session-value"));
    }

    @Test
    void bootstrapDisabledInIntegrationTestsLeavesGlobalBootstrapStateUntouched() throws Exception {
        java.time.OffsetDateTime consumedAtBefore = db.queryForObject(
            "SELECT consumed_at FROM m1_bootstrap_state WHERE singleton_id = 1", java.time.OffsetDateTime.class);
        String consumedByBefore = db.queryForObject(
            "SELECT consumed_by_username FROM m1_bootstrap_state WHERE singleton_id = 1", String.class);

        HttpResponse<String> response = request("GET", "/api/v1/m1/me", "ordinary-session", null, null);

        assertEquals(200, response.statusCode());
        assertFalse(json.readTree(response.body()).path("roles").toString().contains("M1_ADMIN"));
        assertEquals(consumedAtBefore, db.queryForObject(
            "SELECT consumed_at FROM m1_bootstrap_state WHERE singleton_id = 1", java.time.OffsetDateTime.class));
        assertEquals(consumedByBefore, db.queryForObject(
            "SELECT consumed_by_username FROM m1_bootstrap_state WHERE singleton_id = 1", String.class));
    }

    @Test
    void onlyAnM1ManagerCanReadRoomAdministration() throws Exception {
        HttpResponse<String> ordinary = request("GET", "/api/v1/m1/admin/rooms", "member-session", null, null);
        error(ordinary, 403, "FORBIDDEN");

        authenticateAsTestAdmin();
        HttpResponse<String> administrator = request("GET", "/api/v1/m1/admin/rooms", "admin-session", null, null);

        assertEquals(200, administrator.statusCode());
        assertTrue(json.readTree(administrator.body()).isArray());
    }

    @Test
    void managerCanCreateRoomWithDepartmentRestrictionAndOpeningHours() throws Exception {
        authenticateAsTestAdmin();
        String roomCode = "LIB-" + java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String token = csrfToken("admin-session");
        String body = """
            {"roomCode":"%s","name":"东区自习室","active":true,"allowedDepartmentCode":"CS",
             "openingWindows":[{"dayOfWeek":1,"opensAt":"09:00","closesAt":"18:00"}]}
            """.formatted(roomCode);

        HttpResponse<String> response = requestWithBody("POST", "/api/v1/m1/admin/rooms", "admin-session", token,
            "http://127.0.0.1:5173", body);

        assertEquals(201, response.statusCode(), response.body());
        JsonNode room = json.readTree(response.body());
        assertEquals(roomCode, room.path("roomCode").asText());
        assertEquals("CS", room.path("allowedDepartmentCode").asText());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_opening_hour WHERE room_code = ?", Integer.class, roomCode));
        assertEquals("CS", db.queryForObject("SELECT department_code FROM m1_room WHERE room_code = ?", String.class, roomCode));
    }

    @Test
    void roomAdministrationRejectsCrossMidnightAndOverlappingOpeningHours() throws Exception {
        authenticateAsTestAdmin();
        String crossMidnight = """
            {"roomCode":"LIB-%s","name":"跨夜房间","active":true,"openingWindows":[
             {"dayOfWeek":1,"opensAt":"22:00","closesAt":"02:00"}]}
            """.formatted(java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        HttpResponse<String> invalid = requestWithBody("POST", "/api/v1/m1/admin/rooms", "admin-session", csrfToken("admin-session"),
            "http://127.0.0.1:5173", crossMidnight);
        error(invalid, 400, "INVALID_INPUT");

        String overlapping = """
            {"roomCode":"LIB-%s","name":"重叠时段房间","active":true,"openingWindows":[
             {"dayOfWeek":1,"opensAt":"09:00","closesAt":"12:00"},
             {"dayOfWeek":1,"opensAt":"11:00","closesAt":"13:00"}]}
            """.formatted(java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        error(requestWithBody("POST", "/api/v1/m1/admin/rooms", "admin-session", csrfToken("admin-session"),
            "http://127.0.0.1:5173", overlapping), 409, "CONFLICT");
    }

    @Test
    void futureBookingPreventsSilentSeatDeactivation() throws Exception {
        String roomCode = "ROOM-" + java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String seatCode = "SEAT-" + java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        db.update("INSERT INTO m1_room(room_code, name) VALUES (?, '未来预约测试')", roomCode);
        db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type) VALUES (?, ?, 'NONE')", seatCode, roomCode);
        java.time.OffsetDateTime starts = java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)
            .withMinute(0).withSecond(0).withNano(0).plusHours(2);
        db.update("""
            INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status)
            VALUES (31, 'future-user', '预约用户', ?, ?, ?, ?, 'RESERVED')
            """, roomCode, seatCode, starts, starts.plusHours(1));
        authenticateAsTestAdmin();
        String body = """
            {"seatCode":"%s","roomCode":"%s","active":false,"outletType":"NONE"}
            """.formatted(seatCode, roomCode);

        HttpResponse<String> response = requestWithBody("PATCH", "/api/v1/m1/admin/seats/" + seatCode,
            "admin-session", csrfToken("admin-session"), "http://127.0.0.1:5173", body);

        error(response, 409, "CONFLICT");
        assertTrue(db.queryForObject("SELECT active FROM m1_seat WHERE seat_code = ?", Boolean.class, seatCode));
    }

    @Test
    void concurrentRoomDeactivationCannotFollowSuccessfulBooking() throws Exception {
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "12:00", "NONE", true, true);
        String body = """
            {"roomCode":"%s","name":"并发停用测试","active":false,"allowedDepartmentCode":"CS",
             "openingWindows":[{"dayOfWeek":%d,"opensAt":"09:00","closesAt":"12:00"}]}
            """.formatted(fixture.roomCode(), date.getDayOfWeek().getValue());
        assertBookingSerializesWithDeactivation(fixture, date,
            "(query LIKE '%m1_room%' AND query LIKE '%FOR UPDATE%') OR query LIKE '%UPDATE m1_room SET%'",
            "/api/v1/m1/admin/rooms/" + fixture.roomCode(), body, "m1_room");
    }

    @Test
    void concurrentSeatDeactivationCannotFollowSuccessfulBooking() throws Exception {
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "12:00", "NONE", true, true);
        String body = """
            {"seatCode":"%s","roomCode":"%s","active":false,"outletType":"NONE"}
            """.formatted(fixture.seatCode(), fixture.roomCode());
        assertBookingSerializesWithDeactivation(fixture, date,
            "(query LIKE '%m1_seat%' AND query LIKE '%FOR UPDATE%') OR query LIKE '%UPDATE m1_seat SET%'"
                + " OR (query LIKE '%m1_room%' AND query LIKE '%FOR UPDATE%')",
            "/api/v1/m1/admin/seats/" + fixture.seatCode(), body, "m1_seat");
    }

    @Test
    void roleManagerCanAssignOnlyFixedPermissionsAndUserSpecificRoomScopes() throws Exception {
        authenticateAsTestAdmin();
        String token = csrfToken("admin-session");
        String roomCode = "SCOPE-" + java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String targetUsername = "target-" + java.util.UUID.randomUUID().toString().substring(0, 8).toLowerCase();
        String roleCode = "R_" + java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        db.update("INSERT INTO m1_room(room_code, name) VALUES (?, '授权范围房间')", roomCode);

        HttpResponse<String> createdRole = requestWithBody("POST", "/api/v1/m1/admin/roles", "admin-session", token,
            "http://127.0.0.1:5173", """
                {"code":"%s","name":"房间管理员","permissions":["m1:rooms:manage","m1:roles:manage"]}
                """.formatted(roleCode));
        assertEquals(201, createdRole.statusCode(), createdRole.body());
        error(requestWithBody("POST", "/api/v1/m1/admin/roles", "admin-session", csrfToken("admin-session"),
            "http://127.0.0.1:5173", """
                {"code":"UNSAFE_ROLE","name":"非法权限角色","permissions":["m1:identity:admin"]}
                """), 400, "INVALID_INPUT");
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_role WHERE role_code = 'UNSAFE_ROLE'", Integer.class));

        HttpResponse<String> assigned = requestWithBody("PUT", "/api/v1/m1/admin/role-assignments", "admin-session", csrfToken("admin-session"),
            "http://127.0.0.1:5173", """
                {"username":"%s","roleCodes":["%s"],"roomScopes":["%s"],"userId":999}
                """.formatted(targetUsername, roleCode, roomCode));
        assertEquals(200, assigned.statusCode(), assigned.body());
        assertNull(db.queryForObject("SELECT user_id FROM m1_user_role WHERE username_normalized = ?", Long.class, targetUsername));
        assertNull(db.queryForObject(
            "SELECT display_name FROM m1_user_role WHERE username_normalized = ?", String.class, targetUsername));
        assertEquals(roomCode, db.queryForObject(
            "SELECT room_code FROM m1_user_room_scope WHERE username_normalized = ?", String.class, targetUsername));

        String otherRoom = "SCOPE-" + java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        db.update("INSERT INTO m1_room(room_code, name) VALUES (?, '越权范围房间')", otherRoom);
        identityBody.set(("{\"id\":99,\"username\":\"%s\",\"displayName\":\"目标用户\",\"departmentCode\":\"CS\"}").formatted(targetUsername));
        error(requestWithBody("PUT", "/api/v1/m1/admin/role-assignments", "target-session",
            csrfToken("target-session"), "http://127.0.0.1:5173", """
                {"username":"%s","roleCodes":["%s"],"roomScopes":["%s","%s"]}
                """.formatted(targetUsername, roleCode, roomCode, otherRoom)), 403, "FORBIDDEN");
        assertEquals(1, db.queryForObject(
            "SELECT count(*) FROM m1_user_room_scope WHERE username_normalized = ?", Integer.class, targetUsername));

        JsonNode me = json.readTree(request("GET", "/api/v1/m1/me", "target-session", null, null).body());
        assertTrue(me.path("permissions").toString().contains("m1:rooms:manage"));
        assertEquals(roomCode, me.path("roomScopes").get(0).asText());
        assertEquals(99L, db.queryForObject("SELECT user_id FROM m1_user_role WHERE username_normalized = ?", Long.class, targetUsername));
        assertEquals("目标用户", db.queryForObject(
            "SELECT display_name FROM m1_user_role WHERE username_normalized = ?", String.class, targetUsername));

        JsonNode scopedRooms = json.readTree(request("GET", "/api/v1/m1/admin/rooms", "target-session", null, null).body());
        assertEquals(1, scopedRooms.size());
        assertEquals(roomCode, scopedRooms.get(0).path("roomCode").asText());
        error(request("GET", "/api/v1/m1/admin/seats?roomCode=" + roomCode + "-OTHER", "target-session", null, null),
            403, "FORBIDDEN");
    }

    @Test
    void scopedRoleManagerCannotViewOrChangeAssignmentsOutsideTheirRooms() throws Exception {
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 8).toLowerCase();
        String scopedManager = "scope-manager-" + suffix;
        String inScopeTarget = "in-scope-" + suffix;
        String outOfScopeTarget = "out-of-scope-" + suffix;
        String unscopedTarget = "unscoped-" + suffix;
        String globalTarget = "global-" + suffix;
        String ownRoom = "SCOPE-A-" + suffix.toUpperCase();
        String otherRoom = "SCOPE-B-" + suffix.toUpperCase();
        db.update("INSERT INTO m1_room(room_code, name) VALUES (?, '授权房间 A'), (?, '授权房间 B')", ownRoom, otherRoom);
        Long managerRoleId = db.queryForObject("INSERT INTO m1_role(role_code, name) VALUES (?, '范围角色管理员') RETURNING role_id",
            Long.class, "SCOPE_MANAGER_" + suffix.toUpperCase());
        db.update("INSERT INTO m1_role_permission(role_id, permission_code) VALUES (?, 'm1:roles:manage')", managerRoleId);
        Long targetRoleId = db.queryForObject("INSERT INTO m1_role(role_code, name) VALUES (?, '普通房间角色') RETURNING role_id",
            Long.class, "SCOPE_TARGET_" + suffix.toUpperCase());
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) VALUES (?, 100, '范围管理员', ?)",
            scopedManager, managerRoleId);
        db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)", scopedManager, ownRoom);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) VALUES (?, 101, '范围内目标', ?)",
            inScopeTarget, targetRoleId);
        db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)", inScopeTarget, ownRoom);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) VALUES (?, 102, '范围外目标', ?)",
            outOfScopeTarget, targetRoleId);
        db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)", outOfScopeTarget, otherRoom);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) VALUES (?, 103, '无范围目标', ?)",
            unscopedTarget, targetRoleId);
        Long globalRoleId = db.queryForObject("SELECT role_id FROM m1_role WHERE role_code = 'M1_ADMIN'", Long.class);
        db.update("INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id) VALUES (?, 104, '全局管理员', ?)",
            globalTarget, globalRoleId);
        identityBody.set(("{\"id\":100,\"username\":\"%s\",\"displayName\":\"范围管理员\",\"departmentCode\":\"CS\"}")
            .formatted(scopedManager));

        JsonNode visibleAssignments = jsonSuccess(request("GET", "/api/v1/m1/admin/role-assignments", "scope-session", null, null), 200);
        assertTrue(java.util.stream.StreamSupport.stream(visibleAssignments.spliterator(), false)
            .anyMatch(row -> inScopeTarget.equals(row.path("username").asText())));
        assertFalse(visibleAssignments.toString().contains(outOfScopeTarget));
        assertFalse(visibleAssignments.toString().contains(unscopedTarget));
        assertFalse(visibleAssignments.toString().contains(globalTarget));

        error(requestWithBody("PUT", "/api/v1/m1/admin/role-assignments", "scope-session", csrfToken("scope-session"),
            "http://127.0.0.1:5173", """
                {"username":"%s","roleCodes":["M1_ROOM_CREATOR"],"roomScopes":["%s"]}
                """.formatted(inScopeTarget, ownRoom)), 403, "FORBIDDEN");
        String token = csrfToken("scope-session");
        error(request("GET", "/api/v1/m1/admin/roles", "scope-session", null, null), 403, "FORBIDDEN");
        error(requestWithBody("POST", "/api/v1/m1/admin/roles", "scope-session", token,
            "http://127.0.0.1:5173", """
                {"code":"%s","name":"范围越权角色","permissions":["m1:statistics:read"]}
                """.formatted("SCOPE_ROLE_" + suffix.toUpperCase())), 403, "FORBIDDEN");
        error(requestWithBody("PUT", "/api/v1/m1/admin/role-assignments", "scope-session", token,
            "http://127.0.0.1:5173", """
                {"username":"%s","roleCodes":[],"roomScopes":[]}
                """.formatted(outOfScopeTarget)), 403, "FORBIDDEN");
        error(requestWithBody("PUT", "/api/v1/m1/admin/role-assignments", "scope-session", csrfToken("scope-session"),
            "http://127.0.0.1:5173", """
                {"username":"%s","roleCodes":[],"roomScopes":[]}
                """.formatted(unscopedTarget)), 403, "FORBIDDEN");
        error(requestWithBody("PUT", "/api/v1/m1/admin/role-assignments", "scope-session", csrfToken("scope-session"),
            "http://127.0.0.1:5173", """
                {"username":"%s","roleCodes":[],"roomScopes":[]}
                """.formatted(globalTarget)), 403, "FORBIDDEN");
        error(requestWithBody("PUT", "/api/v1/m1/admin/role-assignments", "scope-session", csrfToken("scope-session"),
            "http://127.0.0.1:5173", """
                {"username":"%s","roleCodes":[],"roomScopes":["%s"]}
                """.formatted(inScopeTarget, otherRoom)), 403, "FORBIDDEN");

        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_user_role WHERE username_normalized = ?", Integer.class,
            outOfScopeTarget));
        assertEquals("M1_ADMIN", db.queryForObject("""
            SELECT r.role_code FROM m1_user_role ur JOIN m1_role r USING (role_id)
            WHERE ur.username_normalized = ?
            """, String.class, globalTarget));
        assertEquals(ownRoom, db.queryForObject(
            "SELECT room_code FROM m1_user_room_scope WHERE username_normalized = ?", String.class, inScopeTarget));
    }

    @Test
    void onlyGlobalRoomManagerCanUpdateReservationSettings() throws Exception {
        error(request("GET", "/api/v1/m1/admin/settings", "member-session", null, null), 403, "FORBIDDEN");
        authenticateAsTestAdmin();
        Integer originalMaxHours = db.queryForObject(
            "SELECT max_continuous_hours FROM m1_settings WHERE singleton_id = 1", Integer.class);
        try {
            JsonNode current = json.readTree(request("GET", "/api/v1/m1/admin/settings", "admin-session", null, null).body());
            assertEquals(originalMaxHours, current.path("maxContinuousHours").asInt());

            error(requestWithBody("PATCH", "/api/v1/m1/admin/settings", "admin-session", csrfToken("admin-session"),
                "http://127.0.0.1:5173", "{\"maxContinuousHours\":25}"), 400, "INVALID_INPUT");
            HttpResponse<String> updated = requestWithBody("PATCH", "/api/v1/m1/admin/settings", "admin-session",
                csrfToken("admin-session"), "http://127.0.0.1:5173", "{\"maxContinuousHours\":6}");
            assertEquals(6, json.readTree(updated.body()).path("maxContinuousHours").asInt());
        } finally {
            db.update("UPDATE m1_settings SET max_continuous_hours = ? WHERE singleton_id = 1", originalMaxHours);
        }
    }

    @Test
    void identityForbiddenFailsClosedWithJson() throws Exception {
        identityStatus.set(403);
        error(request("GET", "/api/v1/m1/me", "opaque-session-value", null, null), 403, "IDENTITY_FORBIDDEN");
    }

    @Test
    void identityUnauthorizedFailsClosedWithJson() throws Exception {
        identityStatus.set(401);
        error(request("GET", "/api/v1/m1/me", "opaque-session-value", null, null), 401, "UNAUTHENTICATED");
    }

    @Test
    void identityUnavailableOrMalformedFailsClosed() throws Exception {
        identityStatus.set(503);
        error(request("GET", "/api/v1/m1/me", "opaque-session-value", null, null), 503, "IDENTITY_UNAVAILABLE");
        identityStatus.set(200);
        identityBody.set("{\"username\":\"member\"}");
        error(request("GET", "/api/v1/m1/me", "opaque-session-value", null, null), 503, "IDENTITY_UNAVAILABLE");
        identityBody.set("   ");
        error(request("GET", "/api/v1/m1/me", "opaque-session-value", null, null), 503, "IDENTITY_UNAVAILABLE");
        identityBody.set("");
        error(request("GET", "/api/v1/m1/me", "opaque-session-value", null, null), 503, "IDENTITY_UNAVAILABLE");
    }

    @Test
    void identityTimeoutFailsClosed() throws Exception {
        delayMillis.set(700);
        error(request("GET", "/api/v1/m1/me", "opaque-session-value", null, null), 503, "IDENTITY_UNAVAILABLE");
    }

    @Test
    void unsafeRequestsRequireSessionBoundCsrfAndSameOrigin() throws Exception {
        HttpResponse<String> tokenResponse = request("GET", "/api/v1/m1/csrf", "session-a", null, null);
        assertTrue(tokenResponse.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        JsonNode csrfResponse = json.readTree(tokenResponse.body());
        String token = csrfResponse.path("token").asText();
        assertFalse(token.isBlank());
        assertEquals("X-M1-CSRF", csrfResponse.path("headerName").asText());

        error(request("POST", "/api/v1/m1/not-supported", "session-a", null, "http://127.0.0.1:5173"), 403, "CSRF_INVALID");
        error(request("POST", "/api/v1/m1/not-supported", "session-b", token, "http://127.0.0.1:5173"), 403, "CSRF_INVALID");
        error(request("POST", "/api/v1/m1/not-supported", "session-a", token, "https://evil.example"), 403, "CSRF_ORIGIN_REJECTED");
        error(request("POST", "/api/v1/m1/not-supported", "session-a", token, "http://127.0.0.1:5173"), 403, "FORBIDDEN");
    }

    @Test
    void expiredCsrfTokenIsRejected() throws Exception {
        JsonNode csrfResponse = json.readTree(request("GET", "/api/v1/m1/csrf", "session-a", null, null).body());
        testClock.setInstant(testClock.instant().plusMillis(400));
        error(request("POST", "/api/v1/m1/not-supported", "session-a", csrfResponse.path("token").asText(),
            "http://127.0.0.1:5173"), 403, "CSRF_INVALID");
    }

    @Test
    void unknownAuthenticatedApiIsDeniedByDefault() throws Exception {
        error(request("GET", "/api/v1/m1/not-supported", "session-a", null, null), 403, "FORBIDDEN");
    }

    @Test
    void m1DoesNotCreateLocalPasswordAccounts() {
        assertTrue(applicationContext.getBeansOfType(UserDetailsService.class).isEmpty());
    }

    @Test
    void internalEndpointRejectsMissingServiceCredential() throws Exception {
        HttpResponse<String> response = request("PUT", "/api/v1/m1/internal/occupancy-blocks/M2/req-1", null, null, null);
        error(response, 401, "UNAUTHENTICATED");
    }

    @Test
    void internalCredentialsCannotBeReusedAcrossSources() throws Exception {
        String m2Token = "m2-test-token-0123456789abcdef0123456789abcdef";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/api/v1/m1/internal/occupancy-blocks/M3/req-1"))
            .header("Authorization", "Bearer " + m2Token)
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString("{}"))
            .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        error(response, 401, "UNAUTHENTICATED");
        assertFalse(response.body().contains(m2Token));
    }

    @Test
    void internalCredentialsMustBeLongAndDistinct() {
        assertThrows(IllegalStateException.class, () -> new InternalCredentialVerifier("short-m2", ""));
        String repeated = "test-token-0123456789abcdef0123456789abcdef";
        assertThrows(IllegalStateException.class, () -> new InternalCredentialVerifier(repeated, repeated));
        assertFalse(new InternalCredentialVerifier("", "").isValid("M2", "Bearer unconfigured-token"));
    }

    @Test
    void availabilityAndBookingRequireTheirM1Permissions() throws Exception {
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        error(request("GET", searchPath("rooms", date, startsAt, 1, null, null), "member-session", null, null),
            403, "FORBIDDEN");
        error(requestWithBody("POST", "/api/v1/m1/bookings", "member-session", csrfToken("member-session"),
            "http://127.0.0.1:5173", bookingJson("UNKNOWN-SEAT", startsAt, startsAt.plusHours(1))), 403, "FORBIDDEN");
    }

    @Test
    void availabilityFiltersDepartmentInactiveRoomsSeatsOutletsAndExternalBlocks() throws Exception {
        authenticateAsTestAdminForDepartment("CS");
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        BookingFixture allowed = bookingFixture(date, "CS", "09:00", "18:00", "FIXED", true, true);
        BookingFixture publicRoom = bookingFixture(date, null, "09:00", "18:00", "NONE", true, true);
        BookingFixture otherDepartment = bookingFixture(date, "EE", "09:00", "18:00", "FIXED", true, true);
        BookingFixture inactiveRoom = bookingFixture(date, "CS", "09:00", "18:00", "FIXED", false, true);
        BookingFixture inactiveSeat = bookingFixture(date, "CS", "09:00", "18:00", "FIXED", true, false);
        BookingFixture blocked = bookingFixture(date, null, "09:00", "18:00", "FIXED", true, true);
        db.update("""
            INSERT INTO m1_occupancy_block(source, source_id, source_version, room_code, state,
                starts_at, ends_at, reason)
            VALUES ('M2', ?, 1, ?, 'ACTIVE', ?, ?, '测试占用')
            """, "test-" + java.util.UUID.randomUUID(), blocked.roomCode(), startsAt.plusMinutes(30), startsAt.plusHours(2));

        JsonNode rooms = jsonSuccess(request("GET", searchPath("rooms", date, startsAt, 2, null, null),
            "admin-session", null, null), 200);
        assertTrue(rooms.toString().contains(allowed.roomCode()));
        assertTrue(rooms.toString().contains(publicRoom.roomCode()));
        assertFalse(rooms.toString().contains(otherDepartment.roomCode()));
        assertFalse(rooms.toString().contains(inactiveRoom.roomCode()));
        JsonNode noActiveSeatRoom = findRoomAvailability(rooms, inactiveSeat.roomCode());
        JsonNode occupiedRoom = findRoomAvailability(rooms, blocked.roomCode());
        assertNotNull(noActiveSeatRoom);
        assertNotNull(occupiedRoom);
        assertEquals(0, noActiveSeatRoom.path("availableSeatCount").asInt());
        assertEquals(0, occupiedRoom.path("availableSeatCount").asInt());

        JsonNode fixedSeats = jsonSuccess(request("GET",
            searchPath("seats", date, startsAt, 2, allowed.roomCode(), "FIXED"), "admin-session", null, null), 200);
        assertEquals(1, fixedSeats.size());
        assertEquals(allowed.seatCode(), fixedSeats.get(0).path("seatCode").asText());
        JsonNode wrongOutlet = jsonSuccess(request("GET",
            searchPath("seats", date, startsAt, 2, allowed.roomCode(), "NONE"), "admin-session", null, null), 200);
        assertEquals(0, wrongOutlet.size());
        error(createBooking("admin-session", otherDepartment.seatCode(), startsAt, 1), 403, "FORBIDDEN");
        error(createBooking("admin-session", inactiveRoom.seatCode(), startsAt, 1), 409, "CONFLICT");
        error(createBooking("admin-session", inactiveSeat.seatCode(), startsAt, 1), 409, "CONFLICT");
    }

    @Test
    void identityWithoutDepartmentCanOnlySearchPublicRooms() throws Exception {
        authenticateAsTestAdminForDepartment(null);
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        BookingFixture publicRoom = bookingFixture(date, null, "09:00", "18:00", "NONE", true, true);
        BookingFixture departmentRoom = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);

        JsonNode rooms = jsonSuccess(request("GET", searchPath("rooms", date, startsAt, 1, null, null),
            "admin-session", null, null), 200);
        assertNotNull(findRoomAvailability(rooms, publicRoom.roomCode()));
        assertNull(findRoomAvailability(rooms, departmentRoom.roomCode()));
    }

    @Test
    void availabilityUsesShanghaiOpeningDayAndAllowsEndingAtClosingBoundary() throws Exception {
        authenticateAsTestAdmin();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "11:00", "NONE", true, true);

        JsonNode exactWindow = jsonSuccess(request("GET", searchPath("seats", date, startsAt, 2,
            fixture.roomCode(), null), "admin-session", null, null), 200);
        assertEquals(1, exactWindow.size());
        JsonNode beyondClosing = jsonSuccess(request("GET", searchPath("seats", date, startsAt, 3,
            fixture.roomCode(), null), "admin-session", null, null), 200);
        assertEquals(0, beyondClosing.size());
        error(request("GET", searchPath("rooms", date.plusDays(1), startsAt, 1, null, null),
            "admin-session", null, null), 400, "INVALID_INPUT");
    }

    @Test
    void bookingEnforcesFutureWholeHourMaximumAndUsesOnlyVerifiedIdentity() throws Exception {
        authenticateAsTestAdmin();
        Integer originalMaxHours = db.queryForObject(
            "SELECT max_continuous_hours FROM m1_settings WHERE singleton_id = 1", Integer.class);
        try {
            db.update("UPDATE m1_settings SET max_continuous_hours = 4 WHERE singleton_id = 1");
            java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
            java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
            BookingFixture fixture = bookingFixture(date, "CS", "00:00", "23:00", "NONE", true, true);
            HttpResponse<String> overDefault = requestWithBody("POST", "/api/v1/m1/bookings", "admin-session",
                csrfToken("admin-session"), "http://127.0.0.1:5173",
                bookingJson(fixture.seatCode(), startsAt, startsAt.plusHours(5)));
            error(overDefault, 400, "INVALID_INPUT");

            HttpResponse<String> withUntrustedIdentity = requestWithBody("POST", "/api/v1/m1/bookings", "admin-session",
                csrfToken("admin-session"), "http://127.0.0.1:5173",
                "{\"seatCode\":\"%s\",\"startsAt\":\"%s\",\"endsAt\":\"%s\",\"userId\":999,\"username\":\"attacker\",\"departmentCode\":\"EE\"}"
                    .formatted(fixture.seatCode(), startsAt, startsAt.plusHours(1)));
            assertEquals(201, withUntrustedIdentity.statusCode(), withUntrustedIdentity.body());
            assertEquals(77L, db.queryForObject("SELECT user_id FROM m1_booking WHERE seat_code = ?", Long.class, fixture.seatCode()));
            assertEquals(testAdminUsername, db.queryForObject("SELECT username FROM m1_booking WHERE seat_code = ?", String.class, fixture.seatCode()));
            assertEquals("首位管理员", db.queryForObject("SELECT display_name FROM m1_booking WHERE seat_code = ?", String.class, fixture.seatCode()));
            String publicId = json.readTree(withUntrustedIdentity.body()).path("id").asText();
            assertEquals(publicId, java.util.UUID.fromString(publicId).toString());

            BookingFixture partialHour = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
            error(requestWithBody("POST", "/api/v1/m1/bookings", "admin-session", csrfToken("admin-session"),
                "http://127.0.0.1:5173", bookingJson(partialHour.seatCode(), shanghaiTime(date, 9, 30),
                    shanghaiTime(date, 10, 30))), 400, "INVALID_INPUT");
            // Tomorrow minus two days is always past, including runs before 08:00 Shanghai time.
            error(createBooking("admin-session", partialHour.seatCode(), shanghaiTime(date, 8, 0).minusDays(2), 1),
                400, "INVALID_INPUT");
        } finally {
            db.update("UPDATE m1_settings SET max_continuous_hours = ? WHERE singleton_id = 1", originalMaxHours);
        }
    }

    @Test
    void configuredDurationSupportsOneToTwentyFourHourLimit() throws Exception {
        authenticateAsTestAdmin();
        Integer originalMaxHours = db.queryForObject(
            "SELECT max_continuous_hours FROM m1_settings WHERE singleton_id = 1", Integer.class);
        try {
            java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
            BookingFixture oneHour = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
            db.update("UPDATE m1_settings SET max_continuous_hours = 1 WHERE singleton_id = 1");
            assertEquals(201, createBooking("admin-session", oneHour.seatCode(), shanghaiTime(date, 9, 0), 1).statusCode());
            error(createBooking("admin-session", oneHour.seatCode(), shanghaiTime(date, 10, 0), 2), 400, "INVALID_INPUT");

            BookingFixture twentyFourHourMaximum = bookingFixture(date, "CS", "00:00", "23:00", "NONE", true, true);
            db.update("UPDATE m1_settings SET max_continuous_hours = 24 WHERE singleton_id = 1");
            assertEquals(201, createBooking("admin-session", twentyFourHourMaximum.seatCode(), shanghaiTime(date, 0, 0), 23).statusCode());
        } finally {
            db.update("UPDATE m1_settings SET max_continuous_hours = ? WHERE singleton_id = 1", originalMaxHours);
        }
    }

    @Test
    void rightOpenIntervalsAllowAdjacentBookings() throws Exception {
        authenticateAsTestAdmin();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "12:00", "NONE", true, true);

        assertEquals(201, createBooking("first-session", fixture.seatCode(), shanghaiTime(date, 9, 0), 1).statusCode());
        assertEquals(201, createBooking("second-session", fixture.seatCode(), shanghaiTime(date, 10, 0), 1).statusCode());
        assertEquals(2, db.queryForObject("SELECT count(*) FROM m1_booking WHERE seat_code = ?", Integer.class, fixture.seatCode()));
    }

    @Test
    void activeExternalRoomBlockExcludesSearchAndBooking() throws Exception {
        authenticateAsTestAdmin();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 10, 0);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
        db.update("""
            INSERT INTO m1_occupancy_block(source, source_id, source_version, room_code, state,
                starts_at, ends_at, reason)
            VALUES ('M3', ?, 1, ?, 'ACTIVE', ?, ?, '测试维修占用')
            """, "maintenance-" + java.util.UUID.randomUUID(), fixture.roomCode(), startsAt.minusMinutes(30), startsAt.plusMinutes(30));

        JsonNode seats = jsonSuccess(request("GET", searchPath("seats", date, startsAt, 1,
            fixture.roomCode(), null), "admin-session", null, null), 200);
        assertEquals(0, seats.size());
        error(createBooking("admin-session", fixture.seatCode(), startsAt, 1), 409, "CONFLICT");
    }

    @Test
    void simultaneousBookingsForOneSeatHaveExactlyOneWinner() throws Exception {
        authenticateAsTestAdmin();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "12:00", "NONE", true, true);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = workers.submit(() -> {
                start.await();
                return createBooking("race-a", fixture.seatCode(), startsAt, 1).statusCode();
            });
            Future<Integer> second = workers.submit(() -> {
                start.await();
                return createBooking("race-b", fixture.seatCode(), startsAt, 1).statusCode();
            });
            start.countDown();
            int firstStatus = first.get(10, TimeUnit.SECONDS);
            int secondStatus = second.get(10, TimeUnit.SECONDS);
            assertEquals(1, java.util.List.of(firstStatus, secondStatus).stream().filter(status -> status == 201).count());
            assertEquals(1, java.util.List.of(firstStatus, secondStatus).stream().filter(status -> status == 409).count());
            assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking WHERE seat_code = ? AND status IN ('RESERVED','CHECKED_IN')",
                Integer.class, fixture.seatCode()));
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void csrfLifetimeCannotBeLessThanOneMillisecond() {
        assertThrows(IllegalStateException.class, () -> new edu.campus.reservation.security.M1CsrfService(
            "test-only-secret-with-more-than-thirty-two-bytes", Duration.ofNanos(1), Clock.systemUTC()));
    }

    @Test
    void personalBookingsArePartitionedByOwnerAndHistory() throws Exception {
        TestUser member = grantUserPermissions("m1:booking:self:read");
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        BookingFixture memberFixture = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
        BookingFixture otherFixture = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
        java.util.UUID memberActive = seedBooking(member.id(), member.username(), member.displayName(), memberFixture,
            startsAt, startsAt.plusHours(1), "RESERVED");
        seedBooking(member.id(), member.username(), member.displayName(), memberFixture,
            startsAt.plusHours(1), startsAt.plusHours(2), "CANCELLED");
        java.util.UUID anotherUsersBooking = seedBooking(900, "private-user", "不应泄漏的姓名", otherFixture,
            startsAt, startsAt.plusHours(1), "RESERVED");
        JsonNode current = jsonSuccess(request("GET", "/api/v1/m1/bookings/mine?history=false", "t6-session", null, null), 200);
        assertEquals(1, current.size());
        assertEquals(memberActive.toString(), current.get(0).path("id").asText());
        assertFalse(current.toString().contains(anotherUsersBooking.toString()));
        assertFalse(current.toString().contains("private-user"));
        assertFalse(current.toString().contains("不应泄漏的姓名"));

        JsonNode history = jsonSuccess(request("GET", "/api/v1/m1/bookings/mine?history=true", "t6-session", null, null), 200);
        assertEquals(1, history.size());
        assertEquals("CANCELLED", history.get(0).path("status").asText());
    }

    @Test
    void bookingRechecksRiskAndOnlyItsOwnerCanOpenTheDetail() throws Exception {
        TestUser member = grantUserPermissions("m1:availability:read", "m1:booking:create", "m1:booking:self:read");
        var date = java.time.LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(2);
        var start = shanghaiTime(date, 9, 0);
        var fixture = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
        String application = java.util.UUID.randomUUID().toString();
        String pending = """
            {"items":[{"applicationId":"%s","roomCode":"%s","startsAt":"%s","endsAt":"%s","status":"%s"}]}
            """;
        riskBody.set(pending.formatted(application, fixture.roomCode(), start, start.plusHours(1), "PENDING_REVIEW"));
        String path = searchPath("availability/risk-window", date, start, 1, fixture.roomCode(), null);
        String token = jsonSuccess(request("GET", path, "t6-session", null, null), 200).path("confirmationToken").asText();
        String csrf = csrfToken("t6-session");
        String origin = "http://127.0.0.1:5173";
        String body = bookingJson(fixture.seatCode(), start, start.plusHours(1));
        error(requestWithBody("POST", "/api/v1/m1/bookings", "t6-session", csrf, origin, body), 409, "M2_RISK_CONFIRMATION_REQUIRED");
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_booking WHERE seat_code=?", Integer.class, fixture.seatCode()));
        String confirmed = body.trim().replace("}", ",\"riskConfirmationToken\":\"" + token + "\"}");
        riskBody.set(pending.formatted(application, fixture.roomCode(), start, start.plusHours(1), "APPROVED_AWAITING_RESOURCE_CONFIRMATION"));
        error(requestWithBody("POST", "/api/v1/m1/bookings", "t6-session", csrf, origin, confirmed), 409, "M2_RISK_CONFIRMATION_REQUIRED");
        riskStatus.set(503);
        error(requestWithBody("POST", "/api/v1/m1/bookings", "t6-session", csrf, origin, confirmed), 503, "M2_RISK_UNAVAILABLE");
        riskStatus.set(200);
        String fresh = jsonSuccess(request("GET", path, "t6-session", null, null), 200).path("confirmationToken").asText();
        confirmed = body.trim().replace("}", ",\"riskConfirmationToken\":\"" + fresh + "\"}");
        String id = jsonSuccess(requestWithBody("POST", "/api/v1/m1/bookings", "t6-session", csrf, origin, confirmed), 201).path("id").asText();
        assertEquals(member.id(), db.queryForObject("SELECT user_id FROM m1_booking WHERE public_id=?::uuid", Long.class, id));
        assertEquals(id, jsonSuccess(request("GET", "/api/v1/m1/bookings/" + id, "t6-session", null, null), 200).path("id").asText());
        grantUserPermissions("m1:booking:self:read");
        error(request("GET", "/api/v1/m1/bookings/" + id, "other-session", null, null), 404, "NOT_FOUND");
    }

    @Test
    void cancellationHidesOtherUsersBookingsAndRecordsOwnCancellation() throws Exception {
        TestUser member = grantUserPermissions("m1:booking:self:cancel");
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
        java.util.UUID own = seedBooking(member.id(), member.username(), member.displayName(), fixture, startsAt, startsAt.plusHours(2), "RESERVED");
        java.util.UUID other = seedBooking(900, "private-user", "不应泄漏的姓名", fixture,
            startsAt.plusHours(2), startsAt.plusHours(4), "RESERVED");
        error(request("POST", "/api/v1/m1/bookings/" + other + "/cancel", "t6-session",
            csrfToken("t6-session"), "http://127.0.0.1:5173"), 404, "NOT_FOUND");
        JsonNode cancelled = jsonSuccess(request("POST", "/api/v1/m1/bookings/" + own + "/cancel", "t6-session",
            csrfToken("t6-session"), "http://127.0.0.1:5173"), 200);
        assertEquals("CANCELLED", cancelled.path("status").asText());
        assertEquals("USER", cancelled.path("cancellationSource").asText());
        assertEquals(startsAt.toInstant(), java.time.OffsetDateTime.parse(cancelled.path("startsAt").asText()).toInstant());
        assertEquals(startsAt.plusHours(2).toInstant(), java.time.OffsetDateTime.parse(cancelled.path("endsAt").asText()).toInstant());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking_event e JOIN m1_booking b USING (booking_id) WHERE b.public_id = ? AND e.to_status = 'CANCELLED'", Integer.class, own));
        assertEquals("CANCELLED", db.queryForObject("SELECT status FROM m1_booking WHERE public_id = ?", String.class, own));
    }

    @Test
    void inUseCancellationReleasesFromTheNextShanghaiHourAndEndedBookingsCannotBeCancelled() throws Exception {
        TestUser member = grantUserPermissions("m1:booking:self:cancel");
        java.time.ZoneId shanghai = java.time.ZoneId.of("Asia/Shanghai");
        java.time.LocalDateTime currentHour = java.time.LocalDateTime.now(shanghai).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        java.time.OffsetDateTime startsAt = currentHour.atZone(shanghai).toOffsetDateTime();
        java.time.LocalDate date = startsAt.toLocalDate();
        BookingFixture fixture = bookingFixture(date, "CS", "00:00", "23:00", "NONE", true, true);
        java.util.UUID inUse = seedBooking(member.id(), member.username(), member.displayName(), fixture,
            startsAt, startsAt.plusHours(4), "RESERVED");
        java.util.UUID ended = seedBooking(member.id(), member.username(), member.displayName(), fixture,
            startsAt.minusHours(3), startsAt.minusHours(1), "RESERVED");

        JsonNode cancelled = jsonSuccess(request("POST", "/api/v1/m1/bookings/" + inUse + "/cancel", "t6-session",
            csrfToken("t6-session"), "http://127.0.0.1:5173"), 200);
        java.time.OffsetDateTime releasedAt = java.time.OffsetDateTime.parse(cancelled.path("endsAt").asText());
        assertEquals(startsAt.plusHours(1).toInstant(), releasedAt.toInstant());
        assertEquals("CANCELLED", cancelled.path("status").asText());
        error(request("POST", "/api/v1/m1/bookings/" + ended + "/cancel", "t6-session",
            csrfToken("t6-session"), "http://127.0.0.1:5173"), 409, "CONFLICT");
    }

    @Test
    void dailyCheckInCodeRequiresRoomPermissionAndScope() throws Exception {
        TestUser member = grantUserPermissions("m1:checkin-code:read");
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        BookingFixture fixture = bookingFixture(date, "CS", "00:00", "23:00", "NONE", true, true);
        error(request("GET", "/api/v1/m1/rooms/" + fixture.roomCode() + "/daily-code", "t6-session", null, null),
            403, "FORBIDDEN");
        db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)", member.username(), fixture.roomCode());
        JsonNode result = jsonSuccess(request("GET", "/api/v1/m1/rooms/" + fixture.roomCode() + "/daily-code",
            "t6-session", null, null), 200);
        assertEquals(fixture.roomCode(), result.path("roomCode").asText());
        assertTrue(result.path("code").asText().matches("\\d{6}"));
        assertEquals(date.toString(), result.path("localDate").asText());
    }

    @Test
    void checkInDoesNotRevealAnotherUsersBooking() throws Exception {
        grantUserPermissions("m1:booking:self:check-in");
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        java.util.UUID anotherUsersBooking = seedBooking(900, "private-user", "不应泄漏的姓名", fixture,
            startsAt, startsAt.plusHours(1), "RESERVED");

        error(requestWithBody("POST", "/api/v1/m1/bookings/" + anotherUsersBooking + "/check-in", "t6-session",
            csrfToken("t6-session"), "http://127.0.0.1:5173", "{\"dailyCode\":\"123456\"}"), 404, "NOT_FOUND");
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_security_attempt WHERE user_id = ?", Integer.class,
            db.queryForObject("SELECT user_id FROM m1_booking WHERE public_id = ?", Long.class, anotherUsersBooking)));
    }

    @Test
    void correctCheckInAndInvalidAttemptArePersistedThroughTheHttpAndPostgresPath() throws Exception {
        CheckInFixture fixture = checkInFixture();
        String token = csrfToken("checkin-session");

        JsonNode checkedIn = jsonSuccess(requestWithBody("POST", "/api/v1/m1/bookings/" + fixture.bookingId() + "/check-in",
            "checkin-session", token, "http://127.0.0.1:5173", "{\"dailyCode\":\"" + fixture.code() + "\"}"), 200);

        assertEquals("CHECKED_IN", checkedIn.path("status").asText());
        assertEquals("CHECKED_IN", db.queryForObject("SELECT status FROM m1_booking WHERE public_id = ?", String.class,
            fixture.bookingId()));
        assertEquals(1, db.queryForObject("""
            SELECT count(*) FROM m1_security_attempt a JOIN m1_booking b USING (booking_id)
            WHERE b.public_id = ? AND a.result_code = 'CHECKED_IN' AND a.succeeded
            """, Integer.class, fixture.bookingId()));
        assertEquals(1, db.queryForObject("""
            SELECT count(*) FROM m1_booking_event e JOIN m1_booking b USING (booking_id)
            WHERE b.public_id = ? AND e.to_status = 'CHECKED_IN'
            """, Integer.class, fixture.bookingId()));

        CheckInFixture rejected = checkInFixture();
        error(requestWithBody("POST", "/api/v1/m1/bookings/" + rejected.bookingId() + "/check-in",
            "checkin-session", csrfToken("checkin-session"), "http://127.0.0.1:5173", "{\"dailyCode\":\"000000\"}"),
            409, "CHECKIN_CODE_INVALID");
        assertEquals("RESERVED", db.queryForObject("SELECT status FROM m1_booking WHERE public_id = ?", String.class,
            rejected.bookingId()));
        assertEquals(1, db.queryForObject("""
            SELECT count(*) FROM m1_security_attempt a JOIN m1_booking b USING (booking_id)
            WHERE b.public_id = ? AND a.result_code = 'INVALID_CODE' AND NOT a.succeeded
            """, Integer.class, rejected.bookingId()));
    }

    @Test
    void sixthCorrectCheckInAttemptIsRateLimitedAndRecorded() throws Exception {
        CheckInFixture fixture = checkInFixture();
        String token = csrfToken("checkin-session");
        for (int attempt = 0; attempt < 5; attempt++) {
            error(requestWithBody("POST", "/api/v1/m1/bookings/" + fixture.bookingId() + "/check-in",
                "checkin-session", token, "http://127.0.0.1:5173", "{\"dailyCode\":\"incorrect\"}"),
                409, "CHECKIN_CODE_INVALID");
        }

        HttpResponse<String> sixth = requestWithBody("POST", "/api/v1/m1/bookings/" + fixture.bookingId() + "/check-in",
            "checkin-session", token, "http://127.0.0.1:5173", "{\"dailyCode\":\"" + fixture.code() + "\"}");

        error(sixth, 429, "CHECKIN_RATE_LIMITED");
        assertEquals("600", sixth.headers().firstValue("Retry-After").orElse(null));
        assertEquals("RESERVED", db.queryForObject("SELECT status FROM m1_booking WHERE public_id = ?", String.class,
            fixture.bookingId()));
        assertEquals(5, db.queryForObject("""
            SELECT count(*) FROM m1_security_attempt a JOIN m1_booking b USING (booking_id)
            WHERE b.public_id = ? AND a.result_code = 'INVALID_CODE'
            """, Integer.class, fixture.bookingId()));
        assertEquals(1, db.queryForObject("""
            SELECT count(*) FROM m1_security_attempt a JOIN m1_booking b USING (booking_id)
            WHERE b.public_id = ? AND a.result_code = 'RATE_LIMITED'
            """, Integer.class, fixture.bookingId()));
        assertEquals(0, db.queryForObject("""
            SELECT count(*) FROM m1_booking_event e JOIN m1_booking b USING (booking_id)
            WHERE b.public_id = ? AND e.to_status = 'CHECKED_IN'
            """, Integer.class, fixture.bookingId()));
    }

    @Test
    void concurrentCorrectAttemptsAfterFiveFailuresRemainLockedAndPersisted() throws Exception {
        CheckInFixture fixture = checkInFixture();
        String token = csrfToken("checkin-session");
        for (int attempt = 0; attempt < 5; attempt++) {
            error(requestWithBody("POST", "/api/v1/m1/bookings/" + fixture.bookingId() + "/check-in",
                "checkin-session", token, "http://127.0.0.1:5173", "{\"dailyCode\":\"incorrect\"}"),
                409, "CHECKIN_CODE_INVALID");
        }

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest first = checkInRequest(fixture.bookingId(), "checkin-session", token, fixture.code());
        HttpRequest second = checkInRequest(fixture.bookingId(), "checkin-session", token, fixture.code());
        CompletableFuture<HttpResponse<String>> firstResponse = client.sendAsync(first, HttpResponse.BodyHandlers.ofString());
        CompletableFuture<HttpResponse<String>> secondResponse = client.sendAsync(second, HttpResponse.BodyHandlers.ofString());

        assertEquals(429, firstResponse.get(5, TimeUnit.SECONDS).statusCode());
        assertEquals(429, secondResponse.get(5, TimeUnit.SECONDS).statusCode());
        assertEquals(1, db.queryForObject("""
            SELECT count(*) FROM m1_security_attempt a JOIN m1_booking b USING (booking_id)
            WHERE b.public_id = ? AND a.result_code = 'RATE_LIMITED'
            """, Integer.class, fixture.bookingId()));
        assertEquals("RESERVED", db.queryForObject("SELECT status FROM m1_booking WHERE public_id = ?", String.class,
            fixture.bookingId()));
    }

    @Test
    void schedulerEmitsBoundaryRemindersAndMarksNoShowExactlyOnce() {
        Instant starts = Instant.parse("2030-01-02T09:00:00Z");
        SchedulerFixture fixture = schedulerFixture(starts, "RESERVED");
        Long bookingId = db.queryForObject("SELECT booking_id FROM m1_booking WHERE public_id = ?", Long.class,
            fixture.bookingId());

        testClock.setInstant(starts.minusSeconds(15 * 60L));
        reservationScheduler.runOnce();
        reservationScheduler.runOnce();
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking_event WHERE booking_id = ? AND event_key LIKE 'BOOKING_REMINDER_PRE_START:%'",
            Integer.class, bookingId));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_outbox WHERE event_key = ?", Integer.class,
            "BOOKING_REMINDER_PRE_START:" + fixture.bookingId()));

        testClock.setInstant(starts.plusSeconds(10 * 60L));
        reservationScheduler.runOnce();
        reservationScheduler.runOnce();
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking_event WHERE booking_id = ? AND event_key LIKE 'BOOKING_REMINDER_NO_CHECK_IN:%'",
            Integer.class, bookingId));
        assertEquals("RESERVED", db.queryForObject("SELECT status FROM m1_booking WHERE public_id = ?", String.class,
            fixture.bookingId()));

        testClock.setInstant(starts.plusSeconds(15 * 60L));
        reservationScheduler.runOnce();
        reservationScheduler.runOnce();
        assertEquals("NO_SHOW", db.queryForObject("SELECT status FROM m1_booking WHERE public_id = ?", String.class,
            fixture.bookingId()));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_no_show WHERE booking_id = ?", Integer.class, bookingId));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking_event WHERE booking_id = ? AND event_key = ?",
            Integer.class, bookingId, "BOOKING_NO_SHOW:" + fixture.bookingId()));
        assertEquals(3, db.queryForObject("SELECT count(*) FROM m1_outbox WHERE event_key LIKE ?",
            Integer.class, "%" + fixture.bookingId()));
        assertEquals(3, db.queryForObject("SELECT count(*) FROM m1_booking_event WHERE booking_id = ? AND event_key LIKE 'BOOKING_REMINDER_%'",
            Integer.class, bookingId) + db.queryForObject("SELECT count(*) FROM m1_booking_event WHERE booking_id = ? AND event_key = ?",
            Integer.class, bookingId, "BOOKING_NO_SHOW:" + fixture.bookingId()));
    }

    @Test
    void concurrentSchedulerWorkersCreateOnlyOneReminderAndOutboxEntry() throws Exception {
        Instant starts = Instant.parse("2030-01-02T09:00:00Z");
        SchedulerFixture fixture = schedulerFixture(starts, "RESERVED");
        Long bookingId = db.queryForObject("SELECT booking_id FROM m1_booking WHERE public_id = ?", Long.class,
            fixture.bookingId());
        testClock.setInstant(starts.minusSeconds(15 * 60L));

        CompletableFuture<Void> first = CompletableFuture.runAsync(reservationScheduler::runOnce);
        CompletableFuture<Void> second = CompletableFuture.runAsync(reservationScheduler::runOnce);
        first.get(5, TimeUnit.SECONDS);
        second.get(5, TimeUnit.SECONDS);

        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking_event WHERE booking_id = ? AND event_key LIKE 'BOOKING_REMINDER_PRE_START:%'",
            Integer.class, bookingId));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_outbox WHERE event_key = ?", Integer.class,
            "BOOKING_REMINDER_PRE_START:" + fixture.bookingId()));
    }

    @Test
    void checkedInBookingCompletesAtEndAndNoAddressOrSmtpNeverClaimsDelivery() {
        Instant starts = Instant.parse("2030-01-02T09:00:00Z");
        SchedulerFixture checkedIn = schedulerFixture(starts, "CHECKED_IN");
        Long checkedInId = db.queryForObject("SELECT booking_id FROM m1_booking WHERE public_id = ?", Long.class,
            checkedIn.bookingId());
        testClock.setInstant(starts.plus(Duration.ofHours(1)));
        reservationScheduler.runOnce();
        reservationScheduler.runOnce();
        assertEquals("COMPLETED", db.queryForObject("SELECT status FROM m1_booking WHERE public_id = ?", String.class,
            checkedIn.bookingId()));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking_event WHERE booking_id = ? AND to_status = 'COMPLETED'",
            Integer.class, checkedInId));

        SchedulerFixture noAddress = schedulerFixture(starts.plus(Duration.ofDays(1)), "RESERVED");
        testClock.setInstant(starts.plus(Duration.ofDays(1)).minusSeconds(15 * 60L));
        testMailTransport.configure(true);
        reservationScheduler.runOnce();
        assertEquals("PENDING_CONFIGURATION", db.queryForObject(
            "SELECT delivery_state FROM m1_outbox WHERE event_key = ?", String.class,
            "BOOKING_REMINDER_PRE_START:" + noAddress.bookingId()));
        assertEquals(0, testMailTransport.sentCount());

        SchedulerFixture noSmtp = schedulerFixture(starts.plus(Duration.ofDays(2)), "RESERVED");
        verifiedEmailProvider.set(noSmtp.username(), "verified@example.test");
        testMailTransport.configure(false);
        testClock.setInstant(starts.plus(Duration.ofDays(2)).minusSeconds(15 * 60L));
        reservationScheduler.runOnce();
        assertEquals("PENDING_CONFIGURATION", db.queryForObject(
            "SELECT delivery_state FROM m1_outbox WHERE event_key = ?", String.class,
            "BOOKING_REMINDER_PRE_START:" + noSmtp.bookingId()));
        assertEquals(0, testMailTransport.sentCount());
    }

    @Test
    void outboxRetriesFailuresAndMarksAcceptedMailSent() {
        Instant starts = Instant.parse("2030-01-02T09:00:00Z");
        SchedulerFixture fixture = schedulerFixture(starts, "RESERVED");
        verifiedEmailProvider.set(fixture.username(), "verified@example.test");
        testMailTransport.configure(true);
        testMailTransport.fail(true);
        Instant attemptTime = starts.minusSeconds(15 * 60L);
        testClock.setInstant(attemptTime);

        reservationScheduler.runOnce();

        String key = "BOOKING_REMINDER_PRE_START:" + fixture.bookingId();
        // Reused disposable databases may contain earlier synthetic pending-configuration rows.
        // Dispatch all currently eligible batches; do not delete history or enlarge the production batch size.
        long pendingConfiguration = db.queryForObject(
            "SELECT count(*) FROM m1_outbox WHERE delivery_state='PENDING_CONFIGURATION' AND available_at<=?",
            Long.class, java.time.OffsetDateTime.ofInstant(attemptTime, java.time.ZoneOffset.UTC));
        for (long batch = 0; batch <= pendingConfiguration / 50; batch++) outboxDeliveryService.dispatchReady();
        assertTrue(testMailTransport.isConfigured());
        assertEquals(1, testMailTransport.sendAttempts());
        assertEquals("PENDING", db.queryForObject("SELECT delivery_state FROM m1_outbox WHERE event_key = ?", String.class, key));
        assertEquals(1, db.queryForObject("SELECT attempts FROM m1_outbox WHERE event_key = ?", Integer.class, key));
        assertEquals(attemptTime.plusSeconds(5 * 60L), db.queryForObject(
            "SELECT available_at FROM m1_outbox WHERE event_key = ?", java.time.OffsetDateTime.class, key).toInstant());

        testClock.setInstant(attemptTime.plusSeconds(5 * 60L));
        testMailTransport.fail(false);
        outboxDeliveryService.dispatchReady();

        assertEquals("SENT", db.queryForObject("SELECT delivery_state FROM m1_outbox WHERE event_key = ?", String.class, key));
        assertEquals(2, db.queryForObject("SELECT attempts FROM m1_outbox WHERE event_key = ?", Integer.class, key));
        assertEquals(1, testMailTransport.sentCount());
        assertEquals("verified@example.test", testMailTransport.lastSent().recipient());
    }

    @Test
    void bookingCreatedInsideFifteenMinuteWindowQueuesReminderInTheBookingTransaction() throws Exception {
        TestUser member = grantUserPermissions("m1:booking:create");
        Instant starts = Instant.parse("2030-01-02T09:00:00Z");
        testClock.setInstant(starts.minusSeconds(10 * 60L));
        java.time.LocalDate date = starts.atZone(ZoneId.of("Asia/Shanghai")).toLocalDate();
        BookingFixture room = bookingFixture(date, "CS", "00:00", "23:00", "NONE", true, true);
        java.time.OffsetDateTime startsAt = java.time.OffsetDateTime.ofInstant(starts, java.time.ZoneOffset.UTC);
        HttpResponse<String> created = requestWithBody("POST", "/api/v1/m1/bookings", "near-start-session",
            csrfToken("near-start-session"), "http://127.0.0.1:5173",
            bookingJson(room.seatCode(), startsAt, startsAt.plusHours(1)));

        JsonNode booking = jsonSuccess(created, 201);
        String eventKey = "BOOKING_REMINDER_PRE_START:" + booking.path("id").asText();
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking_event WHERE event_key = ?", Integer.class, eventKey));
        assertEquals("PENDING_CONFIGURATION", db.queryForObject(
            "SELECT delivery_state FROM m1_outbox WHERE event_key = ?", String.class, eventKey));
    }

    @Test
    void externalOccupancyEnforcesSourceCredentialsAndVersionedIdempotency() throws Exception {
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        BookingFixture fixture = bookingFixture(date, null, "09:00", "18:00", "NONE", true, true);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 10, 0);
        java.time.OffsetDateTime endsAt = startsAt.plusHours(2);
        String sourceId = "request-" + java.util.UUID.randomUUID();
        String token = "m2-test-token-0123456789abcdef0123456789abcdef";

        error(internalOccupancyRequest("M3", sourceId, token,
            occupancyJson(fixture.roomCode(), "ACTIVE", startsAt, endsAt, "审批占用", 1)),
            401, "UNAUTHENTICATED");

        String active = occupancyJson(fixture.roomCode(), "ACTIVE", startsAt, endsAt, "审批占用", 1);
        assertEquals(200, internalOccupancyRequest("M2", sourceId, token, active).statusCode());
        assertEquals(200, internalOccupancyRequest("M2", sourceId, token, active).statusCode());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_occupancy_block WHERE source='M2' AND source_id=?",
            Integer.class, sourceId));

        error(internalOccupancyRequest("M2", sourceId, token,
            occupancyJson(fixture.roomCode(), "ACTIVE", startsAt, endsAt, "同版本改内容", 1)), 409, "CONFLICT");
        assertEquals("审批占用", db.queryForObject("SELECT reason FROM m1_occupancy_block WHERE source='M2' AND source_id=?",
            String.class, sourceId));
        assertEquals(1L, db.queryForObject("SELECT source_version FROM m1_occupancy_block WHERE source='M2' AND source_id=?",
            Long.class, sourceId));
        String released = occupancyJson(fixture.roomCode(), "RELEASED", startsAt, endsAt, "审批撤销", 2);
        assertEquals(200, internalOccupancyRequest("M2", sourceId, token, released).statusCode());
        error(internalOccupancyRequest("M2", sourceId, token, active), 409, "CONFLICT");
        assertEquals("RELEASED", db.queryForObject("SELECT state FROM m1_occupancy_block WHERE source='M2' AND source_id=?",
            String.class, sourceId));
        assertEquals(2L, db.queryForObject("SELECT source_version FROM m1_occupancy_block WHERE source='M2' AND source_id=?",
            Long.class, sourceId));
        assertEquals("审批撤销", db.queryForObject("SELECT reason FROM m1_occupancy_block WHERE source='M2' AND source_id=?",
            String.class, sourceId));
    }

    @Test
    void externalOccupancyRejectsUnknownRoomsAndInvalidIntervals() throws Exception {
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 10, 0);
        String token = "m3-test-token-0123456789abcdef0123456789abcdef";
        error(internalOccupancyRequest("M3", "unknown-" + java.util.UUID.randomUUID(), token,
            occupancyJson("UNKNOWN-ROOM", "ACTIVE", startsAt, startsAt.plusHours(1), "维修", 1)), 404, "NOT_FOUND");

        BookingFixture fixture = bookingFixture(date, null, "09:00", "18:00", "NONE", true, true);
        error(internalOccupancyRequest("M3", "invalid-" + java.util.UUID.randomUUID(), token,
            occupancyJson(fixture.roomCode(), "ACTIVE", startsAt, startsAt, "维修", 1)), 400, "INVALID_INPUT");
    }

    @Test
    void activeExternalOccupancyCancelsOverlappingBookingsAndQueuesNoticeNotNoShow() throws Exception {
        authenticateAsTestAdmin();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 10, 0);
        JsonNode booking = jsonSuccess(createBooking("admin-session", fixture.seatCode(), startsAt, 2), 201);
        String checkedInSeat = "CHECKED-IN-" + java.util.UUID.randomUUID();
        db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type, active) VALUES (?, ?, 'NONE', true)",
            checkedInSeat, fixture.roomCode());
        java.util.UUID checkedInBooking = seedBooking(701, "external-cancel-checked-in", "签到中用户",
            new BookingFixture(fixture.roomCode(), checkedInSeat), startsAt, startsAt.plusHours(2), "CHECKED_IN");
        db.update("UPDATE m1_booking SET checked_in_at=? WHERE public_id=?", startsAt, checkedInBooking);
        String sourceId = "repair-" + java.util.UUID.randomUUID();
        String update = occupancyJson(fixture.roomCode(), "ACTIVE", startsAt.plusMinutes(30),
            startsAt.plusHours(1), "设备维修", 1);

        HttpResponse<String> response = internalOccupancyRequest("M3", sourceId,
            "m3-test-token-0123456789abcdef0123456789abcdef", update);

        assertEquals(200, response.statusCode(), response.body());
        assertEquals(200, internalOccupancyRequest("M3", sourceId,
            "m3-test-token-0123456789abcdef0123456789abcdef", update).statusCode());
        assertEquals("CANCELLED_EXTERNAL", db.queryForObject("SELECT status FROM m1_booking WHERE public_id=?",
            String.class, java.util.UUID.fromString(booking.path("id").asText())));
        assertEquals("M3", db.queryForObject("""
            SELECT source FROM m1_booking_event WHERE booking_id=(SELECT booking_id FROM m1_booking WHERE public_id=?)
              AND to_status='CANCELLED_EXTERNAL'
            """, String.class, java.util.UUID.fromString(booking.path("id").asText())));
        String eventKey = db.queryForObject("SELECT event_key FROM m1_booking_event WHERE booking_id=(SELECT booking_id FROM m1_booking WHERE public_id=?) AND to_status='CANCELLED_EXTERNAL'",
            String.class, java.util.UUID.fromString(booking.path("id").asText()));
        assertEquals("PENDING_CONFIGURATION", db.queryForObject("SELECT delivery_state FROM m1_outbox WHERE event_key=?",
            String.class, eventKey));
        assertEquals("CANCELLED_EXTERNAL", db.queryForObject("SELECT status FROM m1_booking WHERE public_id=?",
            String.class, checkedInBooking));
        assertEquals(2, db.queryForObject("SELECT count(*) FROM m1_outbox WHERE event_key IN (?, ?)", Integer.class,
            eventKey, "BOOKING_CANCELLED_EXTERNAL:" + checkedInBooking));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_no_show WHERE booking_id=(SELECT booking_id FROM m1_booking WHERE public_id=?)",
            Integer.class, java.util.UUID.fromString(booking.path("id").asText())));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_no_show WHERE booking_id=(SELECT booking_id FROM m1_booking WHERE public_id=?)",
            Integer.class, checkedInBooking));
    }

    @Test
    void externalOccupancySerializesWithConcurrentBookingOnTheRoomLock() throws Exception {
        authenticateAsTestAdmin();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        BookingFixture fixture = bookingFixture(date, "CS", "09:00", "18:00", "NONE", true, true);
        java.time.OffsetDateTime startsAt = shanghaiTime(date, 9, 0);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        String sourceId = "race-" + java.util.UUID.randomUUID();
        String blockBody = occupancyJson(fixture.roomCode(), "ACTIVE", startsAt, startsAt.plusHours(1), "维修", 1);
        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (Statement lock = blocker.createStatement()) {
                lock.execute("LOCK TABLE m1_booking IN SHARE MODE");
            }

            String csrf = csrfToken("admin-session");
            Future<HttpResponse<String>> booking = workers.submit(() -> requestWithBody("POST", "/api/v1/m1/bookings",
                "admin-session", csrf, "http://127.0.0.1:5173",
                bookingJson(fixture.seatCode(), startsAt, startsAt.plusHours(1))));
            awaitLockWaiters("query LIKE '%INSERT INTO m1_booking%'", 1);
            Future<HttpResponse<String>> occupancy = workers.submit(() -> internalOccupancyRequest("M3", sourceId,
                "m3-test-token-0123456789abcdef0123456789abcdef", blockBody));
            awaitLockWaiters("query LIKE '%m1_room%' AND query LIKE '%FOR UPDATE%'", 1);
            blocker.commit();

            assertEquals(201, booking.get(10, TimeUnit.SECONDS).statusCode());
            assertEquals(200, occupancy.get(10, TimeUnit.SECONDS).statusCode());
            assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_booking WHERE seat_code=? AND status='CANCELLED_EXTERNAL'",
                Integer.class, fixture.seatCode()));
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void statisticsSubtractInactiveSeatsClosedHoursAndExternalOccupancy() throws Exception {
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).minusDays(1);
        testClock.setInstant(shanghaiTime(date, 13, 0).toInstant());
        BookingFixture fixture = bookingFixture(date, null, "09:00", "12:00", "NONE", true, true);
        db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type, active) VALUES (?, ?, 'NONE', false)",
            "INACTIVE-" + java.util.UUID.randomUUID(), fixture.roomCode());
        java.time.OffsetDateTime nine = shanghaiTime(date, 9, 0);
        java.time.OffsetDateTime ten = shanghaiTime(date, 10, 0);
        java.time.OffsetDateTime eleven = shanghaiTime(date, 11, 0);
        java.util.UUID checkedIn = seedBooking(501, "stats-checked-in", "签到用户", fixture, nine, ten, "COMPLETED");
        db.update("UPDATE m1_booking SET checked_in_at=? WHERE public_id=?", nine.plusMinutes(5), checkedIn);
        java.util.UUID noShow = seedBooking(502, "stats-no-show", "爽约用户", fixture, ten, eleven, "NO_SHOW");
        db.update("UPDATE m1_booking SET cancelled_at=? WHERE public_id=?", ten.plusMinutes(15), noShow);
        java.util.UUID cancelled = seedBooking(503, "stats-cancelled", "取消用户", fixture, eleven,
            shanghaiTime(date, 12, 0), "CANCELLED");
        db.update("UPDATE m1_booking SET cancelled_at=? WHERE public_id=?", shanghaiTime(date, 8, 0), cancelled);
        db.update("""
            INSERT INTO m1_occupancy_block(source, source_id, source_version, room_code, state, starts_at, ends_at, reason)
            VALUES ('M2', ?, 1, ?, 'RELEASED', ?, ?, '会议占用')
            """, "stats-" + java.util.UUID.randomUUID(), fixture.roomCode(), eleven,
            shanghaiTime(date, 12, 0));
        db.update("""
            INSERT INTO m1_occupancy_block(source, source_id, source_version, room_code, state, starts_at, ends_at, reason)
            VALUES ('M3', ?, 1, ?, 'ACTIVE', ?, ?, '重叠维修占用')
            """, "stats-overlap-" + java.util.UUID.randomUUID(), fixture.roomCode(), eleven.plusMinutes(30),
            shanghaiTime(date, 12, 0));
        authenticateAsTestAdmin();

        JsonNode rows = jsonSuccess(request("GET", "/api/v1/m1/admin/statistics?from=" + date + "&to=" + date,
            "admin-session", null, null), 200);

        JsonNode row = java.util.stream.StreamSupport.stream(rows.spliterator(), false)
            .filter(value -> fixture.roomCode().equals(value.path("roomCode").asText())).findFirst().orElseThrow();
        assertEquals(2.0, row.path("openSeatHours").asDouble(), 0.001);
        assertEquals(1.25, row.path("reservedSeatHours").asDouble(), 0.001);
        assertEquals(0.625, row.path("utilization").asDouble(), 0.001);
        assertEquals(0.5, row.path("checkInRate").asDouble(), 0.001);
        assertEquals(1, row.path("cancellations").asInt());
        assertEquals(1, row.path("noShows").asInt());
    }

    @Test
    void statisticsRequirePermissionAndRespectRoomScopes() throws Exception {
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).minusDays(1);
        BookingFixture visible = bookingFixture(date, null, "09:00", "12:00", "NONE", true, true);
        BookingFixture hidden = bookingFixture(date, null, "09:00", "12:00", "NONE", true, true);
        error(request("GET", "/api/v1/m1/admin/statistics?from=" + date + "&to=" + date,
            "member-session", null, null), 403, "FORBIDDEN");

        TestUser scoped = grantUserPermissions("m1:statistics:read");
        db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)",
            scoped.username(), visible.roomCode());
        JsonNode rows = jsonSuccess(request("GET", "/api/v1/m1/admin/statistics?from=" + date + "&to=" + date,
            "statistics-session", null, null), 200);
        assertEquals(1, rows.size());
        assertEquals(visible.roomCode(), rows.get(0).path("roomCode").asText());
        error(request("GET", "/api/v1/m1/admin/statistics?from=" + date + "&to=" + date
            + "&roomCode=" + hidden.roomCode(), "statistics-session", null, null), 403, "FORBIDDEN");
    }

    @Test
    void statisticsRejectReversedAndOverlongDateRanges() throws Exception {
        authenticateAsTestAdmin();
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        error(request("GET", "/api/v1/m1/admin/statistics?from=" + today + "&to=" + today.minusDays(1),
            "admin-session", null, null), 400, "INVALID_INPUT");
        error(request("GET", "/api/v1/m1/admin/statistics?from=" + today.minusDays(367) + "&to=" + today,
            "admin-session", null, null), 400, "INVALID_INPUT");
    }

    @AfterAll
    static void stopIdentityServer() {
        identityServer.stop(0);
    }
}
