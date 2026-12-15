package edu.campus.reservation.availability;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class PendingRiskService {
    private static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Shanghai");
    public record RiskWindow(String roomCode, OffsetDateTime startsAt, OffsetDateTime endsAt, String status) {}
    public record Snapshot(List<RiskWindow> windows, String confirmationToken) {}

    private final PendingRiskClient client;
    private final HourlyAvailabilityService availability;
    private final byte[] secret;

    public PendingRiskService(PendingRiskClient client, HourlyAvailabilityService availability,
        @Value("${m1.security.csrf-secret:}") String secret) {
        this.client = client;
        this.availability = availability;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public Map<String, List<RiskWindow>> day(CurrentIdentity identity, LocalDate date, String buildingCode) {
        var codes = availability.hours(identity, date, buildingCode).rooms().stream()
            .map(HourlyAvailabilityService.HourlyRoom::roomCode).toList();
        OffsetDateTime start = date.atStartOfDay(CAMPUS_ZONE).toOffsetDateTime();
        OffsetDateTime end = date.plusDays(1).atStartOfDay(CAMPUS_ZONE).toOffsetDateTime();
        Map<String, List<RiskWindow>> result = new LinkedHashMap<>();
        for (int offset = 0; offset < codes.size(); offset += 100) {
            var batch = codes.subList(offset, Math.min(offset + 100, codes.size()));
            for (var window : client.lookup(batch, start, end)) {
                result.computeIfAbsent(window.roomCode(), key -> new ArrayList<>()).add(toPublic(window));
            }
        }
        return result;
    }

    public Snapshot snapshot(CurrentIdentity identity, LocalDate date, String roomCode,
        OffsetDateTime startsAt, int durationHours) {
        availability.seats(identity, date, startsAt, durationHours, roomCode);
        return lookup(identity, roomCode, startsAt, startsAt.plusHours(durationHours));
    }

    public void verify(CurrentIdentity identity, String roomCode, OffsetDateTime startsAt,
        OffsetDateTime endsAt, String confirmationToken) {
        Snapshot current = lookup(identity, roomCode, startsAt, endsAt);
        if (current.confirmationToken() != null && (confirmationToken == null || !MessageDigest.isEqual(
            current.confirmationToken().getBytes(StandardCharsets.UTF_8), confirmationToken.getBytes(StandardCharsets.UTF_8)))) {
            throw new M1ApiException(409, "M2_RISK_CONFIRMATION_REQUIRED", "该时段有整教室申请，请查看最新风险并确认后重试");
        }
    }

    private Snapshot lookup(CurrentIdentity identity, String roomCode, OffsetDateTime startsAt, OffsetDateTime endsAt) {
        var windows = client.lookup(List.of(roomCode), startsAt, endsAt).stream()
            .sorted(Comparator.comparing(window -> window.applicationId().toString())).toList();
        String token = windows.isEmpty() ? null : token(identity, roomCode, startsAt, endsAt, windows);
        return new Snapshot(windows.stream().map(PendingRiskService::toPublic).toList(), token);
    }

    private String token(CurrentIdentity identity, String roomCode, OffsetDateTime start, OffsetDateTime end,
        List<PendingRiskClient.Window> windows) {
        StringBuilder payload = new StringBuilder("M1_RISK_CONFIRMATION_V1\n").append(identity.id()).append('\n').append(roomCode).append('\n')
            .append(start.toInstant()).append('\n').append(end.toInstant()).append('\n');
        for (var window : windows) {
            payload.append(window.applicationId()).append('|').append(window.startsAt().toInstant()).append('|')
                .append(window.endsAt().toInstant()).append('|').append(window.status()).append('\n');
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Unable to sign M2 risk confirmation", failure);
        }
    }

    private static RiskWindow toPublic(PendingRiskClient.Window window) {
        return new RiskWindow(window.roomCode(), window.startsAt(), window.endsAt(), window.status());
    }
}
