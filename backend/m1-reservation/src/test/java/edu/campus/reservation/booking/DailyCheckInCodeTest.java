package edu.campus.reservation.booking;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class DailyCheckInCodeTest {
    private static final String SECRET = "test-only-check-in-hmac-secret-at-least-32-bytes";

    @Test
    void generatesStableSixDigitCodeForRoomAndShanghaiDate() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-22T15:00:00Z"), ZoneOffset.UTC);
        DailyCheckInCode codes = new DailyCheckInCode(SECRET, clock);

        assertEquals(new DailyCheckInCode.DailyCode("ROOM-42", "439930", LocalDate.of(2026, 10, 22)),
            codes.forToday("ROOM-42"));
        assertNotEquals(codes.codeFor("ROOM-42", LocalDate.of(2026, 10, 22)),
            codes.codeFor("ROOM-42", LocalDate.of(2026, 10, 23)));
        assertNotEquals(codes.codeFor("ROOM-42", LocalDate.of(2026, 10, 22)),
            codes.codeFor("ROOM-43", LocalDate.of(2026, 10, 22)));
    }

    @Test
    void refusesAnAbsentOrShortSecret() {
        assertThrows(IllegalStateException.class, () -> new DailyCheckInCode("short-secret", Clock.systemUTC()));
    }
}
