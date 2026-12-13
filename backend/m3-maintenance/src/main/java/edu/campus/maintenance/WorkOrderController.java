package edu.campus.maintenance;

import java.util.*;
import edu.campus.maintenance.acceptance.AcceptanceService;
import edu.campus.maintenance.security.*;
import edu.campus.maintenance.workorder.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/m3")
public class WorkOrderController {
    private final WorkOrderService orders;
    private final AccessPolicy access;
    private final M3Csrf csrf;
    private final AcceptanceService acceptance;
    private final String revision;
    public WorkOrderController(WorkOrderService orders, AccessPolicy access, M3Csrf csrf, AcceptanceService acceptance,
        @Value("${app.revision:local-dev}") String revision) {
        this.orders = orders; this.access = access; this.csrf = csrf; this.acceptance = acceptance; this.revision = revision;
    }
    @GetMapping("/health") public Map<String, String> health() { return Map.of("status", "UP"); }
    @GetMapping("/version") public Map<String, String> version() { return Map.of("version", "0.1.0", "revision", revision); }
    @GetMapping("/csrf") public Map<String, String> csrf(HttpServletRequest req) {
        return Map.of("headerName", "X-M3-CSRF", "token", csrf.issue((String) req.getAttribute("m3Session")));
    }
    @GetMapping("/me") public Map<String, Object> me(@AuthenticationPrincipal Actor actor) {
        return Map.of("identity", actor, "scopes", access.scopes(actor), "canReport", access.mayReport(actor), "capabilities", Map.of("acceptance", true, "escalation", true, "notifications", true));
    }
    @GetMapping("/rooms") public List<WorkOrderService.Room> rooms(@AuthenticationPrincipal Actor actor) { return orders.rooms(actor); }
    @GetMapping("/technicians") public List<String> technicians(@RequestParam String roomCode, @AuthenticationPrincipal Actor actor) { return orders.technicians(roomCode, actor); }
    @GetMapping("/assignees")
    public WorkOrderService.Assignees assignees(@RequestParam String roomCode, @AuthenticationPrincipal Actor actor) {
        return orders.assignees(roomCode, actor);
    }
    @GetMapping("/work-orders") public List<WorkOrder> list(@AuthenticationPrincipal Actor actor,
        @RequestParam(defaultValue="50") int limit, @RequestParam(defaultValue="0") int offset,
        @RequestParam(defaultValue="false") boolean awaitingMyAcceptance) {
        return orders.list(actor, limit, offset, awaitingMyAcceptance);
    }
    @PostMapping("/work-orders") public WorkOrder report(@Valid @RequestBody WorkOrderService.Report input,
        @RequestHeader("Idempotency-Key") String key, @AuthenticationPrincipal Actor actor) { return orders.report(input, key, actor); }
    @GetMapping("/work-orders/{id}") public WorkOrderService.Detail detail(@PathVariable UUID id, @AuthenticationPrincipal Actor actor) { return orders.detail(id, actor); }
    @PostMapping("/work-orders/{id}/assign") public WorkOrder assign(@PathVariable UUID id,
        @Valid @RequestBody WorkOrderService.Assignment input, @AuthenticationPrincipal Actor actor) { return orders.assign(id, input, actor); }
    @PostMapping("/work-orders/{id}/start") public WorkOrder start(@PathVariable UUID id,
        @Valid @RequestBody WorkOrderService.Change input, @AuthenticationPrincipal Actor actor) { return orders.start(id, input, actor); }
    @PostMapping("/work-orders/{id}/repair-notes") public WorkOrder note(@PathVariable UUID id,
        @Valid @RequestBody WorkOrderService.RepairNote input, @AuthenticationPrincipal Actor actor) { return orders.addRepairNote(id, input, actor); }
    @PostMapping("/work-orders/{id}/submit") public WorkOrder submit(@PathVariable UUID id,
        @Valid @RequestBody WorkOrderService.Change input, @AuthenticationPrincipal Actor actor) { return orders.submit(id, input, actor); }
    @PostMapping("/work-orders/{id}/cancel") public WorkOrder cancel(@PathVariable UUID id,
        @Valid @RequestBody WorkOrderService.Change input, @AuthenticationPrincipal Actor actor) { return orders.cancel(id, input, actor); }
    @PostMapping("/work-orders/{id}/sync/retry") public WorkOrder retry(@PathVariable UUID id, @AuthenticationPrincipal Actor actor) { return orders.retry(id, actor); }
    @PostMapping("/work-orders/{id}/acceptance") public WorkOrder accept(@PathVariable UUID id,
        @Valid @RequestBody AcceptanceService.Decision input, @AuthenticationPrincipal Actor actor) {
        return acceptance.acceptAndEvaluate(id, input, actor);
    }
    @PostMapping("/work-orders/{id}/rating") public WorkOrder rate(@PathVariable UUID id,
        @Valid @RequestBody AcceptanceService.Rating input, @AuthenticationPrincipal Actor actor) {
        return acceptance.rate(id, input, actor);
    }
    @GetMapping("/todos/summary") public Map<String, Object> todos(@AuthenticationPrincipal Actor actor) {
        return Map.of("todoCount", orders.todoCount(actor));
    }
}
