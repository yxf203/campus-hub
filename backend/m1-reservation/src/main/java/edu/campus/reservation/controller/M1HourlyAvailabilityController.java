package edu.campus.reservation.controller;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.authorization.M1AuthorizationService;
import edu.campus.reservation.availability.HourlyAvailabilityService;
import edu.campus.reservation.availability.PendingRiskService;
import org.springframework.security.core.Authentication;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/availability")
public class M1HourlyAvailabilityController {
    private final HourlyAvailabilityService availability;
    private final M1AuthorizationService authorization;
    private final PendingRiskService risks;

    public M1HourlyAvailabilityController(HourlyAvailabilityService availability, M1AuthorizationService authorization,
        PendingRiskService risks) {
        this.availability = availability;
        this.authorization = authorization;
        this.risks = risks;
    }

    @GetMapping("/hourly")
    public HourlyAvailabilityService.DayAvailability hours(Authentication authentication,
        @RequestParam LocalDate date, @RequestParam String buildingCode) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:availability:read");
        return availability.hours(identity, date, buildingCode);
    }

    @GetMapping("/seats")
    public HourlyAvailabilityService.SeatMap seats(Authentication authentication, @RequestParam LocalDate date,
        @RequestParam OffsetDateTime startsAt, @RequestParam int durationHours, @RequestParam String roomCode) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:availability:read");
        return availability.seats(identity, date, startsAt, durationHours, roomCode);
    }

    @GetMapping("/risk-day")
    public ResponseEntity<Map<String, List<PendingRiskService.RiskWindow>>> riskDay(Authentication authentication,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date, @RequestParam String buildingCode) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:availability:read");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(risks.day(identity, date, buildingCode));
    }

    @GetMapping("/risk-window")
    public ResponseEntity<PendingRiskService.Snapshot> riskWindow(Authentication authentication,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime startsAt,
        @RequestParam int durationHours, @RequestParam String roomCode) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:availability:read");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(risks.snapshot(identity, date, roomCode, startsAt, durationHours));
    }

    private CurrentIdentity currentIdentity(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof CurrentIdentity identity)) {
            throw new M1ApiException(401, "UNAUTHENTICATED", "请先登录");
        }
        return identity;
    }
}
