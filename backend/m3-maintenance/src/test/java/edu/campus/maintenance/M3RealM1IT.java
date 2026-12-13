package edu.campus.maintenance;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.UUID;
import edu.campus.maintenance.integration.M1ResourceClient;
import edu.campus.maintenance.security.Actor;
import edu.campus.maintenance.workorder.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import edu.campus.maintenance.integration.ResourceSyncWorker;

/** Real separately-running M1 jar; enabled explicitly by -Preal-m1. No M1 code import. */
class M3RealM1IT {
    static Process m1;
    static int port;
    static final String TOKEN = "m3-real-network-test-only-token-32-bytes";
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    JdbcTemplate db;
    TransactionTemplate tx;
    WorkOrderService orders;
    ResourceSyncWorker worker;
    @BeforeAll static void startM1() throws Exception {
        Path jar = Path.of(System.getProperty("m3.m1.jar", "../m1-reservation/target/m1-reservation-0.1.0.jar")).toAbsolutePath();
        assertTrue(Files.isRegularFile(jar), "Build backend/m1-reservation first (mvn -f backend/pom.xml package -DskipTests)");
        try (var socket = new java.net.ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); }
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(), "-jar", jar.toString());
        var env = process.environment();
        env.put("M1_DB_URL", TestDatabase.PG.getJdbcUrl("campus_m1", "postgres")); env.put("M1_DB_USER", "campus_m1");
        env.put("M1_DB_PASSWORD", TestDatabase.PASSWORD); env.put("M1_SERVER_PORT", Integer.toString(port));
        env.put("M1_M3_TOKEN", TOKEN); env.put("M1_CSRF_SECRET", "m1-real-test-csrf-secret-at-least-32-bytes");
        env.put("M1_CHECKIN_HMAC_SECRET", "m1-real-test-checkin-secret-at-least-32-bytes");
        env.put("M1_SCHEDULER_ENABLED", "false"); env.put("M1_BOOTSTRAP_ADMIN_USERNAME", "");
        process.redirectErrorStream(true).redirectOutput(Path.of("target/m3-real-m1.log").toFile());
        m1 = process.start();
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        while (System.nanoTime() < deadline) {
            assertTrue(m1.isAlive(), "M1 exited; see target/m3-real-m1.log");
            try {
                var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/m1/csrf"))
                    .timeout(Duration.ofSeconds(1)).GET().build(), HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() == 401) return;
            } catch (java.io.IOException e) { /* Waiting for this test's own process. */ }
            Thread.sleep(200);
        }
        fail("M1 startup timed out");
    }
    @AfterAll static void stopM1() throws Exception { if (m1 != null) { m1.destroy(); if (!m1.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) m1.destroyForcibly(); } }
    @BeforeEach void setup() {
        var source = new DriverManagerDataSource(TestDatabase.URL, "campus_m3", TestDatabase.PASSWORD);
        db = new JdbcTemplate(source); tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        orders = new WorkOrderService(db, new AccessPolicy(db), Clock.systemUTC(), new FaultAdvisories(db), JSON,
            new edu.campus.maintenance.notifications.BellNotifier(db, Clock.systemUTC(),
                new edu.campus.maintenance.notifications.IdentityLink(db)),
            Duration.ofHours(8), Duration.ofHours(24));
        var client = new M1ResourceClient("http://127.0.0.1:" + port, TOKEN, Duration.ofSeconds(3), JSON);
        worker = new ResourceSyncWorker(db, tx, orders, client, 5, Duration.ofHours(24));
    }
    @Test void actualM1KeepsSecondWorkOrderBlockedWhenFirstIsRestored() {
        String room = "JA-REAL-" + UUID.randomUUID().toString().substring(0, 8);
        TestDatabase.ADMIN.update("INSERT INTO m1_room(room_code,name) VALUES (?, '真实HTTP测试合成房间')", room);
        TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope VALUES ('real-dispatcher','DISPATCHER',?),('real-tech','TECHNICIAN',?)", room, room);
        var reporter = new Actor(101, "real-reporter", "合成报修人", null);
        var dispatcher = new Actor(102, "real-dispatcher", "合成调度员", null);
        var tech = new Actor(103, "real-tech", "合成维修员", null);
        String seat = room + "-S1";
        TestDatabase.ADMIN.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES (?,?,'NONE')", seat, room);
        OffsetDateTime starts = OffsetDateTime.now(ZoneOffset.UTC).plusHours(1).withMinute(0).withSecond(0).withNano(0);
        TestDatabase.ADMIN.update("""
            INSERT INTO m1_booking(user_id,username,display_name,room_code,seat_code,starts_at,ends_at,status)
            VALUES (999,'synthetic-booker','合成预约人',?,?,?,?,'RESERVED')
            """, room, seat, starts, starts.plusHours(1));
        var first = createAndStart(room, reporter, dispatcher, tech);
        var second = createAndStart(room, reporter, dispatcher, tech);
        assertEquals(2L, active(room));
        UUID id = first.id();
        assertEquals("CANCELLED_EXTERNAL", TestDatabase.ADMIN.queryForObject("SELECT status FROM m1_booking WHERE room_code=?", String.class, room));
        assertEquals(0L, TestDatabase.ADMIN.queryForObject("SELECT count(*) FROM m1_no_show WHERE user_id=999", Long.class));
        tx.execute(s -> orders.addRepairNote(id, new WorkOrderService.RepairNote(4, "已完成合成维修"), tech));
        tx.execute(s -> orders.submit(id, new WorkOrderService.Change(5), tech));
        TestDatabase.ADMIN.update("UPDATE m3_work_order SET acceptance_passed=true,accepted_by=?,accepted_at=now() WHERE id=?", reporter.id(), id);
        tx.execute(s -> orders.requestRestorationAfterAcceptance(id, reporter));
        worker.runBatch();
        assertEquals("CLOSED", orders.get(id, reporter).status());
        assertEquals("IN_REPAIR", orders.get(second.id(), reporter).status());
        assertEquals(1L, active(room));
        assertEquals("CANCELLED_EXTERNAL", TestDatabase.ADMIN.queryForObject("SELECT status FROM m1_booking WHERE room_code=?", String.class, room));
        assertEquals("ACTIVE", TestDatabase.ADMIN.queryForObject("SELECT state FROM m1_occupancy_block WHERE source='M3' AND source_id=?", String.class, second.id().toString()));
    }
    @Test void newUrgentRepairLeavesActualM1BookingAndIndependentRestrictionUntouched() {
        String room = "JB-REAL-" + UUID.randomUUID().toString().substring(0, 8);
        String seat = room + "-01";
        var reporter = new Actor(201, "real-reporter", "合成报修人", null);
        var dispatcher = new Actor(202, "real-dispatcher", "合成派单员", null);
        var tech = new Actor(203, "real-tech", "合成维修员", null);
        TestDatabase.ADMIN.update("INSERT INTO m1_room(room_code,name) VALUES (?, '增量合成房间')", room);
        TestDatabase.ADMIN.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES (?,?,'NONE')", seat, room);
        TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope VALUES ('real-dispatcher','DISPATCHER',?),('real-tech','TECHNICIAN',?)", room, room);
        OffsetDateTime starts = OffsetDateTime.now(ZoneOffset.UTC).plusDays(1).withMinute(0).withSecond(0).withNano(0);
        TestDatabase.ADMIN.update("""
            INSERT INTO m1_booking(user_id,username,display_name,room_code,seat_code,starts_at,ends_at,status)
            VALUES (999,'synthetic-booker','合成预约人',?,?,?,?,'RESERVED')
            """, room, seat, starts, starts.plusHours(1));
        createAndStart(room, reporter, dispatcher, tech);
        var order = tx.execute(s -> orders.report(new WorkOrderService.Report(room, "窗边漏水", "合成描述"), "hint", reporter));
        tx.execute(s -> orders.assign(order.id(), new WorkOrderService.Assignment(1, "URGENT", "INTERNAL", tech.username(), null), dispatcher));
        tx.execute(s -> orders.start(order.id(), new WorkOrderService.Change(2), tech));
        assertEquals("IN_REPAIR", orders.get(order.id(), reporter).status());
        assertEquals(0, worker.runBatch());
        assertEquals(0L, db.queryForObject("SELECT count(*) FROM m3_resource_task WHERE work_order_id=?", Long.class, order.id()));
        assertEquals(1L, active(room));
        // Use a separate unblocked room to check that its existing seat booking remains valid.
        String available = "JA-OPEN-" + UUID.randomUUID().toString().substring(0, 8);
        String availableSeat = available + "-01";
        TestDatabase.ADMIN.update("INSERT INTO m1_room(room_code,name) VALUES (?, '无独立限制')", available);
        TestDatabase.ADMIN.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES (?,?,'NONE')", availableSeat, available);
        TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope VALUES ('real-dispatcher','DISPATCHER',?),('real-tech','TECHNICIAN',?)", available, available);
        TestDatabase.ADMIN.update("""
            INSERT INTO m1_booking(user_id,username,display_name,room_code,seat_code,starts_at,ends_at,status)
            VALUES (999,'synthetic-booker','合成预约人',?,?,?,?,'RESERVED')
            """, available, availableSeat, starts.plusHours(2), starts.plusHours(3));
        var open = tx.execute(s -> orders.report(new WorkOrderService.Report(available, "窗边漏水", "合成描述"), "hint-open", reporter));
        tx.execute(s -> orders.assign(open.id(), new WorkOrderService.Assignment(1, "URGENT", "INTERNAL", tech.username(), null), dispatcher));
        tx.execute(s -> orders.start(open.id(), new WorkOrderService.Change(2), tech));
        assertEquals(0, worker.runBatch());
        assertEquals(0L, active(available));
        assertEquals("RESERVED", TestDatabase.ADMIN.queryForObject("SELECT status FROM m1_booking WHERE room_code=?", String.class, available));
    }

    WorkOrder createAndStart(String room, Actor reporter, Actor dispatcher, Actor tech) {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = orders.now();
        TestDatabase.ADMIN.update("""
            INSERT INTO m3_work_order(id,reporter_id,reporter_username,request_key,room_code,title,description,priority,
              status,assigned_username,resource_version,block_starts_at,created_at,updated_at,version)
            VALUES (?,?,?,?,?,'历史合成故障','仅用于测试','NORMAL','STARTING_REPAIR',?,1,?,?,?,3)
            """, id, reporter.id(), reporter.username(), id.toString(), room, tech.username(), now, now, now);
        TestDatabase.ADMIN.update("""
            INSERT INTO m3_resource_task(id,work_order_id,source_version,room_code,desired_state,starts_at,reason,state,available_at,created_at)
            VALUES (?, ?, 1, ?, 'ACTIVE', ?, ?, 'PENDING', ?, ?)
            """, UUID.randomUUID(), id, room, now, "工单 " + id + " 维修下架", now, now);
        worker.runBatch();
        WorkOrder result = orders.get(id, reporter);
        assertEquals("IN_REPAIR", result.status());
        return result;
    }
    long active(String room) { return TestDatabase.ADMIN.queryForObject("SELECT count(*) FROM m1_occupancy_block WHERE room_code=? AND state='ACTIVE'", Long.class, room); }
}
