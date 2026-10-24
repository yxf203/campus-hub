package edu.campus.reservation.controller;

import java.net.URI;
import java.util.List;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1UserAccessService;
import edu.campus.reservation.authorization.M1AuthorizationService;
import edu.campus.reservation.authorization.RoleAdminService;
import edu.campus.reservation.authorization.RoleAdminService.RoleAssignment;
import edu.campus.reservation.authorization.RoleAdminService.RoleAssignmentInput;
import edu.campus.reservation.authorization.RoleAdminService.RoleCatalog;
import edu.campus.reservation.authorization.RoleAdminService.RoleInput;
import edu.campus.reservation.authorization.RoleAdminService.RoleView;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/admin")
public class M1RoleAdminController {
    private final RoleAdminService roles;
    private final M1AuthorizationService authorization;

    public M1RoleAdminController(RoleAdminService roles, M1AuthorizationService authorization) {
        this.roles = roles;
        this.authorization = authorization;
    }

    @GetMapping("/roles")
    public RoleCatalog catalog(Authentication authentication) {
        authorization.requireGlobalPermission(current(authentication), "m1:roles:manage");
        return roles.catalog();
    }

    @PostMapping("/roles")
    public ResponseEntity<RoleView> create(Authentication authentication, @RequestBody RoleInput input) {
        authorization.requireGlobalPermission(current(authentication), "m1:roles:manage");
        RoleView created = roles.createRole(input);
        return ResponseEntity.created(URI.create("/api/v1/m1/admin/roles/" + created.code())).body(created);
    }

    @GetMapping("/role-assignments")
    public List<RoleAssignment> assignments(Authentication authentication) {
        M1UserAccessService.UserAccess access = authorization.requirePermission(current(authentication), "m1:roles:manage");
        boolean globalAdmin = access.roles().contains("M1_ADMIN");
        return roles.assignments(access.roomScopes(), globalAdmin);
    }

    @PutMapping("/role-assignments")
    public RoleAssignment assign(Authentication authentication, @RequestBody RoleAssignmentInput input) {
        CurrentIdentity current = current(authentication);
        M1UserAccessService.UserAccess access = authorization.requirePermission(current, "m1:roles:manage");
        boolean globalAdmin = access.roles().contains("M1_ADMIN");
        return roles.assign(input, current.username(), globalAdmin, access.roomScopes());
    }

    private CurrentIdentity current(Authentication authentication) {
        return (CurrentIdentity) authentication.getPrincipal();
    }
}
