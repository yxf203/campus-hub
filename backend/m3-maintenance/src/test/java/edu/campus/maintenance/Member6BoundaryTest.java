package edu.campus.maintenance;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import edu.campus.maintenance.integration.HttpEndpoint;
import edu.campus.maintenance.notifications.ServiceTokens;

class Member6BoundaryTest {
    @Test void notificationServiceCredentialsAreIndependentAndCannotBeGuessed() {
        String m1 = "m1-test-service-token-at-least-32-bytes";
        String m2 = "m2-test-service-token-at-least-32-bytes";
        String ops = "ops-test-service-token-at-least-32-bytes";
        var tokens = new ServiceTokens(m1, m2, ops);
        assertEquals("M1", tokens.source("Bearer " + m1));
        assertEquals("M2", tokens.source("Bearer " + m2));
        assertEquals("*", tokens.retrySource("Bearer " + ops));
        assertEquals(403, assertThrows(ApiException.class, () -> tokens.source("Bearer " + ops)).status());
        assertEquals(403, assertThrows(ApiException.class, () -> tokens.source(null)).status());
        assertEquals(403, assertThrows(ApiException.class, () -> tokens.source("Bearer wrong")).status());
        assertEquals(403, assertThrows(ApiException.class, () -> tokens.source(m1)).status());
        assertEquals(403, assertThrows(ApiException.class, () -> new ServiceTokens("", "", "").source("Bearer " + m1)).status());
        assertThrows(IllegalStateException.class, () -> new ServiceTokens("too-short", m2, ""));
        assertThrows(IllegalStateException.class, () -> new ServiceTokens(m1, m1, ""));
        assertThrows(IllegalStateException.class, () -> new ServiceTokens(m1, m2, m1));
    }
    @Test void serviceCredentialsCannotBeForwardedToInsecureOrAmbiguousOrigins() {
        for (String origin : new String[]{"http://example.com", "https://user:password@example.com", "https://example.com?token=secret", "https://example.com/base"})
            assertThrows(IllegalArgumentException.class, () -> HttpEndpoint.origin(origin));
        assertEquals("https://example.com", HttpEndpoint.origin("https://example.com/").toString());
    }
}
