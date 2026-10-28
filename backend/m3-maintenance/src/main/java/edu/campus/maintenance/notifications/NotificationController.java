package edu.campus.maintenance.notifications;

import java.util.Map;
import java.util.UUID;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Restricted service API for M1/M2 notification intents. It is not a browser API: the caller must
 * present an independent service token and cannot choose its source or recipient email address.
 */
@RestController
@RequestMapping("/api/v1/m3/internal/notifications")
public class NotificationController {
    private final NotificationDeliveryService notifications;
    private final ServiceTokens tokens;
    public NotificationController(NotificationDeliveryService notifications, ServiceTokens tokens) {
        this.notifications = notifications; this.tokens = tokens;
    }
    @PostMapping
    public ResponseEntity<Map<String, Object>> accept(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody NotificationDeliveryService.NotificationIntent intent) {
        String source = tokens.source(authorization);
        UUID id = notifications.enqueueFromService(source, intent);
        // Persisted only. The caller must not treat this response as proof of delivery.
        return ResponseEntity.accepted().body(Map.<String, Object>of("id", id, "state", "PERSISTED"));
    }
    @PostMapping("/{id}/retry")
    public Map<String, Object> retry(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @PathVariable UUID id) {
        String source = tokens.retrySource(authorization);
        notifications.retry(id, source);
        return Map.<String, Object>of("id", id, "state", "PENDING");
    }
}
