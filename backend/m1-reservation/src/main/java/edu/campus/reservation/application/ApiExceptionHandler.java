package edu.campus.reservation.application;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class ApiExceptionHandler {
    public record ApiError(String code, String message, String requestId) {}

    @ExceptionHandler(M1ApiException.class)
    public ResponseEntity<ApiError> m1Error(M1ApiException error, HttpServletRequest request) {
        ResponseEntity<ApiError> response = response(error.status(), error.code(), error.getMessage(), request);
        if (error.retryAfterSeconds() == null) return response;
        return ResponseEntity.status(error.status()).header("X-Request-Id", response.getHeaders().getFirst("X-Request-Id"))
            .header("Retry-After", Long.toString(error.retryAfterSeconds()))
            .body(response.getBody());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> conflict(DataIntegrityViolationException ignored, HttpServletRequest request) {
        return response(409, "CONFLICT", "数据与现有记录冲突，请检查编码、时段或预约状态", request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> invalidBody(HttpMessageNotReadableException ignored, HttpServletRequest request) {
        return response(400, "INVALID_INPUT", "请求格式无效，请检查必填字段和数据类型", request);
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiError> invalidParameter(Exception ignored, HttpServletRequest request) {
        return response(400, "INVALID_INPUT", "请求参数无效，请检查日期、时间和筛选条件", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> unexpected(Exception ignored, HttpServletRequest request) {
        return response(500, "INTERNAL_ERROR", "服务暂时无法处理请求，请稍后重试", request);
    }

    private ResponseEntity<ApiError> response(int status, String code, String message, HttpServletRequest request) {
        Object value = request.getAttribute("m1RequestId");
        String requestId = value instanceof String id ? id : UUID.randomUUID().toString();
        return ResponseEntity.status(status)
            .header("X-Request-Id", requestId)
            .body(new ApiError(code, message, requestId));
    }
}
