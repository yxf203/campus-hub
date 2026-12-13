package edu.campus.maintenance;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

class M3ContractTest {
    @Test void publishedContractContainsAllCurrentOperations() throws Exception {
        Map<String, Object> doc = new Yaml().load(Files.readString(Path.of("../../contracts/modules/m3-maintenance.openapi.yaml")));
        assertEquals("3.0.3", doc.get("openapi"));
        Map<?, ?> paths = (Map<?, ?>) doc.get("paths");
        for (String path : List.of("/health", "/version", "/csrf", "/me", "/rooms", "/technicians", "/assignees", "/fault-advisories", "/internal/fault-report-events", "/work-orders", "/work-orders/{id}", "/todos/summary"))
            assertTrue(((Map<?, ?>) paths.get("/api/v1/m3" + path)).containsKey("get"), path);
        for (String action : List.of("assign", "start", "repair-notes", "submit", "cancel", "sync/retry", "acceptance", "rating"))
            assertTrue(((Map<?, ?>) paths.get("/api/v1/m3/work-orders/{id}/" + action)).containsKey("post"), action);
        for (String path : List.of("/api/v1/m3/internal/notifications", "/api/v1/m3/internal/notifications/{id}/retry"))
            assertTrue(((Map<?, ?>) paths.get(path)).containsKey("post"), path);
        Map<?, ?> operation = (Map<?, ?>) ((Map<?, ?>) paths.get("/api/v1/m3/work-orders/{id}/acceptance")).get("post");
        assertTrue(((Map<?, ?>) operation.get("responses")).containsKey("200"));
        assertFalse(((Map<?, ?>) operation.get("responses")).containsKey("501"));
        Map<?, ?> internal = (Map<?, ?>) ((Map<?, ?>) paths.get("/api/v1/m3/internal/notifications")).get("post");
        assertTrue(((List<?>) internal.get("security")).contains(Map.of("ServiceToken", List.of())));
    }
    @Test void consumedM1CommandStillMatchesTheExistingSourceSpecificVersionedContract() throws Exception {
        Map<String, Object> doc = new Yaml().load(Files.readString(Path.of("../../contracts/modules/m1-reservation.openapi.yaml")));
        Map<?, ?> schemas = (Map<?, ?>) ((Map<?, ?>) doc.get("components")).get("schemas");
        Map<?, ?> update = (Map<?, ?>) schemas.get("OccupancyUpdate");
        assertEquals(Set.of("roomCode", "state", "startsAt", "endsAt", "reason", "sourceVersion"), new HashSet<>((List<?>) update.get("required")));
        Map<?, ?> paths = (Map<?, ?>) doc.get("paths");
        assertTrue(paths.containsKey("/api/v1/m1/internal/occupancy-blocks/{source}/{sourceId}"));
    }
}
