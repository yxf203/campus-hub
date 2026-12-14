package edu.campus.approval;

import edu.campus.identity.controller.ApiSupport;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.LinkedHashMap;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(basePackages="edu.campus.approval")
public class M2Errors {
    @ExceptionHandler(M2Exception.class) public ResponseEntity<?> business(M2Exception e,HttpServletRequest req) {
        if(e.conflicts.isEmpty()) return error(e.status,e.code,e.getMessage(),req);
        var body=new LinkedHashMap<String,Object>(); body.put("code",e.code); body.put("message",e.getMessage());
        body.put("requestId",ApiSupport.requestId(req)); body.put("conflicts",e.conflicts);
        return ResponseEntity.status(e.status).cacheControl(CacheControl.noStore()).body(body);
    }
    @ExceptionHandler({HttpMessageNotReadableException.class,ServletRequestBindingException.class,MethodArgumentTypeMismatchException.class})
    public ResponseEntity<?> invalid(Exception e,HttpServletRequest req) { return error(400,"INVALID_INPUT","请求字段、日期或参数格式不正确",req); }
    @ExceptionHandler(DataAccessException.class) public ResponseEntity<?> unavailable(DataAccessException e,HttpServletRequest req) {
        org.slf4j.LoggerFactory.getLogger(M2Errors.class).error("M2 persistence failure requestId={}",ApiSupport.requestId(req),e);
        return error(503,"SERVICE_UNAVAILABLE","暂时无法确认结果，请保留提交标识并稍后查询或重试",req);
    }
    private ResponseEntity<?> error(int status,String code,String message,HttpServletRequest req) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("code",code,"message",message,"requestId",ApiSupport.requestId(req)));
    }
}
