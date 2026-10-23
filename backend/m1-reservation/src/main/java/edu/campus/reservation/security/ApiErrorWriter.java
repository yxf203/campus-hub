package edu.campus.reservation.security;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

@Component
public final class ApiErrorWriter {
    private final ObjectMapper json;

    public ApiErrorWriter(ObjectMapper json) {
        this.json = json;
    }

    public void write(HttpServletRequest request, HttpServletResponse response, int status, String code, String message)
        throws IOException {
        if (response.isCommitted()) return;
        Object existing = request.getAttribute("m1RequestId");
        String requestId = existing instanceof String value ? value : UUID.randomUUID().toString();
        request.setAttribute("m1RequestId", requestId);
        response.setStatus(status);
        response.setHeader("X-Request-Id", requestId);
        response.setContentType("application/json;charset=UTF-8");
        json.writeValue(response.getOutputStream(), Map.of("code", code, "message", message, "requestId", requestId));
    }
}
