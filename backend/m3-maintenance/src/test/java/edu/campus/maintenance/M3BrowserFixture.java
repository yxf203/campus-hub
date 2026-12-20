package edu.campus.maintenance;

import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Disposable real identity/M1/M3 fixture for browser tests. Never connects to an existing DB. */
public final class M3BrowserFixture {
    private static final List<Process> children = new ArrayList<>();
    public static void main(String[] args) throws Exception {
        String password = System.getenv("M3_E2E_PASSWORD");
        if (password == null || password.length() < 12) throw new IllegalArgumentException("Set a synthetic M3_E2E_PASSWORD of at least 12 characters");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> children.forEach(Process::destroy)));
        var db = TestDatabase.ADMIN;
        String hash = new BCryptPasswordEncoder(12).encode(password);
        for (String user : List.of("m3-student", "m3-dispatcher", "m3-tech", "m3-manager", "rooms-only")) {
            Long id = db.queryForObject("INSERT INTO iam_user(username,password_hash,display_name,department_code) VALUES (?,?,?,'CS') RETURNING id", Long.class, user, hash, "合成测试 " + user);
            db.update("INSERT INTO iam_user_role(user_id,role_code) VALUES (?,?)", id, user.equals("rooms-only") ? "ROOM_OPERATOR" : "MEMBER");
        }
        db.update("INSERT INTO m1_room(room_code,name,department_code) VALUES ('JA101','A教学楼测试房间','CS'),('JB101','智华楼测试房间','CS')");
        db.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES ('M3-E2E-SEAT','JA101','NONE')");
        db.update("INSERT INTO m3_staff_scope VALUES ('m3-dispatcher','DISPATCHER','JA101'),('m3-tech','TECHNICIAN','JA101'),('m3-manager','MANAGER','JA101')");
        Path root = Path.of("../..").toAbsolutePath().normalize();
        Path logs = Path.of("target/m3-browser"); Files.createDirectories(logs);
        var common = new HashMap<String, String>();
        common.put("APP_REVISION", "m3-local-browser-test");
        common.put("M1_M3_TOKEN", "synthetic-m3-browser-service-token-at-least-32");
        common.put("IDENTITY_API_URL", "http://127.0.0.1:18080");
        common.put("M1_CSRF_SECRET", "synthetic-m1-browser-csrf-secret-at-least-32");
        common.put("M1_CHECKIN_HMAC_SECRET", "synthetic-m1-browser-checkin-secret-at-least-32");
        common.put("M3_CSRF_SECRET", "synthetic-m3-browser-csrf-secret-at-least-32");
        common.put("M3_PUBLIC_ORIGIN", "http://127.0.0.1:15173");
        common.put("M1_PUBLIC_ORIGIN", "http://127.0.0.1:15173");
        common.put("M3_M1_URL", "http://127.0.0.1:18081");
        // The browser fixture has no public-inbox (D) service; keep the outbox durable but unsent.
        common.put("M3_BELL_ENABLED", "false");
        common.put("M1_SCHEDULER_ENABLED", "false");
        common.put("M1_BOOTSTRAP_ADMIN_USERNAME", "");
        start(root.resolve("backend/m2-approval/target/m2-approval-0.1.0.jar"), common,
            Map.of("SERVER_PORT", "18080", "DB_URL", TestDatabase.PG.getJdbcUrl("campus_identity", "postgres"), "DB_USER", "campus_identity", "DB_PASSWORD", TestDatabase.PASSWORD), logs.resolve("identity.log"));
        start(root.resolve("backend/m1-reservation/target/m1-reservation-0.1.0.jar"), common,
            Map.of("M1_SERVER_PORT", "18081", "M1_DB_URL", TestDatabase.PG.getJdbcUrl("campus_m1", "postgres"), "M1_DB_USER", "campus_m1", "M1_DB_PASSWORD", TestDatabase.PASSWORD), logs.resolve("m1.log"));
        start(root.resolve("backend/m3-maintenance/target/m3-maintenance-0.1.0.jar"), common,
            Map.of("M3_SERVER_PORT", "18083", "M3_DB_URL", TestDatabase.URL, "M3_DB_USER", "campus_m3", "M3_DB_PASSWORD", TestDatabase.PASSWORD), logs.resolve("m3.log"));
        ready(18080, "/api/v1/system/health", 200); ready(18081, "/api/v1/m1/csrf", 401); ready(18083, "/api/v1/m3/health", 200);
        System.out.println("M3_BROWSER_FIXTURE_READY"); System.out.flush();
        Thread.sleep(Duration.ofMinutes(15).toMillis());
    }
    private static void start(Path jar, Map<String, String> common, Map<String, String> specific, Path log) throws Exception {
        if (!Files.isRegularFile(jar)) throw new IllegalStateException("Missing built jar: " + jar);
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(), "-jar", jar.toString());
        builder.environment().putAll(common); builder.environment().putAll(specific);
        children.add(builder.redirectErrorStream(true).redirectOutput(log.toFile()).start());
    }
    private static void ready(int port, String path, int expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        var http = HttpClient.newHttpClient();
        while (System.nanoTime() < deadline) {
            if (children.stream().anyMatch(p -> !p.isAlive())) throw new IllegalStateException("Test service exited; inspect target/m3-browser logs");
            try {
                int status = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(1)).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status == expected) return;
            } catch (java.io.IOException e) { /* Own disposable servers are starting. */ }
            Thread.sleep(200);
        }
        throw new IllegalStateException("Test server startup timed out: " + port);
    }
}
