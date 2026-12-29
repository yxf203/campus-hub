package edu.campus.reservation.controller;

import java.util.List;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.authorization.M1AuthorizationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/buildings")
public class M1BuildingController {
    public record Building(String buildingCode, String buildingName) {}

    private final JdbcTemplate db;
    private final M1AuthorizationService authorization;

    public M1BuildingController(JdbcTemplate db, M1AuthorizationService authorization) {
        this.db = db;
        this.authorization = authorization;
    }

    @GetMapping
    public List<Building> list(Authentication authentication) {
        authorization.requireAnyPermission((CurrentIdentity) authentication.getPrincipal(),
            "m1:availability:read", "m1:rooms:create", "m1:rooms:manage", "m1:statistics:read");
        return db.query("SELECT building_code, building_name FROM campus_building ORDER BY building_code",
            (rs, row) -> new Building(rs.getString("building_code"), rs.getString("building_name")));
    }
}
