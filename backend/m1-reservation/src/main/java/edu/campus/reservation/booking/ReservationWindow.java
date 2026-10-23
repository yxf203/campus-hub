package edu.campus.reservation.booking;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

public record ReservationWindow(
    Instant startsAt,
    Instant endsAt,
    LocalDate localDate,
    LocalTime localStartsAt,
    LocalTime localEndsAt,
    int durationHours
) {}
