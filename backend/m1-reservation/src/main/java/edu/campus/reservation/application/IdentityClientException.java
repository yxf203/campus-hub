package edu.campus.reservation.application;

public final class IdentityClientException extends RuntimeException {
    private final int status;
    private final String code;

    public IdentityClientException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }

    public static IdentityClientException unavailable() {
        return new IdentityClientException(503, "IDENTITY_UNAVAILABLE", "身份服务暂时不可用，请稍后重试");
    }
}
