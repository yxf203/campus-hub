package edu.campus.reservation.controller;

import java.util.List;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1UserAccessService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1")
public class M1MeController {
    public record M1User(long id, String username, String displayName, String departmentCode,
        List<String> roles, List<String> permissions, List<String> roomScopes) {}

    private final M1UserAccessService access;

    public M1MeController(M1UserAccessService access) {
        this.access = access;
    }

    @GetMapping("/me")
    public M1User me(Authentication authentication) {
        CurrentIdentity current = (CurrentIdentity) authentication.getPrincipal();
        M1UserAccessService.UserAccess userAccess = access.findFor(current.username());
        return new M1User(current.id(), current.username(), current.displayName(), current.departmentCode(),
            userAccess.roles(), userAccess.permissions(), userAccess.roomScopes());
    }
}
