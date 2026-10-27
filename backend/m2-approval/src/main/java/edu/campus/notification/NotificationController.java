package edu.campus.notification;

import java.security.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class NotificationController {
    private final NotificationService service;private final Map<String,String> tokens;
    public NotificationController(NotificationService service,@Value("${D_NOTIFICATION_M1_TOKEN:}") String m1,
        @Value("${D_NOTIFICATION_M2_TOKEN:}") String m2,@Value("${D_NOTIFICATION_M3_TOKEN:}") String m3) {
        this.service=service;this.tokens=Map.of("M1",m1,"M2",m2,"M3",m3);
    }
    @GetMapping("/api/v1/notifications")
    public Object list(Principal p,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize,@RequestParam(defaultValue="false") boolean unreadOnly) { return service.list(p,page,pageSize,unreadOnly); }
    @GetMapping("/api/v1/notifications/summary") public Object summary(Principal p) { return service.summary(p); }
    @PostMapping("/api/v1/notifications/{id}/read")
    public ResponseEntity<Void> read(Principal p,@PathVariable UUID id) { service.read(p,id);return ResponseEntity.noContent().build(); }
    @PostMapping("/api/v1/internal/notifications/{source}")
    public ResponseEntity<?> create(@PathVariable String source,@RequestHeader(value="Authorization",required=false) String auth,@RequestBody NotificationService.Command input) {
        String expected=tokens.getOrDefault(source,"");String actual=auth!=null&&auth.startsWith("Bearer ")?auth.substring(7):"";
        if(expected.isBlank()||!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),actual.getBytes(StandardCharsets.UTF_8)))
            throw new NotificationException(401,"INVALID_SERVICE_CREDENTIAL","服务凭据无效");
        return ResponseEntity.accepted().body(Map.of("deliveryId",service.enqueue(source,input)));
    }
}
