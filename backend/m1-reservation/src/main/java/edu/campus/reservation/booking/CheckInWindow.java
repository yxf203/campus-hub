package edu.campus.reservation.booking;

import java.time.Duration;
import java.time.Instant;

public final class CheckInWindow {
    private static final Duration EARLY_ALLOWANCE = Duration.ofMinutes(15);
    private static final Duration LATE_ALLOWANCE = Duration.ofMinutes(15);

    private CheckInWindow() {}

    public static boolean contains(Instant startsAt, Instant now) {
        return !now.isBefore(startsAt.minus(EARLY_ALLOWANCE))
            && now.isBefore(startsAt.plus(LATE_ALLOWANCE));
    }
}
