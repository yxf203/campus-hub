package edu.campus.reservation.booking;

import java.time.OffsetDateTime;
import java.util.Locale;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.availability.PendingRiskService;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository.LockedRoom;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository.LockedSeat;
import edu.campus.reservation.notification.NotificationOutboxService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookingService {
    public record CreateBookingRequest(String seatCode, OffsetDateTime startsAt, OffsetDateTime endsAt,
        String riskConfirmationToken) {
        public CreateBookingRequest(String seatCode, OffsetDateTime startsAt, OffsetDateTime endsAt) {
            this(seatCode, startsAt, endsAt, null);
        }
    }

    private final RoomSeatLockingRepository locking;
    private final BookingRepository bookings;
    private final ReservationPolicy policy;
    private final NotificationOutboxService notifications;
    private final PendingRiskService risks;

    public BookingService(RoomSeatLockingRepository locking, BookingRepository bookings, ReservationPolicy policy,
        NotificationOutboxService notifications, PendingRiskService risks) {
        this.locking = locking;
        this.bookings = bookings;
        this.policy = policy;
        this.notifications = notifications;
        this.risks = risks;
    }

    @Transactional
    public BookingView create(CurrentIdentity identity, CreateBookingRequest input) {
        if (identity == null || input == null || input.seatCode() == null || input.seatCode().isBlank()) {
            throw invalid("座位编码、开始时间和结束时间必填");
        }
        String seatCode = input.seatCode().trim();
        if (seatCode.length() > 64) throw invalid("座位编码不能超过 64 个字符");
        ReservationWindow window = policy.forBooking(input.startsAt(), input.endsAt());

        // Every reservation and active occupancy writer locks the room first, then seats by code.
        String roomCode = locking.roomCodeForSeat(seatCode);
        LockedRoom room = locking.lockRoom(roomCode);
        LockedSeat seat = locking.lockSeat(roomCode, seatCode);
        if (!room.active() || !seat.active()) throw conflict("房间或座位已停用，不能预约");

        String userDepartment = normalizeDepartment(identity.departmentCode());
        String roomDepartment = normalizeDepartment(room.departmentCode());
        if (roomDepartment != null && !roomDepartment.equals(userDepartment)) {
            throw new M1ApiException(403, "FORBIDDEN", "当前账号不能预约此院系限制的房间");
        }
        if (!bookings.roomIsOpen(roomCode, window.localDate().getDayOfWeek().getValue(),
            window.localStartsAt(), window.localEndsAt())) {
            throw conflict("预约时段不在房间开放时间内");
        }
        if (bookings.hasExternalRoomConflict(roomCode,
            java.time.OffsetDateTime.ofInstant(window.startsAt(), java.time.ZoneOffset.UTC),
            java.time.OffsetDateTime.ofInstant(window.endsAt(), java.time.ZoneOffset.UTC))) {
            throw conflict("该房间时段已被其他业务占用");
        }
        if (bookings.hasBookingConflict(seatCode,
            java.time.OffsetDateTime.ofInstant(window.startsAt(), java.time.ZoneOffset.UTC),
            java.time.OffsetDateTime.ofInstant(window.endsAt(), java.time.ZoneOffset.UTC))) {
            throw conflict("该座位在所选时段已被预约");
        }
        risks.verify(identity, roomCode, input.startsAt(), input.endsAt(), input.riskConfirmationToken());
        try {
            BookingRepository.CreatedBooking created = bookings.create(identity, roomCode, seatCode, window);
            notifications.enqueuePreStartReminderIfDue(created, identity);
            return created.view();
        } catch (DataIntegrityViolationException collision) {
            throw conflict("该座位在所选时段已被预约");
        }
    }

    private String normalizeDepartment(String departmentCode) {
        if (departmentCode == null || departmentCode.isBlank()) return null;
        return departmentCode.trim().toUpperCase(Locale.ROOT);
    }

    private M1ApiException invalid(String message) {
        return new M1ApiException(400, "INVALID_INPUT", message);
    }

    private M1ApiException conflict(String message) {
        return new M1ApiException(409, "CONFLICT", message);
    }
}
