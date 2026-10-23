package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class M1TestDatabaseGuardTest {
    @Test
    void requiresAnExplicitDisposableDatabaseAcknowledgement() {
        String url = "jdbc:postgresql://127.0.0.1:55433/campus_test";

        assertThrows(IllegalStateException.class, () -> M1TestDatabaseGuard.requireDisposable(url, null));
        assertThrows(IllegalStateException.class, () -> M1TestDatabaseGuard.requireDisposable(url, "false"));
        assertEquals(url, M1TestDatabaseGuard.requireDisposable(url, "true"));
    }

    @Test
    void rejectsAnyDatabaseThatIsNotTheDedicatedTestDatabase() {
        assertThrows(IllegalStateException.class, () -> M1TestDatabaseGuard.requireDisposable(
            "jdbc:postgresql://127.0.0.1:55433/campus", "true"));
        assertThrows(IllegalStateException.class, () -> M1TestDatabaseGuard.requireDisposable(
            "jdbc:postgresql://127.0.0.1:55433/not_campus_test", "true"));
    }
}
