package edu.campus.reservation.controller;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.authorization.M1AuthorizationService;
import edu.campus.reservation.settings.M1SettingsService;
import edu.campus.reservation.settings.M1SettingsService.Settings;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/admin/settings")
public class M1SettingsAdminController {
    public record SettingsInput(Integer maxContinuousHours) {}

    private final M1SettingsService settings;
    private final M1AuthorizationService authorization;

    public M1SettingsAdminController(M1SettingsService settings, M1AuthorizationService authorization) {
        this.settings = settings;
        this.authorization = authorization;
    }

    @GetMapping
    public Settings get(Authentication authentication) {
        authorization.requireGlobalPermission((CurrentIdentity) authentication.getPrincipal(), "m1:rooms:manage");
        return settings.get();
    }

    @PatchMapping
    public Settings update(Authentication authentication, @RequestBody SettingsInput input) {
        authorization.requireGlobalPermission((CurrentIdentity) authentication.getPrincipal(), "m1:rooms:manage");
        return settings.update(input == null ? null : input.maxContinuousHours());
    }
}
