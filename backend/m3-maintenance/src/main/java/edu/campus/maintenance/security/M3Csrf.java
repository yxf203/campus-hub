package edu.campus.maintenance.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class M3Csrf {
    private static final long TTL = 900_000;
    private final byte[] secret;
    private final Clock clock;
    public M3Csrf(@Value("${m3.csrf-secret:}") String secret, Clock clock) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8); this.clock = clock;
        if (this.secret.length < 32) throw new IllegalStateException("M3_CSRF_SECRET must contain at least 32 bytes");
    }
    public String issue(String session) {
        String expires = Long.toString(clock.millis() + TTL);
        return expires + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sign(session, expires));
    }
    public boolean valid(String session, String token) {
        if (token == null || token.length() > 200) return false;
        String[] parts = token.split("\\.", -1);
        if (parts.length != 2) return false;
        try {
            long remaining = Long.parseLong(parts[0]) - clock.millis();
            return remaining > 0 && remaining <= TTL
                && MessageDigest.isEqual(sign(session, parts[0]), Base64.getUrlDecoder().decode(parts[1]));
        } catch (IllegalArgumentException e) { return false; }
    }
    private byte[] sign(String session, String expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(("campus-m3-csrf\n" + session + "\n" + expires).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { throw new IllegalStateException("Cannot sign M3 request token", e); }
    }
}
