package edu.campus.reservation.booking;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import edu.campus.reservation.booking.BookingLifecycleRepository.LockedBooking;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository;
import edu.campus.reservation.notification.NotificationOutboxService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReservationTransitionService {
    private final BookingLifecycleRepository bookings;
    private final RoomSeatLockingRepository locking;
    private final ReservationSchedulerRepository scheduler;
    private final NotificationOutboxService notifications;

    public ReservationTransitionService(BookingLifecycleRepository bookings, RoomSeatLockingRepository locking,
        ReservationSchedulerRepository scheduler, NotificationOutboxService notifications) {
        this.bookings = bookings;
        this.locking = locking;
        this.scheduler = scheduler;
        this.notifications = notifications;
    }

    public List<UUID> findDueBookingIds(OffsetDateTime now) {
        return scheduler.findDueBookingIds(now);
    }

    @Transactional
    public void processDue(UUID publicId, OffsetDateTime now) {
        LockedBooking candidate = bookings.findForLocking(publicId);
        if (candidate == null) return;
        locking.lockRoom(candidate.roomCode());
        locking.lockSeat(candidate.roomCode(), candidate.seatCode());
        LockedBooking booking = bookings.lock(publicId);
        if (booking == null) return;

        if ("RESERVED".equals(booking.status())) {
            OffsetDateTime startsAt = booking.startsAt();
            if (startsAt.isAfter(now) && !startsAt.isAfter(now.plusMinutes(15))) {
                notifications.queueReminder(booking,
                    "BOOKING_REMINDER_PRE_START:" + booking.publicId(), "PRE_START_REMINDER");
                return;
            }
            if (!startsAt.isAfter(now.minusMinutes(10))) {
                notifications.queueReminder(booking,
                    "BOOKING_REMINDER_NO_CHECK_IN:" + booking.publicId(), "NO_CHECK_IN_REMINDER");
            }
            if (scheduler.markNoShow(booking, now)) {
                notifications.enqueueOutbox(booking, "BOOKING_NO_SHOW:" + booking.publicId(), "NO_SHOW");
            }
            return;
        }

        if ("CHECKED_IN".equals(booking.status()) && !booking.endsAt().isAfter(now)) {
            scheduler.markCompleted(booking, now);
        }
    }
}
