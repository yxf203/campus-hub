package edu.campus.reservation.controller;

import java.net.URI;
import java.util.List;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1UserAccessService;
import edu.campus.reservation.authorization.M1AuthorizationService;
import edu.campus.reservation.seat.SeatAdminService;
import edu.campus.reservation.seat.SeatAdminService.SeatInput;
import edu.campus.reservation.seat.SeatAdminService.SeatView;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/admin/seats")
public class M1SeatAdminController {
    private final SeatAdminService seats;
    private final M1AuthorizationService authorization;

    public M1SeatAdminController(SeatAdminService seats, M1AuthorizationService authorization) {
        this.seats = seats;
        this.authorization = authorization;
    }

    @GetMapping
    public List<SeatView> list(Authentication authentication, @RequestParam(required = false) String roomCode) {
        CurrentIdentity current = (CurrentIdentity) authentication.getPrincipal();
        M1UserAccessService.UserAccess access = authorization.requirePermission(current, "m1:seats:manage");
        if (roomCode != null && !roomCode.isBlank()) {
            authorization.requireRoomPermission(current, "m1:seats:manage", roomCode.trim());
        }
        return seats.list(access.roomScopes(), access.roles().contains("M1_ADMIN"), roomCode);
    }

    @PostMapping
    public ResponseEntity<SeatView> create(Authentication authentication, @RequestBody SeatInput input) {
        CurrentIdentity current = (CurrentIdentity) authentication.getPrincipal();
        if (input == null || input.roomCode() == null) {
            throw new edu.campus.reservation.application.M1ApiException(400, "INVALID_INPUT", "房间编码必填");
        }
        authorization.requireRoomPermission(current, "m1:seats:manage", input.roomCode().trim());
        SeatView created = seats.create(input);
        return ResponseEntity.created(URI.create("/api/v1/m1/admin/seats/" + created.seatCode())).body(created);
    }

    @PatchMapping("/{seatCode}")
    public SeatView update(Authentication authentication, @PathVariable String seatCode, @RequestBody SeatInput input) {
        CurrentIdentity current = (CurrentIdentity) authentication.getPrincipal();
        authorization.requireRoomPermission(current, "m1:seats:manage", seats.roomFor(seatCode));
        return seats.update(seatCode, input);
    }
}
