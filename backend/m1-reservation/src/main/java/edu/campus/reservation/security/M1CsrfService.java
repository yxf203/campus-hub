package edu.campus.reservation.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class M1CsrfService {
    public record IssuedToken(String token, Instant expiresAt) {}

    private static final Duration MAX_TTL = Duration.ofMinutes(15);
    private final byte[] secret;
    private final Duration ttl;
    private final Clock clock;

    public M1CsrfService(
        @Value("${m1.security.csrf-secret:}") String secret,
        @Value("${m1.security.csrf-ttl:15m}") Duration ttl,
        Clock clock
    ) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        if (this.secret.length < 32) {
            throw new IllegalStateException("M1_CSRF_SECRET must contain at least 32 bytes");
        }
        if (ttl.isNegative() || ttl.toMillis() < 1 || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalStateException("M1 CSRF token lifetime must be between 1ms and 15 minutes");
        }
        this.ttl = ttl;
        this.clock = clock;
    }

    public IssuedToken issue(String sessionCookie) {
        if (sessionCookie == null || sessionCookie.isBlank()) {
            throw new IllegalArgumentException("An authenticated SESSION cookie is required");
        }
        long expiryMillis = clock.millis() + ttl.toMillis();
        String expiry = Long.toString(expiryMillis);
        String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(sign(sessionCookie, expiry));
        return new IssuedToken(expiry + "." + signature, Instant.ofEpochMilli(expiryMillis));
    }

    public boolean isValid(String sessionCookie, String token) {
        if (sessionCookie == null || sessionCookie.isBlank() || token == null || token.length() > 256) return false;
        String[] parts = token.split("\\.", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) return false;
        try {
            long expiryMillis = Long.parseLong(parts[0]);
            long now = clock.millis();
            if (expiryMillis <= now || expiryMillis - now > ttl.toMillis()) return false;
            byte[] supplied = Base64.getUrlDecoder().decode(parts[1]);
            return MessageDigest.isEqual(sign(sessionCookie, parts[0]), supplied);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private byte[] sign(String sessionCookie, String expiry) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(("campus-m1-csrf\n" + sessionCookie + "\n" + expiry).getBytes(StandardCharsets.UTF_8));
        } catch (Exception failure) {
            throw new IllegalStateException("M1 CSRF signing is unavailable", failure);
        }
    }
}
