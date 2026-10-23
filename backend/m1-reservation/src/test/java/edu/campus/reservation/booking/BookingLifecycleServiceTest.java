package edu.campus.reservation.booking;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository;
import org.junit.jupiter.api.Test;

class BookingLifecycleServiceTest {
    private static final String SECRET = "test-only-check-in-hmac-secret-at-least-32-bytes";

    @Test
    void blocksAfterFiveInvalidCodesForTenMinutesForAnySixthAttempt() {
        Instant now = Instant.parse("2030-01-02T09:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        BookingLifecycleRepository repository = mock(BookingLifecycleRepository.class);
        RoomSeatLockingRepository locking = mock(RoomSeatLockingRepository.class);
        UUID id = UUID.randomUUID();
        BookingLifecycleRepository.LockedBooking booking = booking(id, now);
        AtomicLong attempts = new AtomicLong();
        AtomicBoolean lockedOut = new AtomicBoolean();
        DailyCheckInCode codes = new DailyCheckInCode(SECRET, clock);
        when(repository.findForLocking(id)).thenReturn(booking);
        when(repository.lock(id)).thenReturn(booking);
        when(repository.countRecentInvalidCodes(eq(booking.internalId()), eq(42L), any())).thenAnswer(call -> attempts.getAndIncrement());
        when(repository.activeRateLimitUntil(eq(booking.internalId()), eq(42L), any()))
            .thenAnswer(call -> lockedOut.get() ? OffsetDateTime.ofInstant(now.plusSeconds(600), ZoneOffset.UTC) : null);
        BookingLifecycleService service = new BookingLifecycleService(repository, locking,
            codes, clock);
        CurrentIdentity identity = new CurrentIdentity(42, "student", "测试学生", "CS");

        for (int i = 0; i < 5; i++) {
            BookingLifecycleService.CheckInOutcome rejected = service.checkIn(identity, id, "incorrect");
            assertFalse(rejected.succeeded());
            assertEquals(409, rejected.status());
            assertEquals("CHECKIN_CODE_INVALID", rejected.code());
        }
        String validCode = codes.codeFor("ROOM-1", java.time.LocalDate.now(clock.withZone(DailyCheckInCode.ZONE)));
        BookingLifecycleService.CheckInOutcome locked = service.checkIn(identity, id, validCode);
        assertEquals(429, locked.status());
        assertEquals(600L, locked.retryAfterSeconds());
        lockedOut.set(true);
        BookingLifecycleService.CheckInOutcome stillLocked = service.checkIn(identity, id, "incorrect");
        assertEquals(429, stillLocked.status());
        assertEquals(600L, stillLocked.retryAfterSeconds());
        verify(repository, times(5)).recordAttempt(booking, identity, false, "INVALID_CODE", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
        verify(repository).recordAttempt(booking, identity, false, "RATE_LIMITED", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
        verify(repository, never()).checkIn(any(), any(), any());
    }

    @Test
    void acceptsTheCorrectRoomCodeInsideTheWindowAndRecordsCheckIn() {
        Instant now = Instant.parse("2030-01-02T09:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        BookingLifecycleRepository repository = mock(BookingLifecycleRepository.class);
        RoomSeatLockingRepository locking = mock(RoomSeatLockingRepository.class);
        UUID id = UUID.randomUUID();
        BookingLifecycleRepository.LockedBooking booking = booking(id, now);
        when(repository.findForLocking(id)).thenReturn(booking);
        when(repository.lock(id)).thenReturn(booking);
        when(repository.findView(id)).thenReturn(new BookingView(id, "ROOM-1", "SEAT-1",
            OffsetDateTime.ofInstant(now, ZoneOffset.UTC), OffsetDateTime.ofInstant(now.plusSeconds(3600), ZoneOffset.UTC),
            "CHECKED_IN", OffsetDateTime.ofInstant(now.minusSeconds(3600), ZoneOffset.UTC),
            OffsetDateTime.ofInstant(now, ZoneOffset.UTC), null));
        when(repository.activeRateLimitUntil(eq(booking.internalId()), eq(42L), any())).thenReturn(null);
        DailyCheckInCode codes = new DailyCheckInCode(SECRET, clock);
        BookingLifecycleService service = new BookingLifecycleService(repository, locking, codes, clock);
        CurrentIdentity identity = new CurrentIdentity(42, "student", "测试学生", "CS");

        BookingLifecycleService.CheckInOutcome result = service.checkIn(identity, id,
            codes.codeFor("ROOM-1", java.time.LocalDate.of(2030, 1, 2)));

        assertTrue(result.succeeded(), result.toString());
        verify(repository).checkIn(booking, identity, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
        verify(repository).recordAttempt(booking, identity, true, "CHECKED_IN", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
    }

    @Test
    void rejectsCodesForAnotherRoomAndAExpiredShanghaiDate() {
        Instant now = Instant.parse("2030-01-02T09:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        BookingLifecycleRepository repository = mock(BookingLifecycleRepository.class);
        RoomSeatLockingRepository locking = mock(RoomSeatLockingRepository.class);
        UUID id = UUID.randomUUID();
        BookingLifecycleRepository.LockedBooking booking = booking(id, now);
        when(repository.findForLocking(id)).thenReturn(booking);
        when(repository.lock(id)).thenReturn(booking);
        when(repository.activeRateLimitUntil(eq(booking.internalId()), eq(42L), any())).thenReturn(null);
        when(repository.countRecentInvalidCodes(eq(booking.internalId()), eq(42L), any())).thenReturn(0L, 1L);
        DailyCheckInCode codes = new DailyCheckInCode(SECRET, clock);
        BookingLifecycleService service = new BookingLifecycleService(repository, locking, codes, clock);
        CurrentIdentity identity = new CurrentIdentity(42, "student", "测试学生", "CS");

        BookingLifecycleService.CheckInOutcome wrongRoom = service.checkIn(identity, id,
            codes.codeFor("ROOM-2", java.time.LocalDate.of(2030, 1, 2)));
        BookingLifecycleService.CheckInOutcome expiredDate = service.checkIn(identity, id,
            codes.codeFor("ROOM-1", java.time.LocalDate.of(2030, 1, 1)));

        assertEquals("CHECKIN_CODE_INVALID", wrongRoom.code());
        assertEquals("CHECKIN_CODE_INVALID", expiredDate.code());
        verify(repository, times(2)).recordAttempt(booking, identity, false, "INVALID_CODE", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
        verify(repository, never()).checkIn(any(), any(), any());
    }

    private BookingLifecycleRepository.LockedBooking booking(UUID id, Instant startsAt) {
        return new BookingLifecycleRepository.LockedBooking(7, id, 42, "student", "ROOM-1", "SEAT-1",
            OffsetDateTime.ofInstant(startsAt, ZoneOffset.UTC), OffsetDateTime.ofInstant(startsAt.plusSeconds(3600), ZoneOffset.UTC),
            "RESERVED", OffsetDateTime.ofInstant(startsAt.minusSeconds(3600), ZoneOffset.UTC), null);
    }
}
