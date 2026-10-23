package edu.campus.reservation.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class InternalCredentialVerifier {
    private final String m2Token;
    private final String m3Token;

    public InternalCredentialVerifier(
        @Value("${m1.internal.m2-token:}") String m2Token,
        @Value("${m1.internal.m3-token:}") String m3Token
    ) {
        validateConfiguredToken("M2", m2Token);
        validateConfiguredToken("M3", m3Token);
        if (!m2Token.isBlank() && !m3Token.isBlank()
                && MessageDigest.isEqual(bytes(m2Token), bytes(m3Token))) {
            throw new IllegalStateException("M2 and M3 internal credentials must be distinct");
        }
        this.m2Token = m2Token;
        this.m3Token = m3Token;
    }

    public boolean isValid(String source, String authorizationHeader) {
        String configured = switch (source == null ? "" : source) {
            case "M2" -> m2Token;
            case "M3" -> m3Token;
            default -> "";
        };
        if (configured.isBlank() || authorizationHeader == null) return false;
        byte[] expected = bytes("Bearer " + configured);
        byte[] supplied = bytes(authorizationHeader);
        return MessageDigest.isEqual(expected, supplied);
    }

    private static void validateConfiguredToken(String source, String token) {
        if (!token.isBlank() && bytes(token).length < 32) {
            throw new IllegalStateException(source + " internal credential must be at least 32 UTF-8 bytes");
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
