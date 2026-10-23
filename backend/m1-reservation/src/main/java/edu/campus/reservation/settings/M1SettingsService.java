package edu.campus.reservation.settings;

import edu.campus.reservation.application.M1ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class M1SettingsService {
    public record Settings(int maxContinuousHours) {}

    private final JdbcTemplate db;

    public M1SettingsService(JdbcTemplate db) {
        this.db = db;
    }

    public Settings get() {
        return new Settings(db.queryForObject(
            "SELECT max_continuous_hours FROM m1_settings WHERE singleton_id = 1", Integer.class));
    }

    public Settings update(Integer maxContinuousHours) {
        if (maxContinuousHours == null || maxContinuousHours < 1 || maxContinuousHours > 24) {
            throw new M1ApiException(400, "INVALID_INPUT", "最大连续预约时长必须为 1–24 小时");
        }
        db.update("UPDATE m1_settings SET max_continuous_hours = ?, updated_at = now() WHERE singleton_id = 1",
            maxContinuousHours);
        return get();
    }
}
