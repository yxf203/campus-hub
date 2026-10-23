package edu.campus.reservation.controller;

import java.util.Map;

import edu.campus.reservation.security.M1CsrfService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1")
public class M1CsrfController {
    private final M1CsrfService csrf;

    public M1CsrfController(M1CsrfService csrf) {
        this.csrf = csrf;
    }

    @GetMapping("/csrf")
    public Map<String, String> token(HttpServletRequest request) {
        String session = sessionCookie(request);
        M1CsrfService.IssuedToken issued = csrf.issue(session);
        return Map.of("token", issued.token(), "headerName", "X-M1-CSRF", "expiresAt", issued.expiresAt().toString());
    }

    private String sessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) if ("SESSION".equals(cookie.getName())) return cookie.getValue();
        }
        throw new IllegalStateException("Authenticated SESSION cookie disappeared during request");
    }
}
