package edu.campus.reservation.booking;

import java.time.OffsetDateTime;
import java.util.UUID;

public record BookingView(
    UUID id,
    String roomCode,
    String seatCode,
    OffsetDateTime startsAt,
    OffsetDateTime endsAt,
    String status,
    OffsetDateTime createdAt,
    OffsetDateTime checkedInAt,
    String cancellationSource
) {}
