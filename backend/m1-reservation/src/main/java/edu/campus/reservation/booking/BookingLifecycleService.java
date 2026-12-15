package edu.campus.reservation.booking;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.booking.BookingLifecycleRepository.LockedBooking;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookingLifecycleService {
    public record CheckInOutcome(BookingView booking, int status, String code, String message, Long retryAfterSeconds) {
        public boolean succeeded() { return booking != null; }
    }

    private static final int MAX_INVALID_CODES = 5;
    private static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(10);
    private static final Duration LOCKOUT = Duration.ofMinutes(10);

    private final BookingLifecycleRepository bookings;
    private final RoomSeatLockingRepository locking;
    private final DailyCheckInCode dailyCodes;
    private final Clock clock;

    public BookingLifecycleService(BookingLifecycleRepository bookings, RoomSeatLockingRepository locking,
        DailyCheckInCode dailyCodes, Clock clock) {
        this.bookings = bookings;
        this.locking = locking;
        this.dailyCodes = dailyCodes;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<BookingView> mine(CurrentIdentity identity, boolean history) {
        return bookings.findMine(identity, history);
    }

    @Transactional(readOnly = true)
    public BookingView detail(CurrentIdentity identity, UUID publicId) {
        ownBooking(identity, publicId);
        return bookings.findView(publicId);
    }

    @Transactional
    public BookingView cancel(CurrentIdentity identity, UUID publicId) {
        LockedBooking candidate = ownBooking(identity, publicId);
        locking.lockRoom(candidate.roomCode());
        locking.lockSeat(candidate.roomCode(), candidate.seatCode());
        LockedBooking booking = lockOwnedBooking(identity, publicId);
        if (!isActive(booking.status())) throw conflict("此预约当前不能取消");

        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (!now.isBefore(booking.endsAt())) throw conflict("已结束的预约不能取消");
        OffsetDateTime releasedAt = booking.endsAt();
        if (!now.isBefore(booking.startsAt())) {
            ZonedDateTime shanghaiNow = clock.instant().atZone(DailyCheckInCode.ZONE);
            ZonedDateTime nextHour = shanghaiNow.withMinute(0).withSecond(0).withNano(0).plusHours(1);
            releasedAt = OffsetDateTime.ofInstant(nextHour.toInstant(), ZoneOffset.UTC);
            if (releasedAt.isAfter(booking.endsAt())) releasedAt = booking.endsAt();
        }
        bookings.cancel(booking, releasedAt, now, identity.username());
        return bookings.findView(publicId);
    }

    public DailyCheckInCode.DailyCode dailyCode(String roomCode) {
        if (!bookings.roomExists(roomCode)) throw notFound();
        return dailyCodes.forToday(roomCode);
    }

    @Transactional
    public CheckInOutcome checkIn(CurrentIdentity identity, UUID publicId, String submittedCode) {
        LockedBooking candidate = ownBooking(identity, publicId);
        locking.lockRoom(candidate.roomCode());
        locking.lockSeat(candidate.roomCode(), candidate.seatCode());
        LockedBooking booking = lockOwnedBooking(identity, publicId);
        if (!"RESERVED".equals(booking.status())) throw conflict("此预约当前不能签到");

        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (!CheckInWindow.contains(booking.startsAt().toInstant(), now.toInstant())) {
            throw conflict("签到仅在预约开始前 15 分钟至开始后 15 分钟内开放");
        }

        OffsetDateTime lockUntil = bookings.activeRateLimitUntil(booking.internalId(), identity.id(), now);
        if (lockUntil != null) return limited(lockUntil, now);

        OffsetDateTime since = now.minus(ATTEMPT_WINDOW);
        long invalidAttempts = bookings.countRecentInvalidCodes(booking.internalId(), identity.id(), since);
        if (invalidAttempts >= MAX_INVALID_CODES) {
            bookings.recordAttempt(booking, identity, false, "RATE_LIMITED", now);
            return new CheckInOutcome(null, 429, "CHECKIN_RATE_LIMITED", "错误次数过多，请 10 分钟后再试", LOCKOUT.toSeconds());
        }

        String expected = dailyCodes.codeFor(booking.roomCode(), java.time.LocalDate.now(clock.withZone(DailyCheckInCode.ZONE)));
        boolean valid = submittedCode != null && MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.US_ASCII), submittedCode.getBytes(StandardCharsets.US_ASCII));
        if (!valid) {
            bookings.recordAttempt(booking, identity, false, "INVALID_CODE", now);
            return new CheckInOutcome(null, 409, "CHECKIN_CODE_INVALID", "签到码无效或已过期", null);
        }

        bookings.checkIn(booking, identity, now);
        bookings.recordAttempt(booking, identity, true, "CHECKED_IN", now);
        return new CheckInOutcome(bookings.findView(publicId), 200, null, null, null);
    }

    private CheckInOutcome limited(OffsetDateTime lockUntil, OffsetDateTime now) {
        long retryAfter = Math.max(1, (long) Math.ceil(Duration.between(now, lockUntil).toMillis() / 1000.0));
        return new CheckInOutcome(null, 429, "CHECKIN_RATE_LIMITED", "错误次数过多，请稍后再试", retryAfter);
    }

    private LockedBooking ownBooking(CurrentIdentity identity, UUID publicId) {
        LockedBooking booking = bookings.findForLocking(publicId);
        if (booking == null || booking.userId() != identity.id()) throw notFound();
        return booking;
    }

    private LockedBooking lockOwnedBooking(CurrentIdentity identity, UUID publicId) {
        LockedBooking booking = bookings.lock(publicId);
        if (booking == null || booking.userId() != identity.id()) throw notFound();
        return booking;
    }

    private boolean isActive(String status) {
        return "RESERVED".equals(status) || "CHECKED_IN".equals(status);
    }

    private M1ApiException notFound() {
        return new M1ApiException(404, "NOT_FOUND", "预约不存在");
    }

    private M1ApiException conflict(String message) {
        return new M1ApiException(409, "CONFLICT", message);
    }
}
