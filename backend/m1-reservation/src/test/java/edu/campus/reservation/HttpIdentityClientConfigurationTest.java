package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.reservation.infrastructure.HttpIdentityClient;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class HttpIdentityClientConfigurationTest {
    private HttpIdentityClient client(String baseUrl) {
        return new HttpIdentityClient(baseUrl, Duration.ofSeconds(2), new ObjectMapper());
    }

    @Test
    void permitsPlainHttpOnlyForLoopbackIdentity() {
        assertDoesNotThrow(() -> client("http://127.0.0.1:8080"));
        assertDoesNotThrow(() -> client("http://localhost:8080"));
    }

    @Test
    void rejectsPlainHttpForRemoteIdentityHost() {
        assertThrows(IllegalArgumentException.class, () -> client("http://identity.example:8080"));
    }

    @Test
    void permitsHttpsForRemoteIdentityHost() {
        assertDoesNotThrow(() -> client("https://identity.example"));
    }
}
