package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.booking.BookingService;
import edu.campus.reservation.booking.BookingView;
import edu.campus.reservation.booking.ReservationTransitionService;
import edu.campus.reservation.notification.BellDeliveryService;
import edu.campus.reservation.notification.FaultReportConsumer;
import edu.campus.reservation.occupancy.ExternalOccupancyService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {
    "m1.security.csrf-secret=test-only-secret-with-more-than-thirty-two-bytes",
    "m1.checkin.hmac-secret=test-only-check-in-hmac-secret-at-least-32-bytes",
    "m1.bootstrap-admin-username=", "m1.scheduler.enabled=false",
    "m1.bell.enabled=false", "m1.faults.enabled=false", "m1.bell.batch-size=100"
})
class M1BellNotificationIntegrationTest {
    private static final Instant NOW = Instant.parse("2030-01-02T01:50:00Z");
    private static final OffsetDateTime START = OffsetDateTime.parse("2030-01-02T02:00:00Z");
    private static final String D_TOKEN = "m1-fake-d-token";
    private static final String M3_TOKEN = "m1-fake-m3-token";
    private static final String M2_RISK_TOKEN = "disposable-fake-m2-risk-token-0123456789";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger D_STATUS = new AtomicInteger(202);
    private static final AtomicInteger M3_STATUS = new AtomicInteger(200);
    private static final AtomicReference<String> M3_BODY = new AtomicReference<>("{\"events\":[],\"nextCursor\":0}");
    private static final List<String> D_BODIES = new CopyOnWriteArrayList<>();
    private static final List<String> D_AUTH = new CopyOnWriteArrayList<>();
    private static final List<String> M3_AUTH = new CopyOnWriteArrayList<>();
    private static final HttpServer SERVER = fakeServer();

    @Autowired JdbcTemplate db;
    @Autowired BookingService bookingService;
    @Autowired ReservationTransitionService transitions;
    @Autowired ExternalOccupancyService occupancy;
    @Autowired BellDeliveryService delivery;
    @Autowired FaultReportConsumer faults;
    @Autowired TestClock clock;
    @Autowired PlatformTransactionManager transactions;

    @TestConfiguration
    static class Config {
        @Bean @Primary TestClock fixedTestClock() { return new TestClock(); }
    }
    static class TestClock extends Clock {
        private final AtomicReference<Instant> value = new AtomicReference<>(NOW);
        void set(Instant instant) { value.set(instant); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(value.get(), zone); }
        @Override public Instant instant() { return value.get(); }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String url = M1TestDatabaseGuard.requireDisposable(
            System.getenv("TEST_DB_URL"), System.getenv("M1_TEST_DB_DISPOSABLE"));
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("M1_DB_USER", "campus_m1"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("M1_DB_PASSWORD", ""));
        registry.add("m1.bell.d-url", () -> baseUrl() + "/d");
        registry.add("m1.bell.token", () -> D_TOKEN);
        registry.add("m1.faults.events-url", () -> baseUrl() + "/m3");
        registry.add("m1.faults.token", () -> M3_TOKEN);
        registry.add("m1.m2-risk.url", () -> baseUrl() + "/m2-risk");
        registry.add("m1.m2-risk.token", () -> M2_RISK_TOKEN);
    }

    @BeforeEach
    void resetFakeServices() {
        clock.set(NOW);
        D_STATUS.set(202);
        M3_STATUS.set(200);
        M3_BODY.set("{\"events\":[],\"nextCursor\":0}");
        D_BODIES.clear(); D_AUTH.clear(); M3_AUTH.clear();
    }
    @AfterAll static void stopFakeServer() { SERVER.stop(0); }

