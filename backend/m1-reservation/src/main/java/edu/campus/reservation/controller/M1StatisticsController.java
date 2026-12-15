package edu.campus.reservation.controller;

import java.time.LocalDate;
import java.util.List;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1UserAccessService.UserAccess;
import edu.campus.reservation.authorization.M1AuthorizationService;
import edu.campus.reservation.statistics.StatisticsService;
import edu.campus.reservation.statistics.StatisticsService.StatisticsRow;
import edu.campus.reservation.statistics.StatisticsRepository.RoomInfo;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/admin/statistics")
public class M1StatisticsController {
    private final StatisticsService statistics;
    private final M1AuthorizationService authorization;

    public M1StatisticsController(StatisticsService statistics, M1AuthorizationService authorization) {
        this.statistics = statistics;
        this.authorization = authorization;
    }

    @GetMapping
    public List<StatisticsRow> list(Authentication authentication, @RequestParam LocalDate from,
        @RequestParam LocalDate to, @RequestParam(required = false) String roomCode,
        @RequestParam(required = false) String buildingCode) {
        UserAccess access = authorization.requirePermission((CurrentIdentity) authentication.getPrincipal(),
            "m1:statistics:read");
        return statistics.list(from, to, roomCode, buildingCode, access.roomScopes(), access.roles().contains("M1_ADMIN"));
    }

    @GetMapping("/rooms")
    public List<RoomInfo> rooms(Authentication authentication, @RequestParam(required = false) String buildingCode) {
        UserAccess access = authorization.requirePermission((CurrentIdentity) authentication.getPrincipal(),
            "m1:statistics:read");
        return statistics.rooms(buildingCode, access.roomScopes(), access.roles().contains("M1_ADMIN"));
    }
}
