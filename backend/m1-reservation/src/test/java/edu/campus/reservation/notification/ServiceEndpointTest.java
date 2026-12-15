package edu.campus.reservation.notification;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import org.junit.jupiter.api.Test;

class ServiceEndpointTest {
    @Test
    void permitsHttpsAndOnlyLoopbackHttpWithoutUrlCredentialsQueryOrFragment() {
        assertNull(ServiceEndpoint.parse(""));
        assertEquals(URI.create("https://d.example.test/api/v1/internal/notifications/M1"),
            ServiceEndpoint.parse("https://d.example.test/api/v1/internal/notifications/M1"));
        assertNotNull(ServiceEndpoint.parse("http://127.0.0.1:8080/api"));
        assertNotNull(ServiceEndpoint.parse("http://localhost:8080/api"));
        assertThrows(IllegalArgumentException.class, () -> ServiceEndpoint.parse("http://d.example.test/api"));
        assertThrows(IllegalArgumentException.class, () -> ServiceEndpoint.parse("https://user:secret@d.example.test/api"));
        assertThrows(IllegalArgumentException.class, () -> ServiceEndpoint.parse("https://d.example.test/api?token=secret"));
        assertThrows(IllegalArgumentException.class, () -> ServiceEndpoint.parse("https://d.example.test/api#fragment"));
    }
}
