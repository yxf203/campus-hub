package edu.campus.notification;

import edu.campus.identity.controller.ApiSupport;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;

@RestControllerAdvice(basePackages="edu.campus.notification")
public class NotificationErrors {
    @ExceptionHandler(NotificationException.class)
    public ResponseEntity<?> business(NotificationException ex,HttpServletRequest req) { return response(ex.status,ex.code,ex.getMessage(),req); }
    @ExceptionHandler({HttpMessageNotReadableException.class,ServletRequestBindingException.class,MethodArgumentTypeMismatchException.class})
    public ResponseEntity<?> invalid(Exception ex,HttpServletRequest req) { return response(400,"INVALID_INPUT","通知请求格式不正确",req); }
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ResponseEntity<?> unavailable(Exception ex,HttpServletRequest req) { return response(503,"SERVICE_UNAVAILABLE","通知服务暂不可用，请稍后重试",req); }
    private ResponseEntity<?> response(int status,String code,String message,HttpServletRequest req) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("code",code,"message",message,"requestId",ApiSupport.requestId(req)));
    }
}
