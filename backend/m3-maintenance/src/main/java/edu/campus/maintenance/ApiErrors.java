package edu.campus.maintenance;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiErrors {
    private final ObjectMapper json;
    public ApiErrors(ObjectMapper json) { this.json = json; }
    public Map<String, String> body(HttpServletRequest request, String code, String message) {
        Object id = request.getAttribute("m3RequestId");
        return Map.of("code", code, "message", message, "requestId", id == null ? UUID.randomUUID().toString() : id.toString());
    }
    public void write(HttpServletRequest req, HttpServletResponse res, ApiException e) throws IOException {
        res.setStatus(e.status()); res.setContentType("application/json;charset=UTF-8");
        json.writeValue(res.getOutputStream(), body(req, e.code(), e.getMessage()));
    }
    @ExceptionHandler(ApiException.class)
    ResponseEntity<?> known(ApiException e, HttpServletRequest req) {
        return ResponseEntity.status(e.status()).body(body(req, e.code(), e.getMessage()));
    }
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
        org.springframework.web.bind.MissingRequestHeaderException.class, org.springframework.web.bind.MissingServletRequestParameterException.class})
    ResponseEntity<?> invalid(Exception e, HttpServletRequest req) {
        return ResponseEntity.badRequest().body(body(req, "INVALID_INPUT", "请检查必填字段、长度、版本号和工单编号"));
    }
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<?> database(Exception e, HttpServletRequest req) {
        return ResponseEntity.status(503).body(body(req, "M3_STORAGE_UNAVAILABLE", "工单存储暂时不可用，请稍后重试"));
    }
    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    ResponseEntity<?> method(Exception e, HttpServletRequest req) {
        return ResponseEntity.status(405).body(body(req, "METHOD_NOT_ALLOWED", "此接口不支持该请求方式"));
    }
    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    ResponseEntity<?> media(Exception e, HttpServletRequest req) {
        return ResponseEntity.status(415).body(body(req, "UNSUPPORTED_MEDIA_TYPE", "请使用JSON格式提交请求"));
    }
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    ResponseEntity<?> resource(Exception e, HttpServletRequest req) {
        return ResponseEntity.status(404).body(body(req, "NOT_FOUND", "接口不存在"));
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception e, HttpServletRequest req) {
        org.slf4j.LoggerFactory.getLogger(ApiErrors.class).error("M3 request failed: requestId={}, type={}",
            req.getAttribute("m3RequestId"), e.getClass().getName());
        return ResponseEntity.status(500).body(body(req, "INTERNAL_ERROR", "操作暂时未能完成，请稍后重试"));
    }
}
