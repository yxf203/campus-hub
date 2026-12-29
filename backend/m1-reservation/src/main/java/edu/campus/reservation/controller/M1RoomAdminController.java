package edu.campus.reservation.controller;

import java.net.URI;
import java.util.List;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1UserAccessService;
import edu.campus.reservation.authorization.M1AuthorizationService;
import edu.campus.reservation.room.RoomAdminService;
import edu.campus.reservation.room.RoomAdminService.RoomInput;
import edu.campus.reservation.room.RoomAdminService.RoomView;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/admin/rooms")
public class M1RoomAdminController {
    private final RoomAdminService rooms;
    private final M1AuthorizationService authorization;

    public M1RoomAdminController(RoomAdminService rooms, M1AuthorizationService authorization) {
        this.rooms = rooms;
        this.authorization = authorization;
    }

    @GetMapping
    public List<RoomView> list(Authentication authentication) {
        CurrentIdentity current = (CurrentIdentity) authentication.getPrincipal();
        M1UserAccessService.UserAccess access = authorization.requireAnyPermission(current, "m1:rooms:manage");
        return rooms.list(access.roomScopes(), access.roles().contains("M1_ADMIN"));
    }

    @PostMapping
    public ResponseEntity<RoomView> create(Authentication authentication, @RequestBody RoomInput input) {
        CurrentIdentity current = (CurrentIdentity) authentication.getPrincipal();
        authorization.requireRoomCreation(current, input.seatCount() != null);
        RoomView created = rooms.create(input);
        return ResponseEntity.created(URI.create("/api/v1/m1/admin/rooms/" + created.roomCode())).body(created);
    }

    @PatchMapping("/{roomCode}")
    public RoomView update(Authentication authentication, @PathVariable String roomCode, @RequestBody RoomInput input) {
        CurrentIdentity current = (CurrentIdentity) authentication.getPrincipal();
        authorization.requireRoomPermission(current, "m1:rooms:manage", roomCode);
        return rooms.update(roomCode, input);
    }
}
