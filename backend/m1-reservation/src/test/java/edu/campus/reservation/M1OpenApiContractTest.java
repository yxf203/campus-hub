package edu.campus.reservation;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

class M1OpenApiContractTest {
    @SuppressWarnings("unchecked")
    private Map<String, Object> contract() throws Exception {
        Path file = Path.of("../../contracts/modules/m1-reservation.openapi.yaml");
        assertTrue(Files.isRegularFile(file), "M1 OpenAPI contract must be available from the module");
        try (InputStream input = Files.newInputStream(file)) {
            return new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void contractKeepsUserAndInternalAuthenticationSeparateAndProtectsBrowserWrites() throws Exception {
        Map<String, Object> document = contract();
        Map<String, Object> components = (Map<String, Object>) document.get("components");
        Map<String, Object> schemes = (Map<String, Object>) components.get("securitySchemes");
        assertEquals(Set.of("CampusSession", "InternalSourceBearer"), schemes.keySet());

        Map<String, Object> paths = (Map<String, Object>) document.get("paths");
        assertTrue(paths.containsKey("/api/v1/m1/bookings"));
        assertTrue(paths.containsKey("/api/v1/m1/internal/occupancy-blocks/{source}/{sourceId}"));
        Set<String> requiredWrites = new HashSet<>();
        for (var path : paths.entrySet()) {
            Map<String, Object> operations = (Map<String, Object>) path.getValue();
            for (var operation : operations.entrySet()) {
                if (!Set.of("post", "put", "patch", "delete").contains(operation.getKey())) continue;
                Map<String, Object> value = (Map<String, Object>) operation.getValue();
                List<Map<String, Object>> security = (List<Map<String, Object>>) value.get("security");
                assertNotNull(security, path.getKey() + " must declare security");
                if (path.getKey().toString().contains("/internal/")) {
                    assertEquals(Set.of("InternalSourceBearer"), security.get(0).keySet());
                    continue;
                }
                assertEquals(Set.of("CampusSession"), security.get(0).keySet());
                List<Map<String, Object>> parameters = (List<Map<String, Object>>) value.get("parameters");
                Set<String> refs = new HashSet<>();
                if (parameters != null) {
                    for (Map<String, Object> parameter : parameters) {
                        refs.add(Objects.toString(parameter.get("$ref"), ""));
                    }
                }
                assertTrue(refs.contains("#/components/parameters/M1Csrf"), path.getKey() + " requires M1 CSRF");
                assertTrue(refs.contains("#/components/parameters/SameOrigin"), path.getKey() + " requires same-origin");
                requiredWrites.add(operation.getKey() + " " + path.getKey());
            }
        }
        assertEquals(10, requiredWrites.size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void browserOperationsDocumentEveryIdentityFailureStatus() throws Exception {
        Map<String, Object> document = contract();
        Map<String, Object> paths = (Map<String, Object>) document.get("paths");
        for (var path : paths.entrySet()) {
            if (path.getKey().toString().contains("/internal/")) continue;
            Map<String, Object> operations = (Map<String, Object>) path.getValue();
            for (var entry : operations.entrySet()) {
                Map<String, Object> operation = (Map<String, Object>) entry.getValue();
                Map<String, Object> responses = (Map<String, Object>) operation.get("responses");
                String name = entry.getKey() + " " + path.getKey();
                assertTrue(responses.containsKey("401"), name + " documents unauthenticated identity");
                assertTrue(responses.containsKey("403"), name + " documents identity denial");
                assertTrue(responses.containsKey("503"), name + " documents identity unavailability");
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void roleAssignmentWriteDocumentsItsJsonResponseBody() throws Exception {
        Map<String, Object> document = contract();
        Map<String, Object> paths = (Map<String, Object>) document.get("paths");
        Map<String, Object> assignment = (Map<String, Object>) paths.get(
            "/api/v1/m1/admin/role-assignments");
        Map<String, Object> put = (Map<String, Object>) assignment.get("put");
        Map<String, Object> responses = (Map<String, Object>) put.get("responses");
        Map<String, Object> success = (Map<String, Object>) responses.get("200");
        assertNotNull(success, "role assignment must document a successful response");
        Map<String, Object> content = (Map<String, Object>) success.get("content");
        assertNotNull(content, "role assignment must document its returned JSON body");
        Map<String, Object> json = (Map<String, Object>) content.get("application/json");
        assertNotNull(json, "role assignment response must use application/json");
        Map<String, Object> schema = (Map<String, Object>) json.get("schema");
        assertNotNull(schema, "role assignment response must declare a schema");

        assertEquals("#/components/schemas/RoleAssignment", schema.get("$ref"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void occupancyAndStatisticsContractsExposeVersioningAndFormulaFields() throws Exception {
        Map<String, Object> document = contract();
        Map<String, Object> paths = (Map<String, Object>) document.get("paths");
        assertTrue(paths.containsKey("/api/v1/m1/admin/statistics"));

        Map<String, Object> components = (Map<String, Object>) document.get("components");
        Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        Map<String, Object> occupancy = (Map<String, Object>) schemas.get("OccupancyUpdate");
        assertEquals(Set.of("roomCode", "state", "startsAt", "endsAt", "reason", "sourceVersion"),
            new HashSet<>((List<String>) occupancy.get("required")));
        Map<String, Object> row = (Map<String, Object>) schemas.get("StatisticsRow");
        assertTrue(((List<String>) row.get("required")).containsAll(List.of(
            "openSeatHours", "reservedSeatHours", "utilization", "checkInRate", "cancellations", "noShows")));
    }
}
