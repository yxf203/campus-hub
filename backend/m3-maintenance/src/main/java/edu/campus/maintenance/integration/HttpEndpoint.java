package edu.campus.maintenance.integration;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Set;

public final class HttpEndpoint {
    private HttpEndpoint() {}
    public static URI origin(String url) {
        URI uri = URI.create(url.replaceAll("/+$", ""));
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
            || (uri.getPath() != null && !uri.getPath().isEmpty())
            || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                && Set.of("127.0.0.1", "localhost", "[::1]", "::1").contains(uri.getHost())))) {
            throw new IllegalArgumentException("Service URLs must be HTTPS origins (HTTP is loopback-only)");
        }
        return uri;
    }
    public static HttpClient client(Duration timeout) {
        if (timeout.toMillis() < 1 || timeout.compareTo(Duration.ofSeconds(10)) > 0)
            throw new IllegalArgumentException("HTTP timeout must be between 1ms and 10s");
        return HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }
}
