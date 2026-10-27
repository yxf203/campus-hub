package edu.campus.maintenance;

public class ApiException extends RuntimeException {
    private final int status;
    private final String code;
    public ApiException(int status, String code, String message) {
        super(message); this.status = status; this.code = code;
    }
    public int status() { return status; }
    public String code() { return code; }
    public static ApiException invalid(String message) { return new ApiException(400, "INVALID_INPUT", message); }
    public static ApiException forbidden() { return new ApiException(403, "FORBIDDEN", "没有执行此操作的权限"); }
    public static ApiException missing() { return new ApiException(404, "NOT_FOUND", "工单不存在或不可访问"); }
    public static ApiException conflict(String message) { return new ApiException(409, "CONFLICT", message); }
    public static ApiException pending(String feature) {
        return new ApiException(501, "MEMBER6_NOT_IMPLEMENTED", feature + "尚未实现");
    }
}
