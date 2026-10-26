package edu.campus.maintenance;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import edu.campus.maintenance.escalation.EscalationService;
import edu.campus.maintenance.notifications.NotificationDeliveryService;
import edu.campus.maintenance.integration.HttpEndpoint;

class Member6BoundaryTest {
    @Test void unfinishedServicesNeverPretendToSucceed() {
        assertEquals(501, assertThrows(ApiException.class, () -> new EscalationService().escalateOverdue(Instant.now())).status());
        var service = new NotificationDeliveryService();
        assertEquals(501, assertThrows(ApiException.class, () -> service.enqueue(null)).status());
        assertEquals(501, assertThrows(ApiException.class, () -> service.deliverPending(50)).status());
    }
    @Test void serviceCredentialsCannotBeForwardedToInsecureOrAmbiguousOrigins() {
        for (String origin : new String[]{"http://example.com", "https://user:password@example.com", "https://example.com?token=secret", "https://example.com/base"})
            assertThrows(IllegalArgumentException.class, () -> HttpEndpoint.origin(origin));
        assertEquals("https://example.com", HttpEndpoint.origin("https://example.com/").toString());
    }
}
