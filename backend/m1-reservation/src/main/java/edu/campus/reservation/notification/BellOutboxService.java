package edu.campus.reservation.notification;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import edu.campus.reservation.notification.NotificationOutboxService.BookingNotice;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists a complete D request in the transaction that established the underlying fact. */
@Service
public class BellOutboxService {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.of("Asia/Shanghai"));
    private final JdbcTemplate db;
    private final Clock clock;

    public BellOutboxService(JdbcTemplate db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void success(BookingNotice booking, OffsetDateTime occurredAt) {
        enqueue(booking, "BOOKING_CREATED:" + booking.publicId(), "M1_BOOKING_SUCCESS", "座位预约成功",
            details(booking) + "。预约已保存，请在我的预约中查看。", activePath(booking), occurredAt);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reminder(BookingNotice booking, String eventKey, String type) {
        OffsetDateTime now = now();
        String message;
        String title;
        String bellType;
        if ("PRE_START_REMINDER".equals(type)) {
            title = "座位预约即将开始";
            bellType = "M1_PRE_START_REMINDER";
            message = "。请在 " + format(booking.startsAt().minusMinutes(15)) + " 至 "
                + format(booking.startsAt().plusMinutes(15)) + "（北京时间，不含截止时刻）签到。";
        } else if ("NO_CHECK_IN_REMINDER".equals(type)) {
            // A late scheduler catch-up still preserves the pre-existing mail flow, but must not
            // ask a bell recipient to check in after the window has already closed.
            if (!now.isBefore(booking.startsAt().plusMinutes(15))) return;
            title = "座位预约待签到";
            bellType = "M1_NO_CHECK_IN_REMINDER";
            message = "。尚未签到，请在 " + format(booking.startsAt().plusMinutes(15))
                + "（北京时间）前完成签到。";
        } else {
            throw new IllegalArgumentException("Unknown M1 reminder type");
        }
        enqueue(booking, eventKey, bellType, title, details(booking) + message,
            noCheckInPath(booking, type), now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void noShow(BookingNotice booking, String eventKey) {
        enqueue(booking, eventKey, "M1_NO_SHOW", "座位预约已爽约",
            details(booking) + "。因未在截止前签到，预约已记为爽约，座位已释放，可在预约历史中核对。",
            "/app/m1/bookings/history", now());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void externalCancellation(BookingNotice booking, String eventKey, String source, String reason) {
        String cause = "M2".equals(source) ? "整教室占用" : "该时段教室停用";
        enqueue(booking, eventKey, "M1_EXTERNAL_CANCELLATION", "座位预约因场地调整取消",
            details(booking) + "。因" + cause + "（" + reason + "），该预约已取消，本次不计个人爽约，请重新选择座位。",
            "/app/m1/bookings/history", now());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void fault(BookingNotice booking, String eventId, String summary, OffsetDateTime occurredAt) {
        String fault = summary.length() <= 500 ? summary : summary.substring(0, 500);
        enqueue(booking, eventId + ":" + booking.publicId(), "M1_RESERVATION_FAULT", "预约教室有新报修",
            booking.roomCode() + " 新增报修：" + fault + "。" + details(booking)
                + "。报修登记时预约仍有效，当前状态和未解决问题请查看本人预约详情。",
            activePath(booking), occurredAt);
    }

    private void enqueue(BookingNotice booking, String eventKey, String type, String title, String content,
        String targetPath, OffsetDateTime occurredAt) {
        db.update("""
            INSERT INTO m1_bell_notification(id,booking_id,event_key,recipient_id,type,title,content,
                object_type,object_id,target_path,occurred_at,original_ends_at,available_at)
            VALUES (?,?,?,?,?,?,?,'BOOKING',?,?,?,?,?)
            ON CONFLICT (event_key,recipient_id,type) DO NOTHING
            """, UUID.randomUUID(), booking.internalId(), eventKey, booking.userId(), type, title, content,
            booking.publicId().toString(), targetPath, occurredAt, booking.endsAt(), now());
    }

    private static String details(BookingNotice booking) {
        return "房间：%s，座位：%s，时段：%s 至 %s（北京时间），预约编号：%s".formatted(
            booking.roomCode(), booking.seatCode(), format(booking.startsAt()), format(booking.endsAt()),
            booking.publicId());
    }

    private static String format(OffsetDateTime time) { return TIME.format(time); }
    private static String activePath(BookingNotice booking) { return "/app/m1/bookings/" + booking.publicId(); }
    private static String noCheckInPath(BookingNotice booking, String type) {
        return activePath(booking) + ("NO_CHECK_IN_REMINDER".equals(type) ? "/check-in" : "");
    }
    private OffsetDateTime now() { return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC); }
}
