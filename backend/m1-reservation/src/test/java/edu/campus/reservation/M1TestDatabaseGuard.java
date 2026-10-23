package edu.campus.reservation;

final class M1TestDatabaseGuard {
    private M1TestDatabaseGuard() {}

    static String requireDisposable(String url, String acknowledgement) {
        if (!"true".equalsIgnoreCase(acknowledgement)) {
            throw new IllegalStateException("Set M1_TEST_DB_DISPOSABLE=true only for an isolated test database");
        }
        if (url == null || !url.matches("jdbc:postgresql://(127\\.0\\.0\\.1|localhost|postgres)(:\\d+)?/campus_test")) {
            throw new IllegalStateException(
                "M1 tests require a local or CI PostgreSQL database named campus_test");
        }
        return url;
    }
}
