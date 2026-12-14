package edu.campus.approval.workflow;

import java.security.Principal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/m2/approval")
public class ApprovalController {
    private final ApprovalWorkflow service;
    public ApprovalController(ApprovalWorkflow service) { this.service=service; }
    @GetMapping("/tasks") public Object tasks(Principal p,@RequestParam(defaultValue="PENDING") String status,
        @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {
        return service.tasks(p,status,page,pageSize);
    }
    @GetMapping("/tasks/{id}") public Object detail(Principal p,@PathVariable UUID id) { return service.detail(p,id); }
    public record Decision(String decision,String comment,UUID requestId) {}
    @PostMapping("/tasks/{id}/decision") public Object decide(Principal p,@PathVariable UUID id,@RequestBody Decision input) {
        return service.decide(p,id,input);
    }
    @GetMapping("/applications") public Object own(Principal p,@RequestParam(defaultValue="1") int page,
        @RequestParam(defaultValue="20") int pageSize,@RequestParam(defaultValue="ALL") String status,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate submittedFrom,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate submittedTo,
        @RequestParam(required=false) String roomKeyword) {
        return service.own(p,page,pageSize,status,submittedFrom,submittedTo,roomKeyword);
    }
    @GetMapping("/applications/{id}") public Object ownDetail(Principal p,@PathVariable UUID id) { return service.ownDetail(p,id); }
    public record Withdrawal(UUID requestId,String reason) {}
    @PostMapping("/applications/{id}/withdraw") public Object withdraw(Principal p,@PathVariable UUID id,@RequestBody Withdrawal input) {
        return service.withdraw(p,id,input);
    }
}
