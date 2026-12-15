package edu.campus.reservation.notification;

import java.net.URI;
import java.util.Set;

/** Only local development endpoints may use plain HTTP; credentials never follow redirects. */
public final class ServiceEndpoint {
    private ServiceEndpoint() {}

    public static URI parse(String value) {
        if (value == null || value.isBlank()) return null;
        URI uri = URI.create(value.trim());
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (host == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
            || !("https".equalsIgnoreCase(scheme) || ("http".equalsIgnoreCase(scheme)
                && Set.of("127.0.0.1", "localhost", "[::1]", "::1").contains(host.toLowerCase(java.util.Locale.ROOT))))) {
            throw new IllegalArgumentException("M1 service endpoints require HTTPS or loopback HTTP");
        }
        return uri;
    }
}
