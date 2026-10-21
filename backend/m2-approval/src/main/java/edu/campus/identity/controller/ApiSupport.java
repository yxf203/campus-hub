package edu.campus.identity.controller;
import java.io.IOException;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component @Profile("!seed") @Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiSupport extends OncePerRequestFilter {
    private final ObjectMapper json;
    public ApiSupport(ObjectMapper json) { this.json=json; }
    public static String requestId(HttpServletRequest req) { return (String)req.getAttribute("requestId"); }
    public void error(HttpServletRequest req,HttpServletResponse res,int status,String code,String message) throws IOException {
        res.setStatus(status);res.setContentType("application/json;charset=UTF-8");
        json.writeValue(res.getOutputStream(),Map.of("code",code,"message",message,"requestId",requestId(req)));
    }
    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain) throws IOException,ServletException {
        String id=UUID.randomUUID().toString();req.setAttribute("requestId",id);res.setHeader("X-Request-Id",id);
        chain.doFilter(req,res);
    }
}
