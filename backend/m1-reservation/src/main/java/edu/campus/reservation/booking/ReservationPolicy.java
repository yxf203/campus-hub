package edu.campus.reservation.booking;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.settings.M1SettingsService;
import org.springframework.stereotype.Service;

@Service
public class ReservationPolicy {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final Clock clock;
    private final M1SettingsService settings;

    public ReservationPolicy(Clock clock, M1SettingsService settings) {
        this.clock = clock;
        this.settings = settings;
    }

    public ReservationWindow forSearch(LocalDate date, OffsetDateTime startsAt, int durationHours) {
        if (date == null || startsAt == null) throw invalid("营业日期和开始时间必填");
        validateDuration(durationHours);
        OffsetDateTime endsAt = startsAt.plusHours(durationHours);
        ReservationWindow window = window(startsAt, endsAt, durationHours);
        if (!date.equals(window.localDate())) throw invalid("营业日期必须与上海本地开始日期一致");
        return window;
    }

    public ReservationWindow forBooking(OffsetDateTime startsAt, OffsetDateTime endsAt) {
        if (startsAt == null || endsAt == null) throw invalid("预约开始和结束时间必填");
        Duration duration = Duration.between(startsAt.toInstant(), endsAt.toInstant());
        if (duration.isNegative() || duration.isZero() || duration.getNano() != 0
            || duration.getSeconds() % 3600 != 0) {
            throw invalid("预约必须为整小时且结束时间晚于开始时间");
        }
        long hours = duration.toHours();
        if (hours > Integer.MAX_VALUE) throw invalid("预约时长无效");
        validateDuration((int) hours);
        return window(startsAt, endsAt, (int) hours);
    }

    private ReservationWindow window(OffsetDateTime startsAt, OffsetDateTime endsAt, int durationHours) {
        ZonedDateTime localStart = startsAt.atZoneSameInstant(BUSINESS_ZONE);
        ZonedDateTime localEnd = endsAt.atZoneSameInstant(BUSINESS_ZONE);
        if (!startsAt.toInstant().isAfter(clock.instant())) throw invalid("预约开始时间必须晚于当前时间");
        if (localStart.getMinute() != 0 || localStart.getSecond() != 0 || localStart.getNano() != 0
            || localEnd.getMinute() != 0 || localEnd.getSecond() != 0 || localEnd.getNano() != 0) {
            throw invalid("预约开始和结束时间必须落在整点");
        }
        if (!localStart.toLocalDate().equals(localEnd.toLocalDate())) {
            throw invalid("预约时间必须处于同一上海营业日内");
        }
        int maximum = settings.get().maxContinuousHours();
        if (durationHours > maximum) throw invalid("预约时长不能超过当前设置的最大连续时长");
        return new ReservationWindow(startsAt.toInstant(), endsAt.toInstant(), localStart.toLocalDate(),
            localStart.toLocalTime(), localEnd.toLocalTime(), durationHours);
    }

    private void validateDuration(int durationHours) {
        if (durationHours < 1 || durationHours > 24) throw invalid("预约时长必须为 1–24 小时");
        if (durationHours > settings.get().maxContinuousHours()) {
            throw invalid("预约时长不能超过当前设置的最大连续时长");
        }
    }

    private M1ApiException invalid(String message) {
        return new M1ApiException(400, "INVALID_INPUT", message);
    }
}
