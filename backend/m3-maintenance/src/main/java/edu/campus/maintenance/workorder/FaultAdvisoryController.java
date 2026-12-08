package edu.campus.maintenance.workorder;

import java.util.List;
import edu.campus.maintenance.notifications.ServiceTokens;
import edu.campus.maintenance.security.Actor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FaultAdvisoryController {
    private final FaultAdvisories faults;
    private final ServiceTokens tokens;

    public FaultAdvisoryController(FaultAdvisories faults, ServiceTokens tokens) {
        this.faults = faults;
        this.tokens = tokens;
    }

    @GetMapping("/api/v1/m3/fault-advisories")
    public List<FaultAdvisories.Advisory> unresolved(@RequestParam List<String> roomCode,
        @AuthenticationPrincipal Actor actor) {
        return faults.unresolved(roomCode, actor);
    }

    @GetMapping("/api/v1/m3/internal/fault-report-events")
    public FaultAdvisories.EventPage reports(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @RequestParam(defaultValue = "0") long after, @RequestParam(defaultValue = "50") int limit) {
        tokens.source(authorization);
        return faults.reports(after, limit);
    }
}
