package edu.campus.reservation.booking;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class DailyCheckInCode {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public record DailyCode(String roomCode, String code, LocalDate localDate) {}

    private final byte[] secret;
    private final Clock clock;

    public DailyCheckInCode(@Value("${m1.checkin.hmac-secret:}") String secret, Clock clock) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        if (this.secret.length < 32) {
            throw new IllegalStateException("M1_CHECKIN_HMAC_SECRET must contain at least 32 UTF-8 bytes");
        }
        this.clock = clock;
    }

    public DailyCode forToday(String roomCode) {
        LocalDate date = LocalDate.now(clock.withZone(ZONE));
        return new DailyCode(roomCode, codeFor(roomCode, date), date);
    }

    public String codeFor(String roomCode, LocalDate localDate) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] digest = mac.doFinal((roomCode + "\n" + localDate).getBytes(StandardCharsets.UTF_8));
            int offset = digest[digest.length - 1] & 0x0f;
            long binary = ((digest[offset] & 0x7fL) << 24)
                | ((digest[offset + 1] & 0xffL) << 16)
                | ((digest[offset + 2] & 0xffL) << 8)
                | (digest[offset + 3] & 0xffL);
            return "%06d".formatted(binary % 1_000_000);
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", unavailable);
        }
    }
}
