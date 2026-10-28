package edu.campus.approval;

public final class M2Exception extends RuntimeException {
    public final int status;
    public final String code;
    public M2Exception(int status, String code, String message) {
        super(message); this.status=status; this.code=code;
    }
    public static M2Exception input(String message) { return new M2Exception(400,"INVALID_INPUT",message); }
}
