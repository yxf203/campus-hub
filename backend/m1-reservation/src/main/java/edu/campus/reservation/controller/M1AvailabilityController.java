package edu.campus.reservation.controller;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.authorization.M1AuthorizationService;
import edu.campus.reservation.availability.AvailabilityService;
import edu.campus.reservation.availability.AvailabilityService.RoomAvailability;
import edu.campus.reservation.availability.AvailabilityService.SeatAvailability;
import edu.campus.reservation.booking.BookingLifecycleService;
import edu.campus.reservation.booking.DailyCheckInCode;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1")
public class M1AvailabilityController {
    private final AvailabilityService availability;
    private final M1AuthorizationService authorization;
    private final BookingLifecycleService lifecycle;

    public M1AvailabilityController(AvailabilityService availability, BookingLifecycleService lifecycle,
        M1AuthorizationService authorization) {
        this.availability = availability;
        this.lifecycle = lifecycle;
        this.authorization = authorization;
    }

    @GetMapping("/rooms")
    public List<RoomAvailability> rooms(
        Authentication authentication,
        @RequestParam("date") LocalDate date,
        @RequestParam OffsetDateTime startsAt,
        @RequestParam int durationHours
    ) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:availability:read");
        return availability.rooms(identity, date, startsAt, durationHours);
    }

    @GetMapping("/seats")
    public List<SeatAvailability> seats(
        Authentication authentication,
        @RequestParam("date") LocalDate date,
        @RequestParam OffsetDateTime startsAt,
        @RequestParam int durationHours,
        @RequestParam(name = "roomCode", required = false) String roomCode,
        @RequestParam(name = "outletType", required = false) String outletType
    ) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:availability:read");
        return availability.seats(identity, date, startsAt, durationHours, roomCode, outletType);
    }

    @GetMapping("/rooms/{roomCode}/daily-code")
    public DailyCheckInCode.DailyCode dailyCode(Authentication authentication,
        @org.springframework.web.bind.annotation.PathVariable String roomCode) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requireRoomPermission(identity, "m1:checkin-code:read", roomCode);
        return lifecycle.dailyCode(roomCode);
    }

    private CurrentIdentity currentIdentity(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof CurrentIdentity identity)) {
            throw new M1ApiException(401, "UNAUTHENTICATED", "请先登录");
        }
        return identity;
    }
}
