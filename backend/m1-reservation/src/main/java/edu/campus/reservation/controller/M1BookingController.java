package edu.campus.reservation.controller;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.authorization.M1AuthorizationService;
import edu.campus.reservation.booking.BookingService;
import edu.campus.reservation.booking.BookingService.CreateBookingRequest;
import edu.campus.reservation.booking.BookingLifecycleService;
import edu.campus.reservation.booking.BookingLifecycleService.CheckInOutcome;
import edu.campus.reservation.booking.BookingView;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/bookings")
public class M1BookingController {
    private final BookingService bookings;
    private final BookingLifecycleService lifecycle;
    private final M1AuthorizationService authorization;

    public M1BookingController(BookingService bookings, BookingLifecycleService lifecycle,
        M1AuthorizationService authorization) {
        this.bookings = bookings;
        this.lifecycle = lifecycle;
        this.authorization = authorization;
    }

    @PostMapping
    public ResponseEntity<BookingView> create(Authentication authentication, @RequestBody CreateBookingRequest input) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:booking:create");
        BookingView created = bookings.create(identity, input);
        return ResponseEntity.created(URI.create("/api/v1/m1/bookings/" + created.id())).body(created);
    }

    @GetMapping("/mine")
    public List<BookingView> mine(Authentication authentication, @RequestParam(defaultValue = "false") boolean history) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:booking:self:read");
        return lifecycle.mine(identity, history);
    }

    @GetMapping("/{bookingId}")
    public BookingView detail(Authentication authentication, @PathVariable UUID bookingId) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:booking:self:read");
        return lifecycle.detail(identity, bookingId);
    }

    @PostMapping("/{bookingId}/cancel")
    public BookingView cancel(Authentication authentication, @PathVariable UUID bookingId) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:booking:self:cancel");
        return lifecycle.cancel(identity, bookingId);
    }

    public record CheckInRequest(String dailyCode) {}

    @PostMapping("/{bookingId}/check-in")
    public BookingView checkIn(Authentication authentication, @PathVariable UUID bookingId,
        @RequestBody CheckInRequest input) {
        CurrentIdentity identity = currentIdentity(authentication);
        authorization.requirePermission(identity, "m1:booking:self:check-in");
        CheckInOutcome outcome = lifecycle.checkIn(identity, bookingId, input == null ? null : input.dailyCode());
        if (outcome.succeeded()) return outcome.booking();
        throw new M1ApiException(outcome.status(), outcome.code(), outcome.message(), outcome.retryAfterSeconds());
    }

    private CurrentIdentity currentIdentity(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof CurrentIdentity identity)) {
            throw new M1ApiException(401, "UNAUTHENTICATED", "请先登录");
        }
        return identity;
    }
}
