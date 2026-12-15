package edu.campus.reservation.notification;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.booking.BookingLifecycleRepository.LockedBooking;
import edu.campus.reservation.booking.BookingRepository.CreatedBooking;
import edu.campus.reservation.booking.BookingView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationOutboxService {
    public record BookingNotice(long internalId, java.util.UUID publicId, long userId, String username,
        String roomCode, String seatCode, OffsetDateTime startsAt, OffsetDateTime endsAt) {}

    private static final Duration PRE_START_WINDOW = Duration.ofMinutes(15);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final JdbcTemplate db;
    private final OutboxRepository outbox;
    private final BellOutboxService bell;
    private final Clock clock;

    public NotificationOutboxService(JdbcTemplate db, OutboxRepository outbox, BellOutboxService bell, Clock clock) {
        this.db = db;
        this.outbox = outbox;
        this.bell = bell;
        this.clock = clock;
    }

    @Transactional
    public void enqueuePreStartReminderIfDue(CreatedBooking created, CurrentIdentity identity) {
        BookingView booking = created.view();
        BookingNotice notice = new BookingNotice(created.internalId(), booking.id(), identity.id(), identity.username(),
            booking.roomCode(), booking.seatCode(), booking.startsAt(), booking.endsAt());
        bell.success(notice, booking.createdAt());
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (!booking.startsAt().isAfter(now) || booking.startsAt().isAfter(now.plus(PRE_START_WINDOW))) return;
        queueReminder(notice, "BOOKING_REMINDER_PRE_START:" + booking.id(), "PRE_START_REMINDER");
    }

    @Transactional
    public void queueReminder(LockedBooking booking, String eventKey, String notificationType) {
        int inserted = db.update("""
            INSERT INTO m1_booking_event(event_key, booking_id, from_status, to_status, source, details)
            VALUES (?, ?, 'RESERVED', 'RESERVED', 'SCHEDULER', jsonb_build_object('notificationType', ?))
            ON CONFLICT (event_key) DO NOTHING
            """, eventKey, booking.internalId(), notificationType);
        if (inserted == 0) return;
        BookingNotice bookingNotice = notice(booking);
        enqueueOutbox(bookingNotice, eventKey, notificationType);
        bell.reminder(bookingNotice, eventKey, notificationType);
    }

    @Transactional
    public void enqueueExternalCancellation(LockedBooking booking, String source, String sourceId,
        long sourceVersion, String reason) {
        String eventKey = "BOOKING_CANCELLED_EXTERNAL:" + booking.publicId();
        int inserted = db.update("""
            INSERT INTO m1_booking_event(event_key, booking_id, from_status, to_status, source, details)
            VALUES (?, ?, ?, 'CANCELLED_EXTERNAL', ?, jsonb_build_object(
                'sourceId', ?, 'sourceVersion', ?, 'reason', ?))
            ON CONFLICT (event_key) DO NOTHING
            """, eventKey, booking.internalId(), booking.status(), source, sourceId, sourceVersion, reason);
        if (inserted == 0) return;
        BookingNotice bookingNotice = notice(booking);
        String body = "预约因其他业务占用而取消。\n房间：%s\n座位：%s\n开始时间：%s（上海时间）\n原因：%s"
            .formatted(booking.roomCode(), booking.seatCode(),
                TIME_FORMAT.format(booking.startsAt().atZoneSameInstant(SHANGHAI)), reason);
        enqueueOutbox(bookingNotice, eventKey, "EXTERNAL_CANCELLATION", "自习室预约因外部占用取消", body);
        bell.externalCancellation(bookingNotice, eventKey, source, reason);
    }

    private void queueReminder(BookingNotice booking, String eventKey, String notificationType) {
        int inserted = db.update("""
            INSERT INTO m1_booking_event(event_key, booking_id, from_status, to_status, source, details)
            VALUES (?, ?, 'RESERVED', 'RESERVED', 'SCHEDULER', jsonb_build_object('notificationType', ?))
            ON CONFLICT (event_key) DO NOTHING
            """, eventKey, booking.internalId(), notificationType);
        if (inserted == 1) {
            enqueueOutbox(booking, eventKey, notificationType);
            bell.reminder(booking, eventKey, notificationType);
        }
    }

    @Transactional
    public void enqueueOutbox(LockedBooking booking, String eventKey, String notificationType) {
        BookingNotice bookingNotice = notice(booking);
        enqueueOutbox(bookingNotice, eventKey, notificationType);
        if ("NO_SHOW".equals(notificationType)) bell.noShow(bookingNotice, eventKey);
    }

    private void enqueueOutbox(BookingNotice booking, String eventKey, String notificationType) {
        String subject = subject(notificationType);
        String body = body(notificationType, booking);
        enqueueOutbox(booking, eventKey, notificationType, subject, body);
    }

    private void enqueueOutbox(BookingNotice booking, String eventKey, String notificationType,
        String subject, String body) {
        outbox.enqueue(eventKey, notificationType, booking.userId(), booking.username(), null, "PENDING_CONFIGURATION",
            booking.publicId(), booking.roomCode(), booking.seatCode(), booking.startsAt(), subject, body);
    }

    private BookingNotice notice(LockedBooking booking) {
        return new BookingNotice(booking.internalId(), booking.publicId(), booking.userId(), booking.username(),
            booking.roomCode(), booking.seatCode(), booking.startsAt(), booking.endsAt());
    }

    private String subject(String type) {
        return switch (type) {
            case "PRE_START_REMINDER" -> "自习室预约即将开始";
            case "NO_CHECK_IN_REMINDER" -> "自习室预约待签到";
            case "NO_SHOW" -> "自习室预约已因未签到结束";
            case "EXTERNAL_CANCELLATION" -> "自习室预约因外部占用取消";
            default -> "自习室预约通知";
        };
    }

    private String body(String type, BookingNotice booking) {
        String time = TIME_FORMAT.format(booking.startsAt().atZoneSameInstant(SHANGHAI));
        String prefix = switch (type) {
            case "PRE_START_REMINDER" -> "你的自习室预约即将开始。";
            case "NO_CHECK_IN_REMINDER" -> "你的预约已经开始，请尽快前往房间签到。";
            case "NO_SHOW" -> "预约开始后未完成签到，系统已结束本次预约并记录一次未签到。";
            case "EXTERNAL_CANCELLATION" -> "你的预约因房间被其他业务占用而取消。";
            default -> "你的自习室预约状态已更新。";
        };
        return "%s\n房间：%s\n座位：%s\n开始时间：%s（上海时间）".formatted(
            prefix, booking.roomCode(), booking.seatCode(), time);
    }
}
