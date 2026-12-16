package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.availability.HourlyAvailabilityService;
import edu.campus.reservation.availability.PendingRiskClient;
import edu.campus.reservation.availability.PendingRiskService;
import edu.campus.reservation.booking.ReservationPolicy;
import edu.campus.reservation.settings.M1SettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class HourlyAvailabilityIntegrationTest {
    private static final LocalDate DATE = LocalDate.of(2030, 1, 2);
    private static final CurrentIdentity STUDENT = new CurrentIdentity(42, "student", "学生", "CS");
    private JdbcTemplate db;
    private HourlyAvailabilityService service;
    private String room;

    @BeforeEach
    void setUp() {
        String url = M1TestDatabaseGuard.requireDisposable(
            System.getenv("TEST_DB_URL"), System.getenv("M1_TEST_DB_DISPOSABLE"));
        db = new JdbcTemplate(new DriverManagerDataSource(url,
            System.getenv().getOrDefault("M1_DB_USER", "campus_m1"),
            System.getenv().getOrDefault("M1_DB_PASSWORD", "")));
        Clock clock = Clock.fixed(Instant.parse("2029-12-31T00:00:00Z"), ZoneOffset.UTC);
        M1SettingsService settings = new M1SettingsService(db);
        service = new HourlyAvailabilityService(db, new ReservationPolicy(clock, settings), settings, clock);
        room = "JA" + Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        db.update("INSERT INTO m1_room(room_code, name, department_code, building_code) VALUES (?, ?, 'CS', 'JA')", room, room);
        db.update("INSERT INTO m1_opening_hour(room_code, day_of_week, opens_at, closes_at) VALUES (?, ?, '09:00', '14:00')",
            room, DATE.getDayOfWeek().getValue());
        for (int seat = 1; seat <= 12; seat++) {
            db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type) VALUES (?, ?, ?)",
                code(seat), room, seat == 7 ? "FIXED" : "NONE");
        }
        for (int hour = 9; hour <= 12; hour++) {
            int count = new int[] {5, 6, 10, 12}[hour - 9];
            for (int seat = 1; seat <= count; seat++) book(seat, hour);
        }
        db.update("INSERT INTO m1_occupancy_block(source, source_id, source_version, room_code, state, starts_at, ends_at, reason) VALUES ('M2', ?, 1, ?, 'ACTIVE', ?, ?, '测试占用')",
            UUID.randomUUID().toString(), room, time(13), time(14));
    }

    @Test
    void hourlyCountsUseActiveSeatsAndKeepClosedAndOccupiedHoursUnavailable() {
        var result = service.hours(STUDENT, DATE, "JA").rooms().stream()
            .filter(item -> item.roomCode().equals(room)).findFirst().orElseThrow();
        assertEquals(7, result.slots().get(9).availableSeats());
        assertEquals(6, result.slots().get(10).availableSeats());
        assertEquals(2, result.slots().get(11).availableSeats());
        assertEquals(0, result.slots().get(12).availableSeats());
        assertFalse(result.slots().get(12).selectable());
        assertEquals("整教室已占用", result.slots().get(13).reason());
        assertEquals("不在开放时间内", result.slots().get(14).reason());
        assertTrue(service.hours(STUDENT, DATE, "JB").rooms().stream().noneMatch(r -> r.roomCode().equals(room)));
        assertTrue(service.hours(new CurrentIdentity(43, "other", "其他", "EE"), DATE, "JA")
            .rooms().stream().noneMatch(r -> r.roomCode().equals(room)));
    }

    @Test
    void maintenanceOccupancyUsesItsOwnReasonInsteadOfAGenericDisabledRoom() {
        String maintenanceRoom = "JA" + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1_000_000_000L);
        db.update("INSERT INTO m1_room(room_code, name, building_code) VALUES (?, ?, 'JA')",
            maintenanceRoom, maintenanceRoom);
        db.update("INSERT INTO m1_opening_hour(room_code, day_of_week, opens_at, closes_at) VALUES (?, ?, '09:00', '14:00')",
            maintenanceRoom, DATE.getDayOfWeek().getValue());
        db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type) VALUES (?, ?, 'NONE')",
            maintenanceRoom + "-01", maintenanceRoom);
        db.update("INSERT INTO m1_occupancy_block(source, source_id, source_version, room_code, state, starts_at, ends_at, reason) VALUES ('M3', ?, 1, ?, 'ACTIVE', ?, ?, '报修停用')",
            UUID.randomUUID().toString(), maintenanceRoom, time(10), time(11));
        var result = service.hours(STUDENT, DATE, "JA").rooms().stream()
            .filter(item -> item.roomCode().equals(maintenanceRoom)).findFirst().orElseThrow();
        assertEquals("房间维护中", result.slots().get(10).reason());
        assertFalse(result.slots().get(10).available());
        assertTrue(result.slots().get(9).available());
    }

    @Test
    void seatMapOnlyAllowsSeatsFreeThroughoutTheWholeSelection() {
        var map = service.seats(STUDENT, DATE, time(9), 2, room);
        assertEquals("OCCUPIED", map.seats().stream().filter(s -> s.seatCode().equals(code(1))).findFirst().orElseThrow().status());
        var free = map.seats().stream().filter(s -> s.seatCode().equals(code(7))).findFirst().orElseThrow();
        assertEquals("AVAILABLE", free.status());
        assertEquals("FIXED", free.outletType());
        db.update("UPDATE m1_seat SET active = false WHERE seat_code = ?", code(7));
        assertEquals("DISABLED", service.seats(STUDENT, DATE, time(9), 2, room).seats().stream()
            .filter(s -> s.seatCode().equals(code(7))).findFirst().orElseThrow().status());
    }

    @Test
    void existingRoomsWithoutABuildingRemainVisibleWithoutGuessingTheirPrefix() {
        String oldRoom = "LEGACY-" + UUID.randomUUID();
        db.update("INSERT INTO m1_room(room_code, name) VALUES (?, '原有自习室')", oldRoom);
        assertTrue(service.hours(STUDENT, DATE, "UNASSIGNED").rooms().stream()
            .anyMatch(item -> item.roomCode().equals(oldRoom)));
        assertTrue(service.hours(STUDENT, DATE, "JA").rooms().stream()
            .noneMatch(item -> item.roomCode().equals(oldRoom)));
    }

    @Test
    void separateFreeSeatsInEachHourDoNotImplyOneFreeSeatForTheWholeWindow() {
        String tinyRoom = "JA" + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 1_000_000_000L);
        db.update("INSERT INTO m1_room(room_code, name, building_code) VALUES (?, ?, 'JA')", tinyRoom, tinyRoom);
        db.update("INSERT INTO m1_opening_hour(room_code, day_of_week, opens_at, closes_at) VALUES (?, ?, '09:00', '12:00')",
            tinyRoom, DATE.getDayOfWeek().getValue());
        for (int seat = 1; seat <= 2; seat++) {
            String seatCode = tinyRoom + "-0" + seat;
            db.update("INSERT INTO m1_seat(seat_code, room_code, outlet_type) VALUES (?, ?, 'NONE')", seatCode, tinyRoom);
            db.update("INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status) VALUES (42, 'student', '学生', ?, ?, ?, ?, 'RESERVED')",
                tinyRoom, seatCode, time(seat == 1 ? 9 : 10), time(seat == 1 ? 10 : 11));
        }
        var roomResult = service.hours(STUDENT, DATE, "JA").rooms().stream()
            .filter(item -> item.roomCode().equals(tinyRoom)).findFirst().orElseThrow();
        assertEquals(1, roomResult.slots().get(9).availableSeats());
        assertEquals(1, roomResult.slots().get(10).availableSeats());
        assertTrue(service.seats(STUDENT, DATE, time(9), 2, tinyRoom).seats().stream()
            .noneMatch(seat -> seat.status().equals("AVAILABLE")));
    }

    @Test
    void riskConfirmationIsBoundToTheStudentWindowAndCurrentApplicationSnapshot() throws Exception {
        var body = new AtomicReference<>(riskJson("PENDING_REVIEW"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/risk", exchange -> {
            byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var client = new PendingRiskClient(new ObjectMapper().findAndRegisterModules(),
                "http://127.0.0.1:" + server.getAddress().getPort() + "/risk", "test-risk-secret", 2000, 3000);
            var risks = new PendingRiskService(client, service, "test-secret-at-least-32-bytes-long");
            var snapshot = risks.snapshot(STUDENT, DATE, room, time(9), 1);
            assertEquals(1, snapshot.windows().size());
            assertNotNull(snapshot.confirmationToken());
            assertEquals("M2_RISK_CONFIRMATION_REQUIRED", assertThrows(M1ApiException.class,
                () -> risks.verify(STUDENT, room, time(9), time(10), null)).code());
            assertDoesNotThrow(() -> risks.verify(STUDENT, room, time(9), time(10), snapshot.confirmationToken()));
            assertThrows(M1ApiException.class, () -> risks.verify(new CurrentIdentity(43, "other", "其他", "CS"),
                room, time(9), time(10), snapshot.confirmationToken()));
            body.set(riskJson("APPROVED_AWAITING_RESOURCE_CONFIRMATION"));
            assertThrows(M1ApiException.class, () -> risks.verify(STUDENT, room, time(9), time(10), snapshot.confirmationToken()));
            body.set("{\"items\":[]}");
            assertDoesNotThrow(() -> risks.verify(STUDENT, room, time(9), time(10), null));
        } finally {
            server.stop(0);
        }
    }

    private String riskJson(String status) {
        return """
            {"items":[{"applicationId":"a4a71f1e-79c5-48a7-9cc0-c37fef109916","roomCode":"%s",
            "startsAt":"2030-01-02T09:00:00+08:00","endsAt":"2030-01-02T10:00:00+08:00","status":"%s"}]}
            """.formatted(room, status);
    }

    private String code(int seat) { return room + "-" + String.format("%02d", seat); }
    private OffsetDateTime time(int hour) { return DATE.atTime(hour, 0).atOffset(ZoneOffset.ofHours(8)); }
    private void book(int seat, int hour) {
        db.update("INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status) VALUES (42, 'student', '学生', ?, ?, ?, ?, 'RESERVED')",
            room, code(seat), time(hour), time(hour + 1));
    }
}
