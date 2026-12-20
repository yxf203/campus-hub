package edu.campus.maintenance.security;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.integration.HttpEndpoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class IdentityGateway {
    private final URI me;
    private final HttpClient http;
    private final Duration timeout;
    private final ObjectMapper json;
    public IdentityGateway(@Value("${m3.identity-url}") String url,
        @Value("${m3.http-timeout:3s}") Duration timeout, ObjectMapper json) {
        this.me = HttpEndpoint.origin(url).resolve("/api/v1/auth/me");
        this.http = HttpEndpoint.client(timeout); this.timeout = timeout; this.json = json;
    }
    public Actor authenticate(String session) {
        try {
            var request = HttpRequest.newBuilder(me).timeout(timeout).header("Cookie", "SESSION=" + session)
                .header("Accept", "application/json").GET().build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401) throw new ApiException(401, "UNAUTHENTICATED", "请先登录");
            if (response.statusCode() == 403) throw ApiException.forbidden();
            if (response.statusCode() != 200) throw unavailable();
            var body = json.readTree(response.body());
            if (body == null || !body.path("id").isIntegralNumber() || body.path("id").asLong() < 1
                || !body.path("username").isTextual() || body.path("username").asText().isBlank()
                || body.path("username").asText().length() > 64 || !body.path("displayName").isTextual()
                || !body.path("permissions").isArray()) throw unavailable();
            boolean workspace = false, maintenance = false;
            for (var p : body.path("permissions")) {
                if ("workspace:read".equals(p.asText())) workspace = true;
                if ("m3:access".equals(p.asText())) maintenance = true;
            }
            if (!workspace || !maintenance) throw ApiException.forbidden();
            return new Actor(body.path("id").asLong(), body.path("username").asText(),
                body.path("displayName").asText(), body.path("departmentCode").isTextual() ? body.path("departmentCode").asText() : null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); throw unavailable();
        } catch (IOException | IllegalArgumentException e) { throw unavailable(); }
    }
    private ApiException unavailable() { return new ApiException(503, "IDENTITY_UNAVAILABLE", "身份服务暂时不可用，请稍后重试"); }
}
