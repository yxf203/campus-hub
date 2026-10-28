package edu.campus.maintenance.notifications;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import edu.campus.maintenance.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Independent service credentials for M1/M2 notification intents. A caller cannot choose its
 * source in the request body: the source is derived from which configured token matched.
 * An optional operations token may requeue failed delivery tasks but may not create intents.
 */
@Component
public class ServiceTokens {
    private final byte[] m1;
    private final byte[] m2;
    private final byte[] ops;
    @Autowired
    public ServiceTokens(@Value("${m3.notifications.m1-token:}") String m1,
        @Value("${m3.notifications.m2-token:}") String m2,
        @Value("${m3.notifications.ops-token:}") String ops) {
        this.m1 = credential(m1, "M3_NOTIFY_M1_TOKEN");
        this.m2 = credential(m2, "M3_NOTIFY_M2_TOKEN");
        this.ops = credential(ops, "M3_NOTIFY_OPS_TOKEN");
        if (this.m1 != null && this.m2 != null && Arrays.equals(this.m1, this.m2))
            throw new IllegalStateException("M3_NOTIFY_M1_TOKEN and M3_NOTIFY_M2_TOKEN must be different");
        if (this.ops != null && ((this.m1 != null && Arrays.equals(this.ops, this.m1))
            || (this.m2 != null && Arrays.equals(this.ops, this.m2))))
            throw new IllegalStateException("M3_NOTIFY_OPS_TOKEN must differ from the M1/M2 tokens");
    }
    /** Accepts only M1/M2 credentials; the operations token cannot create notification intents. */
    public String source(String authorization) {
        byte[] presented = presented(authorization);
        if (m1 != null && MessageDigest.isEqual(m1, presented)) return "M1";
        if (m2 != null && MessageDigest.isEqual(m2, presented)) return "M2";
        throw invalid();
    }
    /** M1/M2 may retry their own source; the operations token may retry any source. */
    public String retrySource(String authorization) {
        byte[] presented = presented(authorization);
        if (m1 != null && MessageDigest.isEqual(m1, presented)) return "M1";
        if (m2 != null && MessageDigest.isEqual(m2, presented)) return "M2";
        if (ops != null && MessageDigest.isEqual(ops, presented)) return "*";
        throw invalid();
    }
    private byte[] presented(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) throw required();
        String token = authorization.substring("Bearer ".length());
        if (token.isBlank() || token.length() > 512) throw invalid();
        return token.getBytes(StandardCharsets.UTF_8);
    }
    private static byte[] credential(String value, String name) {
        if (value == null || value.isBlank()) return null;
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) throw new IllegalStateException(name + " must contain at least 32 bytes");
        return bytes;
    }
    private static ApiException required() {
        return new ApiException(403, "SERVICE_AUTH_REQUIRED", "需要受限服务凭据");
    }
    private static ApiException invalid() {
        return new ApiException(403, "SERVICE_AUTH_INVALID", "服务凭据无效");
    }
}
