package edu.campus.reservation.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.IdentityClient;
import edu.campus.reservation.application.IdentityClientException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class HttpIdentityClient implements IdentityClient {
    private final URI meUri;
    private final Duration timeout;
    private final HttpClient client;
    private final ObjectMapper json;

    public HttpIdentityClient(
        @Value("${m1.identity.base-url}") String baseUrl,
        @Value("${m1.identity.timeout:2s}") Duration timeout,
        ObjectMapper json
    ) {
        String trimmedBase = baseUrl.replaceAll("/+$", "");
        this.meUri = URI.create(trimmedBase + "/api/v1/auth/me");
        if (!("http".equalsIgnoreCase(meUri.getScheme()) || "https".equalsIgnoreCase(meUri.getScheme()))
            || meUri.getHost() == null || meUri.getUserInfo() != null || meUri.getQuery() != null || meUri.getFragment() != null) {
            throw new IllegalArgumentException("m1.identity.base-url must be an HTTP(S) origin without credentials or query");
        }
        if ("http".equalsIgnoreCase(meUri.getScheme())
            && !Set.of("localhost", "127.0.0.1", "::1").contains(meUri.getHost().toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("m1.identity.base-url must use HTTPS unless the identity host is loopback");
        }
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(10)) > 0) {
            throw new IllegalArgumentException("m1.identity.timeout must be between 1ms and 10s");
        }
        this.timeout = timeout;
        this.client = HttpClient.newBuilder()
            .connectTimeout(timeout)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
        this.json = json;
    }

    @Override
    public CurrentIdentity authenticate(String sessionCookie) {
        if (sessionCookie == null || sessionCookie.isBlank() || sessionCookie.length() > 4096) {
            throw new IdentityClientException(401, "UNAUTHENTICATED", "请先登录");
        }
        HttpRequest request = HttpRequest.newBuilder(meUri)
            .timeout(timeout)
            .header("Accept", "application/json")
            .header("Cookie", "SESSION=" + sessionCookie)
            .GET()
            .build();
        final HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw IdentityClientException.unavailable();
        } catch (IOException | IllegalArgumentException failure) {
            throw IdentityClientException.unavailable();
        }
        if (response.statusCode() == 401) {
            throw new IdentityClientException(401, "UNAUTHENTICATED", "请先登录");
        }
        if (response.statusCode() == 403) {
            throw new IdentityClientException(403, "IDENTITY_FORBIDDEN", "当前账号无法访问校园身份服务");
        }
        if (response.statusCode() != 200) {
            throw IdentityClientException.unavailable();
        }
        try {
            JsonNode body = json.readTree(response.body());
            if (body == null) throw IdentityClientException.unavailable();
            JsonNode id = body.path("id");
            JsonNode username = body.path("username");
            JsonNode displayName = body.path("displayName");
            JsonNode departmentCode = body.path("departmentCode");
            if (!id.isIntegralNumber() || id.longValue() < 1 || !username.isTextual() || username.asText().isBlank()
                || !displayName.isTextual() || displayName.asText().isBlank()
                || (!departmentCode.isMissingNode() && !departmentCode.isNull() && !departmentCode.isTextual())) {
                throw IdentityClientException.unavailable();
            }
            String dept = departmentCode.isTextual() && !departmentCode.asText().isBlank()
                ? departmentCode.asText() : null;
            return new CurrentIdentity(id.longValue(), username.asText().trim().toLowerCase(Locale.ROOT),
                displayName.asText().trim(), dept);
        } catch (IOException | IllegalArgumentException failure) {
            throw IdentityClientException.unavailable();
        }
    }
}
