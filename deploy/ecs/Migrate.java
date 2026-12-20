import org.flywaydb.core.Flyway;

// Built on the runner with the same Flyway and PostgreSQL versions as backend/pom.xml.
public final class Migrate {
    public static void main(String[] args) {
        Flyway db = Flyway.configure()
            .dataSource(System.getenv("DB_URL"), "campus_migrator", System.getenv("DB_MIGRATION_PASSWORD"))
            .locations("filesystem:sql")
            .cleanDisabled(true)
            .validateMigrationNaming(true)
            .failOnMissingLocations(true)
            .load();
        int applied = db.migrate().migrationsExecuted;
        db.validate();
        System.out.println("Flyway validated. Applied " + applied + ", schema " + db.info().current().getVersion());
    }
}
