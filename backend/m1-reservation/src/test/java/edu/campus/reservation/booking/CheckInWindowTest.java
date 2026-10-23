package edu.campus.reservation.booking;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;

class CheckInWindowTest {
    @Test
    void includesTheEarlyBoundaryAndExcludesTheLateBoundary() {
        Instant startsAt = Instant.parse("2030-01-02T09:00:00Z");

        assertTrue(CheckInWindow.contains(startsAt, startsAt.minus(15, ChronoUnit.MINUTES)));
        assertFalse(CheckInWindow.contains(startsAt, startsAt.minus(15, ChronoUnit.MINUTES).minusNanos(1)));
        assertTrue(CheckInWindow.contains(startsAt, startsAt.plus(15, ChronoUnit.MINUTES).minusNanos(1)));
        assertFalse(CheckInWindow.contains(startsAt, startsAt.plus(15, ChronoUnit.MINUTES)));
    }
}
