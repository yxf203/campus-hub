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
import edu.campus.maintenance.integration.ResourceSyncWorker;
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
    static final AtomicInteger identityStatus = new AtomicInteger(200);
    static final AtomicInteger m1Status = new AtomicInteger(200);
    static final AtomicBoolean loseReply = new AtomicBoolean();
    static final AtomicBoolean invalidReceipt = new AtomicBoolean();
    static final ConcurrentMap<String, JsonNode> blocks = new ConcurrentHashMap<>();
    static final AtomicInteger applies = new AtomicInteger();
    static final HttpServer IDENTITY = identityServer();
    static final HttpServer M1 = resourceServer();
    static final HttpClient HTTP = HttpClient.newHttpClient();
    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired WorkOrderService orders;
    @Autowired ResourceSyncWorker worker;
    @Autowired MutableClock clock;
    String room;

    @TestConfiguration static class TimeConfiguration {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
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
        p.add("m3.http-timeout", () -> "500ms");
    }
    @BeforeEach void setup() {
        identityStatus.set(200); m1Status.set(200); loseReply.set(false); invalidReceipt.set(false);
        blocks.clear(); applies.set(0); clock.value.set(Instant.parse("2026-10-26T12:00:00Z"));
        TestDatabase.ADMIN.update("DELETE FROM m3_resource_task"); TestDatabase.ADMIN.update("DELETE FROM m3_work_order_event");
        TestDatabase.ADMIN.update("DELETE FROM m3_work_order"); TestDatabase.ADMIN.update("DELETE FROM m3_staff_scope");
        room = "M3-TEST-" + UUID.randomUUID().toString().substring(0, 8);
        TestDatabase.ADMIN.update("INSERT INTO m1_room(room_code,name,department_code) VALUES (?,?,'CS')", room, "合成测试房间");
        for (String[] grant : List.of(new String[]{"dispatcher", "DISPATCHER"}, new String[]{"tech", "TECHNICIAN"}))
            TestDatabase.ADMIN.update("INSERT INTO m3_staff_scope(username,role,room_code) VALUES (?,?,?)", grant[0], grant[1], room);
    }
    @AfterAll static void stopServers() { IDENTITY.stop(0); M1.stop(0); }

    @Test void unauthenticatedAndForgedIdentityAreRejected() throws Exception {
        assertEquals(401, raw("GET", "/work-orders", null, null, null, null, null).statusCode());
        assertEquals(401, raw("GET", "/work-orders", "SESSION=student; SESSION=tech", null, null, null, null).statusCode());
        assertEquals(403, get("/work-orders", "no-permission").statusCode());
        identityStatus.set(503);
        assertEquals(503, get("/work-orders", "student").statusCode());
        assertEquals(0L, count("m3_work_order"));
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
        assertEquals(0, node(get("/work-orders", "tech")).size());
        assertEquals(403, action(id, "assign", "student", Map.of("expectedVersion", 1, "technicianUsername", "tech")).statusCode());
        TestDatabase.ADMIN.update("DELETE FROM m3_staff_scope WHERE username='dispatcher'");
        assertEquals(403, action(id, "assign", "dispatcher", Map.of("expectedVersion", 1, "technicianUsername", "tech")).statusCode());
    }
    @Test void dispatcherMustChooseAnAuthorizedTechnician() throws Exception {
        String id = report("assign").path("id").asText();
        assertEquals(400, action(id, "assign", "dispatcher", Map.of("expectedVersion", 1, "technicianUsername", "student")).statusCode());
        JsonNode assigned = assigned(id, 1);
        assertEquals("tech", assigned.path("assignedUsername").asText());
        assertEquals("2026-10-26T20:00:00Z", Instant.parse(assigned.path("startDeadline").asText()).toString());
        assertEquals(409, action(id, "assign", "dispatcher", Map.of("expectedVersion", 1, "technicianUsername", "tech")).statusCode());
        clock.advance(Duration.ofHours(1)); JsonNode again = assigned(id, 2);
        assertEquals(assigned.path("startDeadline"), again.path("startDeadline"));
    }
    @Test void startRequiresAssignedWorkerAndM1Acknowledgment() throws Exception {
        String id = report("start").path("id").asText(); assigned(id, 1);
        assertEquals(403, action(id, "start", "dispatcher", Map.of("expectedVersion", 2)).statusCode());
        assertEquals(200, action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
        assertEquals("STARTING_REPAIR", order(id).path("status").asText());
        assertEquals(1L, count("m3_resource_task")); assertEquals(0, applies.get());
        assertEquals(1, worker.runBatch());
        assertEquals("IN_REPAIR", order(id).path("status").asText());
        assertEquals(0, worker.runBatch()); assertEquals(1, applies.get());
    }
    @Test void concurrentStartCannotCreateTwoCommands() throws Exception {
        String id = report("start-race").path("id").asText(); assigned(id, 1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
            var b = pool.submit(() -> action(id, "start", "tech", Map.of("expectedVersion", 2)).statusCode());
            assertEquals(Set.of(200, 409), Set.of(a.get(), b.get())); assertEquals(1L, count("m3_resource_task"));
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
    @Test void member6AcceptanceStubDoesNotChangeStateOrReleaseAnything() throws Exception {
        String id = waitingAcceptance();
        assertEquals(501, action(id, "acceptance", "student", Map.of("expectedVersion", 6, "passed", true, "rating", 5)).statusCode());
        assertEquals("WAITING_ACCEPTANCE", order(id).path("status").asText());
        assertEquals(1L, count("m3_resource_task"));
        var actor = new Actor(1, "student", "合成学生", "CS");
        assertThrows(ApiException.class, () -> orders.requestRestorationAfterAcceptance(UUID.fromString(id), actor));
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

    long count(String table) { return db.queryForObject("SELECT count(*) FROM " + table, Long.class); }
    Map<String, Object> reportBody() { return Map.of("roomCode", room, "title", "合成故障", "description", "仅用于自动化验证", "priority", "NORMAL"); }
    JsonNode report(String key) throws Exception { var res = post("/work-orders", "student", reportBody(), key); assertEquals(200, res.statusCode(), res.body()); return node(res); }
    JsonNode assigned(String id, long version) throws Exception {
        var res = action(id, "assign", "dispatcher", Map.of("expectedVersion", version, "technicianUsername", "tech")); assertEquals(200, res.statusCode(), res.body()); return node(res);
    }
    String starting() throws Exception {
        String id = report(UUID.randomUUID().toString()).path("id").asText(); assigned(id, 1);
        var res = action(id, "start", "tech", Map.of("expectedVersion", 2)); assertEquals(200, res.statusCode(), res.body()); return id;
    }
    String waitingAcceptance() throws Exception {
        String id = starting(); worker.runBatch();
        assertEquals(200, action(id, "repair-notes", "tech", Map.of("expectedVersion", 4, "note", "完成合成维修")).statusCode());
        assertEquals(200, action(id, "submit", "tech", Map.of("expectedVersion", 5)).statusCode()); return id;
    }
    void persistAcceptance(String id) {
        // Trusted fixture stands in for member 6's future transaction; there is no bypass HTTP API.
        TestDatabase.ADMIN.update("UPDATE m3_work_order SET acceptance_passed=true,accepted_by=1,accepted_at=?,rating=5,evaluation='合成验收评价' WHERE id=?", orders.now(), UUID.fromString(id));
    }
    JsonNode order(String id) throws Exception { return node(get("/work-orders/" + id, "student")).path("order"); }
    JsonNode node(HttpResponse<String> response) throws IOException { return JSON.readTree(response.body()); }
    HttpResponse<String> get(String path, String user) throws Exception { return raw("GET", path, "SESSION=" + user, null, null, null, null); }
    HttpResponse<String> post(String path, String user, Object body, String key) throws Exception { return raw("POST", path, "SESSION=" + user, body, key, token(user), ORIGIN); }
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
                long id = switch (user) { case "student" -> 1; case "dispatcher" -> 2; case "tech" -> 3; default -> 4; };
                var body = Map.of("id", id, "username", user, "displayName", "合成身份", "departmentCode", user.equals("other-dept") ? "OTHER" : "CS",
                    "permissions", user.equals("no-permission") ? List.of() : List.of("workspace:read"));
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
}
