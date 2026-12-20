package edu.campus.maintenance;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import edu.campus.maintenance.escalation.EscalationService;
import edu.campus.maintenance.integration.ResourceSyncWorker;
import edu.campus.maintenance.notifications.NotificationDeliveryService;
import edu.campus.maintenance.notifications.NotificationTransport;
import edu.campus.maintenance.security.Actor;
import edu.campus.maintenance.workorder.WorkOrderService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(M3IntegrationTest.TimeConfiguration.class)
class M3IntegrationTest {
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    static final String ORIGIN = "http://127.0.0.1:5173";
    static final String M1_NOTIFY_TOKEN = "m1-test-notify-token-at-least-32-bytes";
    static final String M2_NOTIFY_TOKEN = "m2-test-notify-token-at-least-32-bytes";
    static final String D_BELL_TOKEN = "d-test-m3-bell-token-at-least-32-bytes";
    static final AtomicInteger identityStatus = new AtomicInteger(200);
    static final AtomicInteger m1Status = new AtomicInteger(200);
    static final AtomicInteger dStatus = new AtomicInteger(202);
    static final AtomicBoolean loseReply = new AtomicBoolean();
    static final AtomicBoolean invalidReceipt = new AtomicBoolean();
    static final ConcurrentMap<String, JsonNode> blocks = new ConcurrentHashMap<>();
    static final java.util.concurrent.CopyOnWriteArrayList<JsonNode> delivered = new java.util.concurrent.CopyOnWriteArrayList<>();
    static final AtomicInteger applies = new AtomicInteger();
    static final HttpServer IDENTITY = identityServer();
    static final HttpServer M1 = resourceServer();
    static final HttpServer D = inboxServer();
    static final HttpClient HTTP = HttpClient.newHttpClient();
    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired WorkOrderService orders;
    @Autowired ResourceSyncWorker worker;
    @Autowired EscalationService escalation;
    @Autowired NotificationDeliveryService notifications;
    @Autowired edu.campus.maintenance.notifications.BellDeliveryService bell;
    @Autowired edu.campus.maintenance.notifications.IdentityLink identityLink;
    @Autowired FakeTransport transport;
    @Autowired MutableClock clock;
    String room;