    @Test
    void successfulBookingCreatesHolderNoticeAndRollbackCreatesNeitherBookingNorNotice() {
        String room = room();
        String seat = seat(room, "01");
        CurrentIdentity owner = new CurrentIdentity(42001, "bell-owner", "测试学生", null);
        var request = new BookingService.CreateBookingRequest(seat, START, START.plusHours(2));
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            bookingService.create(owner, request);
            throw new IllegalStateException("force rollback");
        }));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM m1_booking WHERE seat_code=?", Integer.class, seat));
        assertEquals(0, db.queryForObject("""
            SELECT count(*) FROM m1_bell_notification n JOIN m1_booking b ON b.booking_id=n.booking_id
            WHERE b.seat_code=?
            """, Integer.class, seat));

        var created = bookingService.create(owner, request);
        var rows = notices(created.id());
        assertEquals(2, rows.size(), "success and immediate pre-start reminder");
        assertTrue(rows.stream().allMatch(row -> ((Number) row.get("recipient_id")).longValue() == owner.id()));
        assertTrue(rows.stream().anyMatch(row -> row.get("type").equals("M1_BOOKING_SUCCESS")
            && row.get("content").toString().contains(seat)
            && row.get("content").toString().contains("10:00")
            && row.get("content").toString().contains("12:00")));
        assertTrue(rows.stream().allMatch(row -> row.get("target_path").equals("/app/m1/bookings/" + created.id())));
    }

    @Test
    void remindersAndNoShowFollowWindowsWithNoLateCheckInBell() {
        BookingView booking = book(room(), "01", 42002);
        clock.set(START.plusMinutes(10).toInstant());
        transitions.processDue(booking.id(), START.plusMinutes(10));
        transitions.processDue(booking.id(), START.plusMinutes(10));
        assertEquals(1, count(booking.id(), "M1_NO_CHECK_IN_REMINDER"));
        clock.set(START.plusMinutes(15).toInstant());
        transitions.processDue(booking.id(), START.plusMinutes(15));
        transitions.processDue(booking.id(), START.plusMinutes(15));
        assertEquals(1, count(booking.id(), "M1_NO_SHOW"));
        assertEquals("NO_SHOW", db.queryForObject("SELECT status FROM m1_booking WHERE public_id=?", String.class, booking.id()));

        clock.set(NOW);
        BookingView delayed = book(room(), "01", 42003);
        clock.set(START.plusMinutes(20).toInstant());
        transitions.processDue(delayed.id(), START.plusMinutes(20));
        assertEquals(0, count(delayed.id(), "M1_NO_CHECK_IN_REMINDER"));
        assertEquals(1, count(delayed.id(), "M1_NO_SHOW"));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_outbox WHERE event_key=?", Integer.class,
            "BOOKING_REMINDER_NO_CHECK_IN:" + delayed.id()), "existing email behavior remains intact");
    }

    @Test
    void schedulerAtFifteenMinutesBeforeStartQueuesOneReminder() {
        clock.set(START.minusMinutes(30).toInstant());
        BookingView booking = book(room(), "01", 42015);
        assertEquals(0, count(booking.id(), "M1_PRE_START_REMINDER"));
        clock.set(START.minusMinutes(15).toInstant());
        transitions.processDue(booking.id(), START.minusMinutes(15));
        transitions.processDue(booking.id(), START.minusMinutes(15));
        assertEquals(1, count(booking.id(), "M1_PRE_START_REMINDER"));
    }

    @Test
    void externalCancellationAndNoticeCommitTogetherAndReplayOnce() {
        String room = room();
        BookingView booking = book(room, "01", 42004);
        var update = new ExternalOccupancyService.OccupancyUpdate(room, "ACTIVE", START, START.plusHours(2), "课程占用", 1);
        String sourceId = "bell-" + room;
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            occupancy.update("M2", sourceId, update);
            throw new IllegalStateException("force rollback");
        }));
        assertEquals("RESERVED", db.queryForObject("SELECT status FROM m1_booking WHERE public_id=?", String.class, booking.id()));
        assertEquals(0, count(booking.id(), "M1_EXTERNAL_CANCELLATION"));
        occupancy.update("M2", sourceId, update);
        occupancy.update("M2", sourceId, update);
        assertEquals("CANCELLED_EXTERNAL", db.queryForObject("SELECT status FROM m1_booking WHERE public_id=?", String.class, booking.id()));
        assertEquals(1, count(booking.id(), "M1_EXTERNAL_CANCELLATION"));
        String content = (String) notices(booking.id()).stream().filter(r -> r.get("type").equals("M1_EXTERNAL_CANCELLATION"))
            .findFirst().orElseThrow().get("content");
        assertTrue(content.contains("课程占用") && content.contains("不计个人爽约") && content.contains("12:00"));
        assertEquals("/app/m1/bookings/history", notices(booking.id()).stream()
            .filter(r -> r.get("type").equals("M1_EXTERNAL_CANCELLATION")).findFirst().orElseThrow().get("target_path"));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM m1_outbox WHERE event_key=?", Integer.class,
            "BOOKING_CANCELLED_EXTERNAL:" + booking.id()));
    }

    @Test
    void failedPublicDeliveryRetriesIdenticalPayloadAndOnly202MarksAccepted() throws Exception {
        BookingView booking = book(room(), "01", 42005);
        D_STATUS.set(503);
        delivery.dispatchReady();
        assertEquals("PENDING", state(booking.id(), "M1_BOOKING_SUCCESS"));
        String first = requestFor(booking.id(), "M1_BOOKING_SUCCESS");
        JsonNode request = JSON.readTree(first);
        assertEquals(42005L, request.path("recipientId").asLong());
        assertEquals("BOOKING_CREATED:" + booking.id(), request.path("eventKey").asText());
        assertTrue(D_AUTH.stream().allMatch(v -> v.equals("Bearer " + D_TOKEN)));
        D_BODIES.clear();
        D_STATUS.set(202);
        clock.set(NOW.plusSeconds(30));
        delivery.dispatchReady();
        assertEquals("SENT", state(booking.id(), "M1_BOOKING_SUCCESS"));
        assertEquals(JSON.readTree(first), JSON.readTree(requestFor(booking.id(), "M1_BOOKING_SUCCESS")));
    }

    @Test
    void pendingRemindersAreNotDeliveredAfterTheCheckInWindowOrACompletedCheckIn() throws Exception {
        BookingView late = book(room(), "01", 42010);
        clock.set(START.plusMinutes(10).toInstant());
        transitions.processDue(late.id(), START.plusMinutes(10));
        clock.set(START.plusMinutes(15).toInstant());
        transitions.processDue(late.id(), START.plusMinutes(15));

        clock.set(NOW);
        BookingView checkedIn = book(room(), "01", 42011);
        db.update("UPDATE m1_booking SET status='CHECKED_IN',checked_in_at=? WHERE public_id=?", START.minusMinutes(5), checkedIn.id());
        clock.set(START.plusMinutes(15).toInstant());
        prioritize(late.id());
        prioritize(checkedIn.id());
        delivery.dispatchReady();
        assertEquals("SKIPPED", state(late.id(), "M1_PRE_START_REMINDER"));
        assertEquals("SKIPPED", state(late.id(), "M1_NO_CHECK_IN_REMINDER"));
        assertEquals("SKIPPED", state(checkedIn.id(), "M1_PRE_START_REMINDER"));
        assertEquals("SENT", state(late.id(), "M1_NO_SHOW"));
        for (String body : D_BODIES) {
            JsonNode item = JSON.readTree(body);
            if (item.path("objectId").asText().equals(late.id().toString())) {
                assertFalse(item.path("type").asText().endsWith("REMINDER"));
            }
        }
    }

    @Test
    void concurrentDeliveriesClaimEachNoticeOnce() throws Exception {
        BookingView booking = book(room(), "01", 42012);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var tasks = java.util.stream.IntStream.range(0, 4)
                .mapToObj(i -> executor.submit(() -> delivery.dispatchReady())).toList();
            for (var task : tasks) task.get();
        }
        int count = 0;
        for (String body : D_BODIES) {
            JsonNode item = JSON.readTree(body);
            if (item.path("objectId").asText().equals(booking.id().toString())
                && item.path("type").asText().equals("M1_BOOKING_SUCCESS")) count++;
        }
        assertEquals(1, count);
    }

    @Test
    void m3FeedUsesReportTimeHolderScopeAndCursorReplaysSafely() throws Exception {
        db.update("UPDATE m1_fault_report_cursor SET last_cursor=0 WHERE singleton");
        String room = room();
        BookingView valid = book(room, "01", 42006);
        BookingView cancelled = book(room, "02", 42007);
        BookingView later = book(room, "03", 42008);
        BookingView otherRoom = book(room(), "01", 42009);
        BookingView cancelledAfterReport = book(room, "04", 42016);
        OffsetDateTime reported = OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC);
        db.update("UPDATE m1_booking SET status='CANCELLED',cancelled_at=? WHERE public_id=?", reported.minusSeconds(1), cancelled.id());
        db.update("UPDATE m1_booking SET created_at=? WHERE public_id=?", reported.plusSeconds(1), later.id());
        db.update("UPDATE m1_booking SET status='CANCELLED',cancelled_at=?,ends_at=? WHERE public_id=?",
            START.plusMinutes(30), START.plusHours(1), cancelledAfterReport.id());
        M3_BODY.set("{\"events\":[{\"eventId\":\"M3:REPORT:37\",\"roomCode\":\"" + room
            + "\",\"faultSummary\":\"窗边漏水\",\"occurredAt\":\"" + reported + "\"}],\"nextCursor\":37}");
        M3_STATUS.set(503);
        faults.poll();
        assertEquals(0L, cursor());
        M3_STATUS.set(200);
        faults.poll();
        assertEquals(37L, cursor());
        assertEquals(1, count(valid.id(), "M1_RESERVATION_FAULT"));
        assertEquals(0, count(cancelled.id(), "M1_RESERVATION_FAULT"));
        assertEquals(0, count(later.id(), "M1_RESERVATION_FAULT"));
        assertEquals(0, count(otherRoom.id(), "M1_RESERVATION_FAULT"));
        assertEquals(1, count(cancelledAfterReport.id(), "M1_RESERVATION_FAULT"));
        assertTrue(notices(cancelledAfterReport.id()).stream().filter(r -> r.get("type").equals("M1_RESERVATION_FAULT"))
            .findFirst().orElseThrow().get("content").toString().contains("12:00"), "preserve the original end time");
        var fault = notices(valid.id()).stream().filter(r -> r.get("type").equals("M1_RESERVATION_FAULT")).findFirst().orElseThrow();
        assertEquals(42006L, ((Number) fault.get("recipient_id")).longValue());
        assertTrue(fault.get("content").toString().contains("窗边漏水"));
        assertTrue(fault.get("content").toString().contains("预约仍有效"));
        assertEquals("/app/m1/bookings/" + valid.id(), fault.get("target_path"));
        assertEquals("RESERVED", db.queryForObject("SELECT status FROM m1_booking WHERE public_id=?", String.class, valid.id()));
        assertTrue(M3_AUTH.stream().allMatch(v -> v.equals("Bearer " + M3_TOKEN)));
        db.update("UPDATE m1_fault_report_cursor SET last_cursor=0 WHERE singleton");
        faults.poll();
        assertEquals(37L, cursor());
        assertEquals(1, count(valid.id(), "M1_RESERVATION_FAULT"));
        M3_BODY.set("{\"events\":[],\"nextCursor\":38}");
        faults.poll();
        assertEquals(37L, cursor(), "malformed page must not advance cursor");
    }

    @Test
    void m3PageFailureRollsBackEveryNoticeAndCursorThenCanRetry() {
        db.update("UPDATE m1_fault_report_cursor SET last_cursor=0 WHERE singleton");
        String room = room();
        BookingView good = book(room, "01", 42013);
        BookingView corrupt = book(room, "02", 42014);
        db.update("UPDATE m1_booking SET user_id=0 WHERE public_id=?", corrupt.id());
        OffsetDateTime reported = OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC);
        M3_BODY.set("{\"events\":[{\"eventId\":\"M3:REPORT:52\",\"roomCode\":\"" + room
            + "\",\"faultSummary\":\"故障\",\"occurredAt\":\"" + reported + "\"}],\"nextCursor\":52}");
        faults.poll();
        assertEquals(0L, cursor());
        assertEquals(0, count(good.id(), "M1_RESERVATION_FAULT"));
        db.update("UPDATE m1_booking SET user_id=42014 WHERE public_id=?", corrupt.id());
        faults.poll();
        assertEquals(52L, cursor());
        assertEquals(1, count(good.id(), "M1_RESERVATION_FAULT"));
        assertEquals(1, count(corrupt.id(), "M1_RESERVATION_FAULT"));
    }

    private String room() {
        String room = "BELL-" + UUID.randomUUID().toString().substring(0, 8);
        db.update("INSERT INTO m1_room(room_code,name) VALUES (?,?)", room, "测试教室");
        db.update("INSERT INTO m1_opening_hour(room_code,day_of_week,opens_at,closes_at) VALUES (?,3,'08:00','20:00')", room);
        return room;
    }
    private String seat(String room, String suffix) {
        String seat = room + "-" + suffix;
        db.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES (?,?,'NONE')", seat, room);
        return seat;
    }
    private BookingView book(String room, String suffix, long userId) {
        BookingView booking = bookingService.create(new CurrentIdentity(userId, "user-" + userId, "测试学生", null),
            new BookingService.CreateBookingRequest(seat(room, suffix), START, START.plusHours(2)));
        // Prioritize only this fixture's notices without modifying unrelated outbox rows.
        prioritize(booking.id());
        return booking;
    }
    private void prioritize(UUID id) {
        db.update("UPDATE m1_bell_notification SET available_at=? WHERE object_id=? AND state='PENDING'",
            OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusYears(100), id.toString());
    }
    private List<java.util.Map<String,Object>> notices(UUID id) {
        return db.queryForList("SELECT * FROM m1_bell_notification WHERE object_id=? ORDER BY type", id.toString());
    }
    private int count(UUID id, String type) {
        return db.queryForObject("SELECT count(*) FROM m1_bell_notification WHERE object_id=? AND type=?", Integer.class, id.toString(), type);
    }
    private String state(UUID id, String type) {
        return db.queryForObject("SELECT state FROM m1_bell_notification WHERE object_id=? AND type=?", String.class, id.toString(), type);
    }
    private long cursor() { return db.queryForObject("SELECT last_cursor FROM m1_fault_report_cursor WHERE singleton", Long.class); }
    private static String requestFor(UUID id, String type) throws IOException {
        for (String body : D_BODIES) {
            JsonNode node = JSON.readTree(body);
            if (node.path("objectId").asText().equals(id.toString()) && node.path("type").asText().equals(type)) return body;
        }
        throw new AssertionError("No matching D request for " + id + " " + type);
    }
    private static String baseUrl() { return "http://127.0.0.1:" + SERVER.getAddress().getPort(); }
    private static HttpServer fakeServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/d", exchange -> {
                D_AUTH.add(exchange.getRequestHeaders().getFirst("Authorization"));
                D_BODIES.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(D_STATUS.get(), -1);
                exchange.close();
            });
            server.createContext("/m3", exchange -> {
                M3_AUTH.add(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] body = M3_BODY.get().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(M3_STATUS.get(), body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.createContext("/m2-risk", exchange -> {
                byte[] body = "{\"items\":[]}".getBytes(StandardCharsets.UTF_8);
                int status = ("Bearer " + M2_RISK_TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization")) ? 200 : 401;
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException error) { throw new ExceptionInInitializerError(error); }
    }
}
