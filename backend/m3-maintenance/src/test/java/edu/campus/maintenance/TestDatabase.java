package edu.campus.maintenance;

import java.nio.file.Path;
import java.sql.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;

/** Always creates its own PostgreSQL 18.3 on a random port; never reads a developer DB URL. */
final class TestDatabase {
    static final EmbeddedPostgres PG = start();
    static final String PASSWORD = "m3-test-only-disposable";
    static final String URL = PG.getJdbcUrl("campus_m3", "postgres");
    static final JdbcTemplate ADMIN = new JdbcTemplate(PG.getPostgresDatabase());
    private static EmbeddedPostgres start() {
        try {
            EmbeddedPostgres pg = EmbeddedPostgres.builder().setPort(0).start();
            try (Connection c = pg.getPostgresDatabase().getConnection(); Statement s = c.createStatement()) {
                s.execute("CREATE ROLE campus_identity LOGIN PASSWORD 'm3-test-only-disposable'");
                s.execute("CREATE ROLE campus_m1 LOGIN PASSWORD 'm3-test-only-disposable'");
                s.execute("CREATE ROLE campus_m3 LOGIN PASSWORD 'm3-test-only-disposable'");
            }
            Path migrations = Path.of("../../database/migrations").toAbsolutePath().normalize();
            Flyway flyway = Flyway.configure().dataSource(pg.getPostgresDatabase())
                .locations("filesystem:" + migrations).cleanDisabled(true).load();
            flyway.migrate(); flyway.validate();
            if (flyway.migrate().migrationsExecuted != 0) throw new IllegalStateException("Migrations were not idempotent");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> { try { pg.close(); } catch (Exception ignored) {} }));
            return pg;
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }
}