    @TestConfiguration static class TimeConfiguration {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
        @Bean @Primary FakeTransport testTransport() { return new FakeTransport(); }
    }
    static class FakeTransport implements NotificationTransport {
        final AtomicInteger attempts = new AtomicInteger();
        final AtomicInteger remainingFailures = new AtomicInteger();
        final AtomicBoolean retryable = new AtomicBoolean(true);
        final List<String> sent = Collections.synchronizedList(new ArrayList<>());
        public void send(String recipient, String subject, String text) {
            attempts.incrementAndGet();
            if (remainingFailures.getAndUpdate(n -> Math.max(0, n - 1)) > 0)
                throw new NotificationTransport.Failure("SMTP_TEST_RETRY", retryable.get());
            sent.add(recipient + "|" + subject);
        }
        void reset() { attempts.set(0); remainingFailures.set(0); retryable.set(true); sent.clear(); }
    }
    static class MutableClock extends Clock {
        final AtomicReference<Instant> value = new AtomicReference<>(Instant.parse("2026-10-26T12:00:00Z"));
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return value.get(); }
        void advance(Duration duration) { value.updateAndGet(i -> i.plus(duration)); }
    }
    @DynamicPropertySource static void configuration(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> TestDatabase.URL);
        p.add("spring.datasource.username", () -> "campus_m3");
        p.add("spring.datasource.password", () -> TestDatabase.PASSWORD);
        p.add("m3.identity-url", () -> "http://127.0.0.1:" + IDENTITY.getAddress().getPort());
        p.add("m3.m1-url", () -> "http://127.0.0.1:" + M1.getAddress().getPort());
        p.add("m3.m1-token", () -> "m3-test-service-token-at-least-32-bytes");
        p.add("m3.csrf-secret", () -> "m3-test-csrf-secret-at-least-32-bytes");
        p.add("m3.sync.enabled", () -> "false");
        p.add("m3.sync.max-attempts", () -> "3");
        p.add("m3.escalation.enabled", () -> "false");
        p.add("m3.escalation.sync-stalled-within", () -> "10m");
        p.add("m3.notifications.enabled", () -> "false");
        p.add("m3.notifications.max-attempts", () -> "3");
        p.add("m3.notifications.m1-token", () -> M1_NOTIFY_TOKEN);
        p.add("m3.notifications.m2-token", () -> M2_NOTIFY_TOKEN);
        p.add("m3.bell.enabled", () -> "false");
        p.add("m3.bell.d-url", () -> "http://127.0.0.1:" + D.getAddress().getPort());
        p.add("m3.bell.token", () -> D_BELL_TOKEN);
        p.add("m3.bell.max-attempts", () -> "3");
        p.add("m3.http-timeout", () -> "500ms");
    }
    @BeforeEach void setup() {
        identityStatus.set(200); m1Status.set(200); loseReply.set(false); invalidReceipt.set(false);
        dStatus.set(202); delivered.clear();
        blocks.clear(); applies.set(0); clock.value.set(Instant.parse("2026-10-26T12:00:00Z")); transport.reset();
        identityLink.forget();
        TestDatabase.ADMIN.update("DELETE FROM m3_identity_link");
        TestDatabase.ADMIN.update("DELETE FROM m3_bell_notification");
        TestDatabase.ADMIN.update("DELETE FROM m3_escalation");
        TestDatabase.ADMIN.update("DELETE FROM m3_notification");
        TestDatabase.ADMIN.update("DELETE FROM m3_notification_contact");
        TestDatabase.ADMIN.update("DELETE FROM m3_resource_task"); TestDatabase.ADMIN.update("DELETE FROM m3_work_order_event");
        TestDatabase.ADMIN.update("DELETE FROM m3_work_order"); TestDatabase.ADMIN.update("DELETE FROM m3_staff_scope");
        room = "JA" + UUID.randomUUID().toString().substring(0, 8);
        TestDatabase.ADMIN.update("INSERT INTO m1_room(room_code,name,department_code) VALUES (?,?,'CS')", room, "合成测试房间");
        for (String[] grant : List.of(new String[]{"dispatcher", "DISPATCHER"}, new String[]{"tech", "TECHNICIAN"}))
            TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope(username,role,room_code) VALUES (?,?,?)", grant[0], grant[1], room);
    }
    @AfterAll static void stopServers() { IDENTITY.stop(0); M1.stop(0); D.stop(0); }

    @Test void unauthenticatedAndForgedIdentityAreRejected() throws Exception {
        assertEquals(401, raw("GET", "/work-orders", null, null, null, null, null).statusCode());
        assertEquals(401, raw("GET", "/work-orders", "SESSION=student; SESSION=tech", null, null, null, null).statusCode());
        assertEquals(403, get("/work-orders", "no-permission").statusCode());
        identityStatus.set(503);
        assertEquals(503, get("/work-orders", "student").statusCode());
        assertEquals(0L, count("m3_work_order"));
    }
    @Test void maintenanceRequiresBothPermissionsEvenWithStaffScope() throws Exception {
        TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope VALUES ('rooms-only','MANAGER',?)", room);
        for (String user : List.of("rooms-only", "missing-workspace")) {
            for (String path : List.of("/me", "/work-orders", "/todos/summary", "/csrf")) {
                assertEquals(403, get(path, user).statusCode());
            }
            assertEquals(403, raw("POST", "/work-orders", "SESSION=" + user, reportBody(),
                "denied", token("student"), ORIGIN).statusCode());
        }
        assertEquals(0L, count("m3_work_order"));
        assertEquals(0L, count("m3_work_order_event"));
        assertEquals(200, get("/me", "student").statusCode());
    }

    @Test void csrfIsSessionBoundAndOriginChecked() throws Exception {
        String token = token("student");
        assertEquals(403, raw("POST", "/work-orders", "SESSION=student", reportBody(), "key", token, "https://evil.example").statusCode());
        assertEquals(403, raw("POST", "/work-orders", "SESSION=other", reportBody(), "key", token, ORIGIN).statusCode());
        clock.advance(Duration.ofMinutes(15));
        assertEquals(403, raw("POST", "/work-orders", "SESSION=student", reportBody(), "key", token, ORIGIN).statusCode());
        assertEquals(0L, count("m3_work_order"));
    }
    @Test void reportPersistsAndRetryIsIdempotent() throws Exception {
        JsonNode first = report("stable-key"); JsonNode replay = report("stable-key");
        assertEquals(first.path("id"), replay.path("id"));
        assertEquals("REPORTED", first.path("status").asText()); assertEquals(1L, count("m3_work_order"));
        assertEquals(1L, count("m3_work_order_event"));
        var changed = new LinkedHashMap<>(reportBody()); changed.put("description", "不同内容");
        assertEquals(409, post("/work-orders", "student", changed, "stable-key").statusCode());
    }
    @Test void simultaneousReportRetriesCreateOneOrder() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> report("concurrent")); var b = pool.submit(() -> report("concurrent"));
            assertEquals(a.get().path("id"), b.get().path("id")); assertEquals(1L, count("m3_work_order"));
        } finally { pool.shutdownNow(); }
    }
    @Test void reportRejectsUnknownFieldsEmptyTextMissingKeyAndOutOfScopeRoom() throws Exception {
        var forged = new LinkedHashMap<>(reportBody()); forged.put("reporterId", 999);
        assertEquals(400, post("/work-orders", "student", forged, "forged").statusCode());
        var empty = new LinkedHashMap<>(reportBody()); empty.put("title", "   ");
        assertEquals(400, post("/work-orders", "student", empty, "empty").statusCode());
        assertEquals(400, post("/work-orders", "student", reportBody(), null).statusCode());
        assertEquals(400, post("/work-orders", "other-dept", reportBody(), "dept").statusCode());
        assertEquals(0L, count("m3_work_order"));
    }
    @Test void ownershipAndStaffRoomScopesAreEnforced() throws Exception {
        JsonNode order = report("visibility"); String id = order.path("id").asText();
        assertEquals(404, get("/work-orders/" + id, "other").statusCode());
        assertEquals(0, node(get("/work-orders", "other")).size());
        assertEquals(1, node(get("/work-orders", "dispatcher")).size());
        assertEquals(1, node(get("/work-orders", "tech")).size());
        assertEquals(403, action(id, "assign", "student", assignment(1, "tech")).statusCode());
        TestDatabase.ADMIN.update("DELETE FROM m3_staff_scope WHERE username='dispatcher'");
        assertEquals(403, action(id, "assign", "dispatcher", assignment(1, "tech")).statusCode());
    }
    @Test void dispatcherMustChooseAnAuthorizedTechnician() throws Exception {
        String id = report("assign").path("id").asText();
        assertEquals(400, action(id, "assign", "dispatcher", assignment(1, "student")).statusCode());
        JsonNode assigned = assigned(id, 1);
        assertEquals("tech", assigned.path("assignedUsername").asText());
        assertEquals("2026-10-26T20:00:00Z", Instant.parse(assigned.path("startDeadline").asText()).toString());
        assertEquals(409, action(id, "assign", "dispatcher", assignment(1, "tech")).statusCode());
        clock.advance(Duration.ofHours(1)); JsonNode again = assigned(id, 2);
        assertEquals(assigned.path("startDeadline"), again.path("startDeadline"));
    }
    @Test void openingRepairRequiresAssignmentAndDoesNotCallM1() throws Exception {
        String id = report("start").path("id").asText();
        assigned(id, 1);
        assertEquals(403, action(id, "start", "dispatcher", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(200, action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
        assertEquals("IN_REPAIR", order(id).path("status").asText());
        assertEquals("2026-10-27T12:00:00Z", Instant.parse(order(id).path("repairDeadline").asText()).toString());
        assertEquals(0L, count("m3_resource_task"));
        assertEquals(0, worker.runBatch());
        assertEquals(0, applies.get());
    }
    @Test void concurrentStartRecordsOneStartWithoutResourceCommands() throws Exception {
        String id = report("start-race").path("id").asText(); assigned(id, 1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
            var b = pool.submit(() -> action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
            assertEquals(Set.of(200, 409), Set.of(a.get(), b.get())); assertEquals(0L, count("m3_resource_task"));
            assertEquals(1L, db.queryForObject("SELECT count(*) FROM m3_work_order_event WHERE event_type='REPAIR_STARTED'", Long.class));
        } finally { pool.shutdownNow(); }
    }
    @Test void startCannotBeCancelledOrSubmittedUntilSynchronized() throws Exception {
        String id = starting();
        assertEquals(409, action(id, "cancel", "student", Map.of("expectedVersion", 3)).statusCode());
        assertEquals(409, action(id, "submit", "tech", Map.of("expectedVersion", 3)).statusCode());
        assertEquals(409, action(id, "repair-notes", "tech", Map.of("expectedVersion", 3, "note", "尚未下架")).statusCode());
    }
    @Test void concurrentWorkersConfirmAResourceCommandOnlyOnce() throws Exception {
        String id = starting();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(worker::runBatch); var second = pool.submit(worker::runBatch);
            assertEquals(1, first.get() + second.get());
            assertEquals("IN_REPAIR", order(id).path("status").asText());
            assertEquals(1, applies.get());
            assertEquals(1L, db.queryForObject("SELECT count(*) FROM m3_work_order_event WHERE event_type='REPAIR_STARTED'", Long.class));
        } finally { pool.shutdownNow(); }
    }
    @Test void revokingTechnicianScopeTakesEffectBeforeTheNextMutation() throws Exception {
        String id = report("revoke").path("id").asText(); assigned(id, 1);
        TestDatabase.ADMIN.update("DELETE FROM m3_staff_scope WHERE username='tech'");
        assertEquals(403, action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(0L, count("m3_resource_task"));
    }
    @Test void cancelledOrderCannotStartOrAffectM1() throws Exception {
        String id = report("cancel").path("id").asText(); assigned(id, 1);
        assertEquals(403, action(id, "cancel", "dispatcher", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(200, action(id, "cancel", "student", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(409, action(id, "start", "tech", Map.of("expectedVersion", 3)).statusCode());
        assertEquals(0L, count("m3_resource_task"));
    }
    @Test void repairsAreAuditedAndCompletionRequiresARepairRecord() throws Exception {
        String id = starting(); worker.runBatch();
        assertEquals(409, action(id, "submit", "tech", Map.of("expectedVersion", 4)).statusCode());
        assertEquals(200, action(id, "repair-notes", "tech", Map.of("expectedVersion", 4, "note", "更换合成测试灯具并测试")).statusCode());
        assertEquals(200, action(id, "submit", "tech", Map.of("expectedVersion", 5)).statusCode());
        assertEquals("WAITING_ACCEPTANCE", order(id).path("status").asText());
        assertEquals(6L, count("m3_work_order_event"));
        assertEquals("ACTIVE", blocks.get(id).path("state").asText());
    }
    @Test void acceptancePassesAndClosesOnlyAfterM1Acknowledgment() throws Exception {
        String id = waitingAcceptance();
        var response = action(id, "acceptance", "student",
            Map.of("expectedVersion", 6, "passed", true, "rating", 5, "evaluation", "合成验收通过"));
        assertEquals(200, response.statusCode(), response.body());
        var accepted = node(response);
        assertEquals("RESTORING", accepted.path("status").asText());
        assertTrue(accepted.path("acceptancePassed").asBoolean());
        assertEquals(5, accepted.path("rating").asInt());
        assertEquals("合成验收通过", accepted.path("evaluation").asText());
        assertEquals(2L, count("m3_resource_task"));
        assertEquals("ACTIVE", blocks.get(id).path("state").asText());
        worker.runBatch();
        assertEquals("CLOSED", order(id).path("status").asText());
        assertEquals("RELEASED", blocks.get(id).path("state").asText());
        assertEquals(1L, count("m3_notification"));
    }
    @Test void acceptanceRejectionReturnsToRepairAndKeepsTheResourceBlocked() throws Exception {
        String id = waitingAcceptance();
        var response = action(id, "acceptance", "student",
            Map.of("expectedVersion", 6, "passed", false, "evaluation", "合成复测仍有异响"));
        assertEquals(200, response.statusCode(), response.body());
        var rejected = node(response);
        assertEquals("IN_REPAIR", rejected.path("status").asText());
        assertFalse(rejected.path("acceptancePassed").asBoolean());
        assertEquals("ACTIVE", blocks.get(id).path("state").asText());
        assertEquals(1L, count("m3_resource_task"));
        assertEquals("2026-10-27T12:00:00Z", Instant.parse(rejected.path("repairDeadline").asText()).toString());
        assertEquals(200, action(id, "repair-notes", "tech",
            Map.of("expectedVersion", 7, "note", "合成二次处理")).statusCode());
        assertEquals(200, action(id, "submit", "tech", Map.of("expectedVersion", 8)).statusCode());
        assertEquals("WAITING_ACCEPTANCE", order(id).path("status").asText());
    }
    @Test void acceptanceRequiresTheReporterCurrentVersionAndConsistentEvaluation() throws Exception {
        String id = waitingAcceptance();
        assertEquals(403, action(id, "acceptance", "tech",
            Map.of("expectedVersion", 6, "passed", true, "rating", 5)).statusCode());
        assertEquals(409, action(id, "acceptance", "student",
            Map.of("expectedVersion", 5, "passed", true, "rating", 5)).statusCode());
        assertEquals(400, action(id, "acceptance", "student",
            Map.of("expectedVersion", 6, "passed", true)).statusCode());
        assertEquals(400, action(id, "acceptance", "student",
            Map.of("expectedVersion", 6, "passed", false, "evaluation", "   ")).statusCode());
        assertEquals(400, action(id, "acceptance", "student",
            Map.of("expectedVersion", 6, "passed", false, "rating", 4, "evaluation", "原因")).statusCode());
        assertEquals("WAITING_ACCEPTANCE", order(id).path("status").asText());
        assertEquals(1L, count("m3_resource_task"));
    }
    @Test void dispatcherAcceptsFirstAndRatesLaterWithoutBlockingTheResult() throws Exception {
        String id = submittedOrder();
        assertEquals(403, action(id, "acceptance", "student",
            Map.of("expectedVersion", 5, "passed", true)).statusCode());
        assertEquals(403, action(id, "acceptance", "tech",
            Map.of("expectedVersion", 5, "passed", true)).statusCode());
        TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope VALUES ('peer-dispatcher','DISPATCHER',?)", room);
        assertEquals(403, action(id, "acceptance", "peer-dispatcher",
            Map.of("expectedVersion", 5, "passed", true)).statusCode());
        assertEquals(409, action(id, "acceptance", "dispatcher",
            Map.of("expectedVersion", 4, "passed", true)).statusCode());
        assertEquals(400, action(id, "acceptance", "dispatcher",
            Map.of("expectedVersion", 5, "passed", true, "rating", 5)).statusCode());
        assertEquals(409, action(id, "rating", "dispatcher",
            Map.of("expectedVersion", 5, "rating", 4)).statusCode());
        var passed = action(id, "acceptance", "dispatcher", Map.of("expectedVersion", 5, "passed", true));
        assertEquals(200, passed.statusCode(), passed.body());
        assertEquals("CLOSED", node(passed).path("status").asText());
        assertTrue(node(passed).path("acceptancePassed").asBoolean());
        assertTrue(node(passed).path("rating").isNull());
        assertEquals(7, node(passed).path("version").asInt());
        var rated = action(id, "rating", "dispatcher", Map.of("expectedVersion", 7, "rating", 4));
        assertEquals(200, rated.statusCode(), rated.body());
        assertEquals(4, node(rated).path("rating").asInt());
        assertEquals(8, node(rated).path("version").asInt());
        assertEquals(2L, db.queryForObject("SELECT rating_by FROM m3_work_order WHERE id=?",
            Long.class, UUID.fromString(id)));
        var replay = action(id, "rating", "dispatcher", Map.of("expectedVersion", 6, "rating", 4));
        assertEquals(200, replay.statusCode());
        assertEquals(8, node(replay).path("version").asInt());
        assertEquals(409, action(id, "rating", "dispatcher",
            Map.of("expectedVersion", 8, "rating", 5)).statusCode());
        assertEquals(1L, count("m3_notification"));
        assertEquals(1L, db.queryForObject("""
            SELECT count(*) FROM m3_bell_notification WHERE type='M3_ACCEPTANCE_PENDING' AND recipient_username='dispatcher'
            """, Long.class));
    }
    @Test void rejectionNeedsAReasonAndKeepsTheSameDispatcherAndAssignee() throws Exception {
        String id = submittedOrder();
        assertEquals(400, action(id, "acceptance", "dispatcher",
            Map.of("expectedVersion", 5, "passed", false)).statusCode());
        assertEquals(400, action(id, "acceptance", "dispatcher",
            Map.of("expectedVersion", 5, "passed", false, "rating", 3, "evaluation", "仍黑屏")).statusCode());
        var rejected = action(id, "acceptance", "dispatcher",
            Map.of("expectedVersion", 5, "passed", false, "evaluation", "投影仍黑屏"));
        assertEquals(200, rejected.statusCode(), rejected.body());
        assertEquals("IN_REPAIR", node(rejected).path("status").asText());
        assertEquals("dispatcher", node(rejected).path("dispatcherUsername").asText());
        assertEquals("tech", node(rejected).path("assignedUsername").asText());
        assertEquals("2026-10-27T12:00:00Z", Instant.parse(node(rejected).path("repairDeadline").asText()).toString());
        assertEquals(409, action(id, "rating", "dispatcher",
            Map.of("expectedVersion", 6, "rating", 3)).statusCode());
        assertEquals(200, action(id, "repair-notes", "tech",
            Map.of("expectedVersion", 6, "note", "二次更换投影灯泡")).statusCode());
        assertEquals(200, action(id, "submit", "tech", Map.of("expectedVersion", 7)).statusCode());
        assertEquals(1, node(get("/work-orders?awaitingMyAcceptance=true", "dispatcher")).size());
        var passed = action(id, "acceptance", "dispatcher", Map.of("expectedVersion", 8, "passed", true));
        assertEquals(200, passed.statusCode(), passed.body());
        assertEquals("CLOSED", node(passed).path("status").asText());
        assertEquals(1L, db.queryForObject("""
            SELECT count(*) FROM m3_bell_notification WHERE type='M3_ACCEPTANCE_REJECTED' AND recipient_username='tech'
            """, Long.class));
    }
    @Test void workOrderEventsReachThePublicInboxOncePerRecipientAndReplaySafely() throws Exception {
        token("dispatcher"); token("tech");
        String id = report("bell").path("id").asText();
        assertEquals(3L, count("m3_bell_notification"));
        assertEquals(3, bell.deliverPending(10));
        assertEquals(3, delivered.size());
        assertEquals(0, bell.deliverPending(10));
        assertEquals(3, delivered.size());
        assertEquals(Set.of("M3_REPAIR_SUBMITTED", "M3_DISPATCH_PENDING"),
            new HashSet<>(delivered.stream().map(node -> node.path("type").asText()).toList()));
        assigned(id, 1);
        action(id, "start", "tech", Map.of("expectedVersion", 2));
        action(id, "repair-notes", "tech", Map.of("expectedVersion", 3, "note", "更换合成灯具"));
        action(id, "submit", "tech", Map.of("expectedVersion", 4));
        assertEquals(8L, count("m3_bell_notification"));
        assertEquals(5, bell.deliverPending(20));
        var acknowledgement = delivered.stream()
            .filter(node -> node.path("type").asText().equals("M3_ACCEPTANCE_PENDING")).findFirst().orElseThrow();
        assertEquals("/app/m3/orders/" + id, acknowledgement.path("targetPath").asText());
        assertEquals(id, acknowledgement.path("objectId").asText());
        assertEquals(2, acknowledgement.path("recipientId").asInt());
    }
    @Test void unresolvedRecipientStaysPendingUntilATrustedMappingExists() throws Exception {
        TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope VALUES ('lonely-dispatch','DISPATCHER',?)", room);
        report("bell-unresolved");
        assertEquals(1L, db.queryForObject("""
            SELECT count(*) FROM m3_bell_notification WHERE recipient_username='lonely-dispatch' AND recipient_id IS NULL
            """, Long.class));
        assertEquals(1, bell.deliverPending(10));
        assertEquals("PENDING", db.queryForObject("""
            SELECT state FROM m3_bell_notification WHERE recipient_username='lonely-dispatch'
            """, String.class));
        TestDatabase.ADMIN.update("""
            INSERT INTO m3_identity_link(username,user_id,linked_at,source) VALUES ('lonely-dispatch',9,now(),'ADMIN')
            """);
        clock.advance(Duration.ofMinutes(2));
        assertEquals(1, bell.deliverPending(10));
        assertEquals("SENT", db.queryForObject("""
            SELECT state FROM m3_bell_notification WHERE recipient_username='lonely-dispatch'
            """, String.class));
    }
    @Test void inboxDeliveryRetriesAnUnavailableServiceAndNeverClaimsSuccess() throws Exception {
        dStatus.set(503);
        report("bell-retry");
        assertEquals(1, bell.deliverPending(10));
        assertEquals(0, delivered.size());
        assertEquals("RETRY", db.queryForObject("""
            SELECT state FROM m3_bell_notification WHERE recipient_username='student'
            """, String.class));
        dStatus.set(202);
        clock.advance(Duration.ofMinutes(1));
        assertEquals(1, bell.deliverPending(10));
        assertEquals(1, delivered.size());
        assertEquals("SENT", db.queryForObject("""
            SELECT state FROM m3_bell_notification WHERE recipient_username='student'
            """, String.class));
    }
    @Test void todoSummaryCountsOnlyTheCallersOpenWork() throws Exception {
        assertEquals(0, node(get("/todos/summary", "student")).path("todoCount").asInt());
        String id = report("todo").path("id").asText();
        assertEquals(1, node(get("/todos/summary", "dispatcher")).path("todoCount").asInt());
        assertEquals(1, node(get("/todos/summary", "tech")).path("todoCount").asInt());
        assigned(id, 1);
        assertEquals(1, node(get("/todos/summary", "tech")).path("todoCount").asInt());
        action(id, "start", "tech", Map.of("expectedVersion", 2));
        action(id, "repair-notes", "tech", Map.of("expectedVersion", 3, "note", "维修记录"));
        action(id, "submit", "tech", Map.of("expectedVersion", 4));
        assertEquals(0, node(get("/todos/summary", "tech")).path("todoCount").asInt());
        assertEquals(1, node(get("/todos/summary", "dispatcher")).path("todoCount").asInt());
        action(id, "acceptance", "dispatcher", Map.of("expectedVersion", 5, "passed", true));
        assertEquals(0, node(get("/todos/summary", "dispatcher")).path("todoCount").asInt());
    }
    @Test void todoSummaryKeepsAStartingRepairVisibleToTheAssignee() throws Exception {
        starting();
        assertEquals(1, node(get("/todos/summary", "tech")).path("todoCount").asInt());
    }
    @Test void startOverdueEscalationIsRecordedOnceAndNeverAutoAccepts() throws Exception {        String id = report("escalate-start").path("id").asText(); assigned(id, 1);
        clock.advance(Duration.ofHours(8));
        assertEquals(1, escalation.escalateOverdue(clock.instant()));
        assertEquals(0, escalation.escalateOverdue(clock.instant()));
        var order = order(id);
        assertEquals("ASSIGNED", order.path("status").asText());
        assertEquals(1, order.path("escalationLevel").asInt());
        var row = db.queryForMap("SELECT stage,level,target_username,notification_id FROM m3_escalation WHERE work_order_id=?",
            UUID.fromString(id));
        assertEquals("START_OVERDUE", row.get("stage"));
        assertEquals(1, ((Number) row.get("level")).intValue());
        assertEquals("dispatcher", row.get("target_username"));
        assertNotNull(row.get("notification_id"));
        assertEquals(1L, count("m3_notification"));
        assertEquals(1L, db.queryForObject("""
            SELECT count(*) FROM m3_bell_notification WHERE type='M3_ESCALATION_START_OVERDUE' AND recipient_username='dispatcher'
            """, Long.class));
    }
    @Test void repairOverdueEscalationUsesLevelTwoWithoutSubmittingAcceptance() throws Exception {
        String id = starting();
        worker.runBatch();
        assertEquals("IN_REPAIR", order(id).path("status").asText());
        clock.advance(Duration.ofHours(24));
        assertEquals(1, escalation.escalateOverdue(clock.instant()));
        assertEquals(0, escalation.escalateOverdue(clock.instant()));
        assertEquals("IN_REPAIR", order(id).path("status").asText());
        assertEquals(2, order(id).path("escalationLevel").asInt());
        var row = db.queryForMap("SELECT stage,level,notification_id FROM m3_escalation WHERE work_order_id=?",
            UUID.fromString(id));
        assertEquals("REPAIR_OVERDUE", row.get("stage"));
        assertEquals(2, ((Number) row.get("level")).intValue());
        assertNotNull(row.get("notification_id"));
    }
    @Test void stalledStartSynchronizationBecomesVisibleWithoutASecondResourceCommand() throws Exception {
        String id = starting();
        clock.advance(Duration.ofMinutes(10));
        assertEquals(1, escalation.escalateOverdue(clock.instant()));
        assertEquals(0, escalation.escalateOverdue(clock.instant()));
        assertEquals("STARTING_REPAIR", order(id).path("status").asText());
        assertEquals(1L, count("m3_resource_task"));
        var row = db.queryForMap("SELECT stage,target_username FROM m3_escalation WHERE work_order_id=?", UUID.fromString(id));
        assertEquals("SYNC_STALLED", row.get("stage"));
        assertEquals("dispatcher", row.get("target_username"));
    }
    @Test void notificationIntentNeedsTheSourceTokenDeduplicatesAndUsesOnlyTrustedContacts() throws Exception {
        TestDatabase.ADMIN.update("INSERT INTO m3_notification_contact(username,email,updated_at) VALUES ('student','student@example.test',?)",
            orders.now());
        var body = new LinkedHashMap<String, Object>();
        body.put("eventKey", "M1-BOOKING-1"); body.put("type", "M1_BOOKING_REMINDER");
        body.put("recipientId", 1); body.put("recipientUsername", "student");
        body.put("subject", "合成预约提醒"); body.put("text", "仅用于自动化验证的通知内容");
        var first = internalPost("/internal/notifications", M1_NOTIFY_TOKEN, body);
        assertEquals(202, first.statusCode(), first.body());
        String notificationId = node(first).path("id").asText();
        var replay = internalPost("/internal/notifications", M1_NOTIFY_TOKEN, body);
        assertEquals(202, replay.statusCode());
        assertEquals(notificationId, node(replay).path("id").asText());
        assertEquals(1L, count("m3_notification"));
        assertEquals(403, internalPost("/internal/notifications", "wrong", body).statusCode());
        var changed = new LinkedHashMap<>(body); changed.put("text", "不同内容");
        assertEquals(409, internalPost("/internal/notifications", M1_NOTIFY_TOKEN, changed).statusCode());
        var forged = new LinkedHashMap<>(body); forged.put("email", "attacker@example.test");
        assertEquals(400, internalPost("/internal/notifications", M2_NOTIFY_TOKEN, forged).statusCode());
        assertEquals(1, notifications.deliverPending(10));
        assertEquals(1, transport.attempts.get());
        assertEquals("SENT", db.queryForObject("SELECT state FROM m3_notification WHERE id=?", String.class, UUID.fromString(notificationId)));
        assertTrue(transport.sent.getFirst().startsWith("student@example.test|"));
    }
    @Test void missingTrustedAddressStaysVisibleAndCanBeRetriedAfterContactIsAdded() throws Exception {
        var body = new LinkedHashMap<String, Object>();
        body.put("eventKey", "M2-APPROVAL-1"); body.put("type", "M2_APPROVAL_RESULT");
        body.put("recipientId", 3); body.put("recipientUsername", "tech");
        body.put("subject", "合成审批结果"); body.put("text", "仅用于自动化验证");
        assertEquals(202, internalPost("/internal/notifications", M2_NOTIFY_TOKEN, body).statusCode());
        UUID id = db.queryForObject("SELECT id FROM m3_notification WHERE event_key='M2-APPROVAL-1'", UUID.class);
        assertEquals(0, notifications.deliverPending(10));
        assertEquals("MANUAL", db.queryForObject("SELECT state FROM m3_notification WHERE id=?", String.class, id));
        assertEquals("NO_TRUSTED_EMAIL", db.queryForObject("SELECT last_code FROM m3_notification WHERE id=?", String.class, id));
        TestDatabase.ADMIN.update("INSERT INTO m3_notification_contact(username,email,updated_at) VALUES ('tech','tech@example.test',?)",
            orders.now());
        notifications.retry(id, "M2");
        assertEquals(1, notifications.deliverPending(10));
        assertEquals("SENT", db.queryForObject("SELECT state FROM m3_notification WHERE id=?", String.class, id));
        assertEquals("tech@example.test", transport.sent.getFirst().split("\\|")[0]);
    }
    @Test void smtpFailureRetriesWithBackoffAndThenSucceeds() throws Exception {
        TestDatabase.ADMIN.update("INSERT INTO m3_notification_contact(username,email,updated_at) VALUES ('student','student@example.test',?)",
            orders.now());
        var body = new LinkedHashMap<String, Object>();
        body.put("eventKey", "M1-BOOKING-2"); body.put("type", "M1_BOOKING_CHANGED");
        body.put("recipientId", 1); body.put("recipientUsername", "student");
        body.put("subject", "合成预约变化"); body.put("text", "仅用于自动化验证");
        assertEquals(202, internalPost("/internal/notifications", M1_NOTIFY_TOKEN, body).statusCode());
        transport.remainingFailures.set(1);
        assertEquals(1, notifications.deliverPending(10));
        assertEquals("RETRY", db.queryForObject("SELECT state FROM m3_notification WHERE event_key='M1-BOOKING-2'", String.class));
        clock.advance(Duration.ofSeconds(3));
        assertEquals(1, notifications.deliverPending(10));
        assertEquals("SENT", db.queryForObject("SELECT state FROM m3_notification WHERE event_key='M1-BOOKING-2'", String.class));
        assertEquals(2, transport.attempts.get());
    }
    @Test void notificationRetryExhaustionBecomesManual() throws Exception {
        TestDatabase.ADMIN.update("INSERT INTO m3_notification_contact(username,email,updated_at) VALUES ('student','student@example.test',?)",
            orders.now());
        var body = new LinkedHashMap<String, Object>();
        body.put("eventKey", "M1-BOOKING-3"); body.put("type", "M1_BOOKING_REMINDER");
        body.put("recipientId", 1); body.put("recipientUsername", "student");
        body.put("subject", "合成预约提醒"); body.put("text", "仅用于自动化验证");
        assertEquals(202, internalPost("/internal/notifications", M1_NOTIFY_TOKEN, body).statusCode());
        transport.remainingFailures.set(10);
        assertEquals(1, notifications.deliverPending(10));
        assertEquals("RETRY", db.queryForObject("SELECT state FROM m3_notification WHERE event_key='M1-BOOKING-3'", String.class));
        clock.advance(Duration.ofSeconds(3));
        assertEquals(1, notifications.deliverPending(10));
        clock.advance(Duration.ofSeconds(5));
        assertEquals(1, notifications.deliverPending(10));
        assertEquals("MANUAL", db.queryForObject("SELECT state FROM m3_notification WHERE event_key='M1-BOOKING-3'", String.class));
        assertEquals(3, transport.attempts.get());
    }
    @Test void acceptanceHandoffCreatesReleaseAndClosesOnlyAfterAcknowledgment() throws Exception {
        String id = waitingAcceptance(); persistAcceptance(id);
        var actor = new Actor(1, "student", "合成学生", "CS");
        var restoring = orders.requestRestorationAfterAcceptance(UUID.fromString(id), actor);
        assertEquals("RESTORING", restoring.status()); assertEquals(2L, restoring.resourceVersion());
        assertEquals("RESTORING", orders.requestRestorationAfterAcceptance(UUID.fromString(id), actor).status());
        assertEquals(2L, count("m3_resource_task"));
        worker.runBatch(); assertEquals("CLOSED", order(id).path("status").asText());
        assertEquals("RELEASED", blocks.get(id).path("state").asText());
    }
    @Test void twoOrdersInSameRoomHaveIndependentSourceIds() throws Exception {
        String first = waitingAcceptance(); String second = starting(); worker.runBatch();
        persistAcceptance(first); orders.requestRestorationAfterAcceptance(UUID.fromString(first), new Actor(1, "student", "合成学生", "CS")); worker.runBatch();
        assertEquals("RELEASED", blocks.get(first).path("state").asText());
        assertEquals("ACTIVE", blocks.get(second).path("state").asText());
    }
    @Test void networkFailureRetriesAndUnknownResultUsesTheIdenticalPayload() throws Exception {
        String id = starting(); loseReply.set(true); worker.runBatch();
        assertEquals("STARTING_REPAIR", order(id).path("status").asText()); assertEquals(1, applies.get());
        assertEquals("RETRY", db.queryForObject("SELECT state FROM m3_resource_task", String.class));
        loseReply.set(false); clock.advance(Duration.ofSeconds(3)); worker.runBatch();
        assertEquals("IN_REPAIR", order(id).path("status").asText()); assertEquals(1, applies.get());
    }
    @Test void badReceiptCannotAdvanceLocalState() throws Exception {
        String id = starting(); invalidReceipt.set(true); worker.runBatch();
        assertEquals("STARTING_REPAIR", order(id).path("status").asText());
        assertEquals("RETRY", db.queryForObject("SELECT state FROM m3_resource_task", String.class));
    }
    @Test void businessConflictRequiresManualRetryWithoutChangingSourceVersion() throws Exception {
        String id = starting(); m1Status.set(409); worker.runBatch();
        assertEquals("MANUAL", db.queryForObject("SELECT state FROM m3_resource_task", String.class));
        assertEquals(403, action(id, "sync/retry", "student", Map.of()).statusCode());
        m1Status.set(200); assertEquals(200, action(id, "sync/retry", "dispatcher", Map.of()).statusCode());
        worker.runBatch(); assertEquals("IN_REPAIR", order(id).path("status").asText());
        assertEquals(1L, count("m3_resource_task"));
    }
    @Test void retryExhaustionIsVisibleAndAWorkerCrashLeaseIsRecovered() throws Exception {
        String id = starting();
        db.update("UPDATE m3_resource_task SET state='PROCESSING',attempts=1,lease_until=?,claim_token=?", orders.now().minusSeconds(1), UUID.randomUUID());
        m1Status.set(503); worker.runBatch(); clock.advance(Duration.ofSeconds(10)); worker.runBatch();
        assertEquals("MANUAL", db.queryForObject("SELECT state FROM m3_resource_task", String.class));
        assertEquals(3, db.queryForObject("SELECT attempts FROM m3_resource_task", Integer.class));
        assertEquals("STARTING_REPAIR", order(id).path("status").asText());
    }
    @Test void restrictedApplicationAccountCannotWriteOtherGroupsOrAlterSchema() {
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("UPDATE m1_room SET name='forbidden' WHERE room_code=?", room));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.queryForList("SELECT password_hash FROM iam_user"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.execute("CREATE TABLE forbidden_m3_ddl(id int)"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("DELETE FROM m3_work_order_event"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("INSERT INTO m3_staff_scope VALUES ('student','MANAGER','*')"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update(
            "INSERT INTO m3_notification_contact(username,email,updated_at) VALUES ('student','student@example.test',now())"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("DELETE FROM m3_notification"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> db.update("DELETE FROM m3_escalation"));
    }
    @Test void malformedIdAndPaginationReturnSafeErrors() throws Exception {
        var response = get("/work-orders/not-a-uuid", "student"); assertEquals(400, response.statusCode());
        assertTrue(node(response).has("requestId")); assertFalse(response.body().contains("Exception"));
        assertEquals(400, get("/work-orders?limit=101", "student").statusCode());
    }
    @Test void frameworkErrorsAlsoUseSafeStructuredResponses() throws Exception {
        var missing = get("/technicians", "dispatcher");
        assertEquals(400, missing.statusCode()); assertTrue(node(missing).has("requestId"));
        var method = raw("DELETE", "/work-orders", "SESSION=student", null, null, token("student"), ORIGIN);
        assertEquals(405, method.statusCode()); assertEquals("METHOD_NOT_ALLOWED", node(method).path("code").asText());
        var absent = get("/unknown-endpoint", "student");
        assertEquals(404, absent.statusCode()); assertTrue(node(absent).has("requestId"));
    }

    @Test void reportStartsUnclassifiedAndOnlyActiveScopedBuildingsAreListed() throws Exception {
        TestDatabase.ADMIN.update("INSERT INTO m1_room(room_code,name,department_code,active) VALUES ('JB-test-disabled','停用','CS',false)");
        assertEquals("JA", node(get("/rooms", "student")).get(0).path("buildingCode").asText());
        assertFalse(get("/rooms", "student").body().contains("JB-test-disabled"));
        assertEquals(403, get("/rooms", "tech").statusCode());
        assertEquals(403, post("/work-orders", "dispatcher", reportBody(), "staff").statusCode());
        var forged = new LinkedHashMap<>(reportBody());
        forged.put("priority", "URGENT");
        assertEquals(400, post("/work-orders", "student", forged, "forged-priority").statusCode());
        assertTrue(report("real-report").path("priority").isNull());
    }

    @Test void technicianCanDispatchExternalRepairAndOnlySelectedManagerCanRecordIt() throws Exception {
        String id = report("external").path("id").asText();
        assertEquals(200, get("/assignees?roomCode=" + room, "tech").statusCode());
        TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope VALUES ('other','MANAGER',?),('manager','MANAGER',?)", room, room);
        var external = Map.of("expectedVersion", 1, "priority", "URGENT", "assignmentType", "EXTERNAL",
            "assignedUsername", "manager", "externalProvider", "  合成厂家  ");
        var result = action(id, "assign", "tech", external);
        assertEquals(200, result.statusCode(), result.body());
        assertEquals("合成厂家", node(result).path("externalProvider").asText());
        assertEquals("tech", node(result).path("dispatcherUsername").asText());
        assertEquals("URGENT", node(result).path("priority").asText());
        assertFalse(node(result).path("priorityDecidedAt").isNull());
        assertEquals(403, action(id, "start", "other", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(403, action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(200, action(id, "start", "manager", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(200, action(id, "repair-notes", "manager", Map.of("expectedVersion", 3, "note", "更换灯泡")).statusCode());
        assertEquals(200, action(id, "submit", "manager", Map.of("expectedVersion", 4)).statusCode());
        assertEquals(1, node(get("/work-orders?awaitingMyAcceptance=true", "tech")).size());
        assertEquals(0, node(get("/work-orders?awaitingMyAcceptance=true", "manager")).size());
        assertEquals(0, node(get("/work-orders?awaitingMyAcceptance=true", "student")).size());
        assertEquals(403, action(id, "acceptance", "student", Map.of("expectedVersion", 5, "passed", true)).statusCode());
        assertEquals("tech", db.queryForObject("""
            SELECT metadata->>'dispatcherUsername' FROM m3_work_order_event WHERE event_type='REPAIR_SUBMITTED'
            """, String.class));
        assertEquals(0L, count("m3_resource_task"));
    }

    @Test void reassignRecordsTheLatestDispatcherAndKeepsThePreviousAssignedAccount() throws Exception {
        String id = report("reassign-actor").path("id").asText();
        assigned(id, 1);
        TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope VALUES ('manager','MANAGER',?)", room);
        var result = action(id, "assign", "manager", assignment(2, "tech"));
        assertEquals(200, result.statusCode(), result.body());
        assertEquals(5L, node(result).path("dispatcherId").asLong());
        assertEquals(2L, db.queryForObject("""
            SELECT count(*) FROM m3_work_order_event WHERE event_type='ASSIGNED'
            """, Long.class));
        assertEquals("tech", db.queryForObject("""
            SELECT metadata->>'previousAssignedUsername' FROM m3_work_order_event
            WHERE event_type='ASSIGNED' ORDER BY id DESC LIMIT 1
            """, String.class));
    }

    @Test void advisoryAndReplayExposeOnlyPublicDataAndKeepOtherOpenFaults() throws Exception {
        var first = report("advisory-one");
        report("advisory-one");
        var second = report("advisory-two");
        String path = "/fault-advisories?roomCode=" + room;
        JsonNode hints = node(get(path, "other"));
        assertEquals(2, hints.size());
        assertEquals(Set.of("roomCode", "faultSummary", "reportedAt"),
            new HashSet<>(hints.get(0).properties().stream().map(Map.Entry::getKey).toList()));
        assertEquals(0, node(get(path, "other-dept")).size());
        String feed = "/internal/fault-report-events";
        assertEquals(403, get(feed, "student").statusCode());
        JsonNode one = node(internalGet(feed + "?limit=1", M1_NOTIFY_TOKEN));
        JsonNode replay = node(internalGet(feed + "?limit=1", M2_NOTIFY_TOKEN));
        assertEquals(one, replay);
        assertEquals(1, one.path("events").size());
        assertEquals(1, node(internalGet(feed + "?after=" + one.path("nextCursor").asLong(), M1_NOTIFY_TOKEN)).path("events").size());
        assertEquals(200, action(first.path("id").asText(), "cancel", "student", Map.of("expectedVersion", 1)).statusCode());
        assertEquals(1, node(get(path, "other")).size());
        UUID secondId = UUID.fromString(second.path("id").asText());
        assigned(secondId.toString(), 1);
        action(secondId.toString(), "start", "tech", Map.of("expectedVersion", 2));
        action(secondId.toString(), "repair-notes", "tech", Map.of("expectedVersion", 3, "note", "实际修复"));
        action(secondId.toString(), "submit", "tech", Map.of("expectedVersion", 4));
        // Simulate member 6's trusted persistence; exercise the shared close primitive separately.
        TestDatabase.ADMIN.update("UPDATE m3_work_order SET acceptance_passed=true, accepted_by=2, accepted_at=now() WHERE id=?", secondId);
        assertEquals("CLOSED", orders.requestRestorationAfterAcceptance(secondId,
            new Actor(2, "dispatcher", "合成派单人", "CS")).status());
        assertEquals(0, node(get(path, "other")).size());
        assertEquals(0L, count("m3_resource_task"));
        assertEquals(2L, count("m3_fault_report_event"));
    }

    @Test void migrationUpgradesExistingV015OrdersWithoutInventingADispatcherOrLosingTheSource() throws Exception {
        String name = "m3_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        TestDatabase.ADMIN.execute("CREATE DATABASE " + name);
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
            TestDatabase.PG.getJdbcUrl("postgres", name), "postgres", "");
        var legacy = new JdbcTemplate(source);
        String location = "filesystem:" + java.nio.file.Path.of("../../database/migrations").toAbsolutePath().normalize();
        var oldFlyway = org.flywaydb.core.Flyway.configure().dataSource(source).locations(location)
            .target("15").cleanDisabled(true).load();
        oldFlyway.migrate();
        UUID oldId = UUID.randomUUID();
        legacy.update("""
            INSERT INTO m3_work_order(id, reporter_id, reporter_username, request_key, room_code, title, description,
              priority, status, assigned_username, resource_version, block_starts_at, created_at, updated_at)
            VALUES (?,1,'student','legacy','JA101','历史故障','历史描述','URGENT','IN_REPAIR','tech',1,now(),now(),now())
            """, oldId);
        // Check the M3 upgrade in isolation, then verify the same legacy order on the latest shared schema.
        var m3Upgrade = org.flywaydb.core.Flyway.configure().dataSource(source).locations(location)
            .target("16").cleanDisabled(true).load();
        assertEquals(1, m3Upgrade.migrate().migrationsExecuted);
        var currentFlyway = org.flywaydb.core.Flyway.configure().dataSource(source).locations(location)
            .cleanDisabled(true).load();
        assertTrue(currentFlyway.migrate().migrationsExecuted >= 1);
        currentFlyway.validate();
        assertEquals(0, currentFlyway.migrate().migrationsExecuted);
        var row = legacy.queryForMap("SELECT * FROM m3_work_order WHERE id=?", oldId);
        assertEquals("IN_REPAIR", row.get("status"));
        assertEquals("URGENT", row.get("priority"));
        assertEquals(1L, row.get("resource_version"));
        assertNull(row.get("dispatcher_id"));
        assertNull(row.get("public_fault_summary"));
        assertNull(row.get("rating_by"));
        assertNull(row.get("rated_at"));
        assertEquals(0L, legacy.queryForObject("SELECT count(*) FROM m3_fault_report_event", Long.class));
    }

    HttpResponse<String> internalGet(String path, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/m3" + path))
            .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + bearer).GET().build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    long count(String table) { return db.queryForObject("SELECT count(*) FROM " + table, Long.class); }
    Map<String, Object> reportBody() { return Map.of("roomCode", room, "title", "合成故障", "description", "仅用于自动化验证"); }
    JsonNode report(String key) throws Exception { var res = post("/work-orders", "student", reportBody(), key); assertEquals(200, res.statusCode(), res.body()); return node(res); }
    JsonNode assigned(String id, long version) throws Exception {
        var res = action(id, "assign", "dispatcher", assignment(version, "tech")); assertEquals(200, res.statusCode(), res.body()); return node(res);
    }
    Map<String, Object> assignment(long version, String username) {
        return Map.of("expectedVersion", version, "priority", "NORMAL", "assignmentType", "INTERNAL",
            "assignedUsername", username);
    }
    String starting() throws Exception {
        String id = report(UUID.randomUUID().toString()).path("id").asText();
        assigned(id, 1);
        UUID uuid = UUID.fromString(id);
        // Simulate data persisted by V010 before this deployment. The new API cannot enqueue ACTIVE.
        TestDatabase.ADMIN.update("""
            UPDATE m3_work_order SET status='STARTING_REPAIR', dispatcher_id=NULL, dispatcher_username=NULL,
              priority_decided_at=NULL, assignment_type=NULL, resource_version=1, block_starts_at=?, version=3
            WHERE id=?
            """, orders.now(), uuid);
        TestDatabase.ADMIN.update("""
            INSERT INTO m3_resource_task(id,work_order_id,source_version,room_code,desired_state,starts_at,reason,state,available_at,created_at)
            VALUES (?, ?, 1, ?, 'ACTIVE', ?, ?, 'PENDING', ?, ?)
            """, UUID.randomUUID(), uuid, room, orders.now(), "工单 " + uuid + " 维修下架", orders.now(), orders.now());
        orders.event(uuid, "REPAIR_REQUESTED", "tech", "历史维修下架请求");
        return id;
    }
    /** A 2026-12-08 style order: dispatched by a real account, repaired and submitted (version 5). */
    String submittedOrder() throws Exception {
        String id = report(UUID.randomUUID().toString()).path("id").asText();
        assigned(id, 1);
        assertEquals(200, action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(200, action(id, "repair-notes", "tech", Map.of("expectedVersion", 3, "note", "完成维修")).statusCode());
        var submitted = action(id, "submit", "tech", Map.of("expectedVersion", 4));
        assertEquals(200, submitted.statusCode(), submitted.body());
        assertEquals("WAITING_ACCEPTANCE", node(submitted).path("status").asText());
        return id;
    }
    String waitingAcceptance() throws Exception {        String id = starting(); worker.runBatch();
        assertEquals(200, action(id, "repair-notes", "tech", Map.of("expectedVersion", 4, "note", "完成合成维修")).statusCode());
        assertEquals(200, action(id, "submit", "tech", Map.of("expectedVersion", 5)).statusCode()); return id;
    }
    void persistAcceptance(String id) {
        // Trusted fixture stands in for member 6's transaction; there is no bypass HTTP API.
        TestDatabase.ADMIN.update("UPDATE m3_work_order SET acceptance_passed=true,accepted_by=1,accepted_at=?,rating=5,rating_by=1,rated_at=?,evaluation='合成验收评价' WHERE id=?",
            orders.now(), orders.now(), UUID.fromString(id));
    }
    JsonNode order(String id) throws Exception { return node(get("/work-orders/" + id, "student")).path("order"); }
    JsonNode node(HttpResponse<String> response) throws IOException { return JSON.readTree(response.body()); }
    HttpResponse<String> get(String path, String user) throws Exception { return raw("GET", path, "SESSION=" + user, null, null, null, null); }
    HttpResponse<String> post(String path, String user, Object body, String key) throws Exception { return raw("POST", path, "SESSION=" + user, body, key, token(user), ORIGIN); }
    HttpResponse<String> internalPost(String path, String bearer, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/m3" + path)).timeout(Duration.ofSeconds(10))
            .header("Authorization", "Bearer " + bearer).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> action(String id, String action, String user, Object body) throws Exception { return post("/work-orders/" + id + "/" + action, user, body, null); }
    String token(String user) throws Exception { return node(get("/csrf", user)).path("token").asText(); }
    HttpResponse<String> raw(String method, String path, String cookie, Object body, String key, String csrf, String origin) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/m3" + path)).timeout(Duration.ofSeconds(10));
        if (cookie != null) request.header("Cookie", cookie);
        if (csrf != null) request.header("X-M3-CSRF", csrf);
        if (origin != null) request.header("Origin", origin);
        if (key != null) request.header("Idempotency-Key", key);
        request.header("Content-Type", "application/json").method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    static HttpServer identityServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/auth/me", exchange -> {
                String cookie = exchange.getRequestHeaders().getFirst("Cookie");
                String user = cookie == null ? "" : cookie.substring("SESSION=".length());
                long id = switch (user) { case "student" -> 1; case "dispatcher" -> 2; case "tech" -> 3; case "manager" -> 5; default -> 4; };
                var body = Map.of("id", id, "username", user, "displayName", "合成身份", "departmentCode", user.equals("other-dept") ? "OTHER" : "CS",
                    "permissions", switch (user) {
                        case "no-permission" -> List.of();
                        case "rooms-only" -> List.of("workspace:read");
                        case "missing-workspace" -> List.of("m3:access");
                        default -> List.of("workspace:read", "m3:access");
                    });
                byte[] bytes = JSON.writeValueAsBytes(body); exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(identityStatus.get(), bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
            }); server.start(); return server;
        } catch (IOException e) { throw new ExceptionInInitializerError(e); }
    }
    static HttpServer resourceServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/m1/internal/occupancy-blocks/M3/", exchange -> {
                String id = exchange.getRequestURI().getPath().substring(exchange.getRequestURI().getPath().lastIndexOf('/') + 1);
                JsonNode input = JSON.readTree(exchange.getRequestBody()); int status = m1Status.get();
                if (!"Bearer m3-test-service-token-at-least-32-bytes".equals(exchange.getRequestHeaders().getFirst("Authorization"))) status = 401;
                if (status == 200) {
                    JsonNode previous = blocks.get(id);
                    if (previous == null || previous.path("sourceVersion").asLong() < input.path("sourceVersion").asLong()) {
                        blocks.put(id, input); applies.incrementAndGet();
                    } else if (!previous.equals(input)) status = 409;
                }
                if (loseReply.get() && status == 200) status = 503;
                var receipt = JSON.createObjectNode(); receipt.put("source", "M3"); receipt.put("sourceId", invalidReceipt.get() ? "wrong-order" : id);
                for (String name : List.of("sourceVersion", "roomCode", "state", "startsAt", "endsAt")) receipt.set(name, input.get(name));
                byte[] bytes = JSON.writeValueAsBytes(receipt); exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes); exchange.close();
            }); server.start(); return server;
        } catch (IOException e) { throw new ExceptionInInitializerError(e); }
    }
    /** Stands in for the public in-app inbox service (D); records accepted events only. */
    static HttpServer inboxServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/internal/notifications/M3", exchange -> {
                JsonNode input = JSON.readTree(exchange.getRequestBody());
                String authorization = exchange.getRequestHeaders().getFirst("Authorization");
                int status = ("Bearer " + D_BELL_TOKEN).equals(authorization) ? dStatus.get() : 401;
                if (status == 202) delivered.add(input);
                var body = JSON.createObjectNode(); body.put("deliveryId", UUID.randomUUID().toString());
                byte[] bytes = JSON.writeValueAsBytes(body);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes); exchange.close();
            }); server.start(); return server;
        } catch (IOException e) { throw new ExceptionInInitializerError(e); }
    }
}
