package edu.campus.reservation.security;

import java.io.IOException;
import java.util.*;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.IdentityClient;
import edu.campus.reservation.application.IdentityClientException;
import edu.campus.reservation.application.M1BootstrapAdminService;
import edu.campus.reservation.application.M1UserAccessService;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public final class M1RequestSecurityFilter extends OncePerRequestFilter {
    private static final String API_ROOT = "/api/v1/m1/";
    private static final String INTERNAL_ROOT = "/api/v1/m1/internal/";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final IdentityClient identity;
    private final M1BootstrapAdminService bootstrapAdmin;
    private final M1UserAccessService userAccess;
    private final M1CsrfService csrf;
    private final InternalCredentialVerifier internalCredentials;
    private final ApiErrorWriter errors;
    private final String publicOrigin;

    public M1RequestSecurityFilter(
        IdentityClient identity,
        M1BootstrapAdminService bootstrapAdmin,
        M1UserAccessService userAccess,
        M1CsrfService csrf,
        InternalCredentialVerifier internalCredentials,
        ApiErrorWriter errors,
        @Value("${m1.security.public-origin:http://127.0.0.1:5173}") String publicOrigin
    ) {
        this.identity = identity;
        this.bootstrapAdmin = bootstrapAdmin;
        this.userAccess = userAccess;
        this.csrf = csrf;
        this.internalCredentials = internalCredentials;
        this.errors = errors;
        this.publicOrigin = publicOrigin;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(API_ROOT);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        String requestId = UUID.randomUUID().toString();
        request.setAttribute("m1RequestId", requestId);
        response.setHeader("X-Request-Id", requestId);

        String requestPath = request.getRequestURI();
        if (requestPath.startsWith(INTERNAL_ROOT)) {
            authenticateInternal(request, response, requestPath);
            if (!response.isCommitted()) chain.doFilter(request, response);
            return;
        }

        String sessionCookie = sessionCookie(request);
        if (sessionCookie == null) {
            errors.write(request, response, 401, "UNAUTHENTICATED", "请先登录");
            return;
        }

        final CurrentIdentity currentIdentity;
        try {
            currentIdentity = identity.authenticate(sessionCookie);
        } catch (IdentityClientException rejected) {
            errors.write(request, response, rejected.status(), rejected.code(), rejected.getMessage());
            return;
        }
        try {
            bootstrapAdmin.initializeIfEligible(currentIdentity);
            userAccess.refreshIdentitySnapshot(currentIdentity);
        } catch (DataAccessException | TransactionException unavailable) {
            errors.write(request, response, 503, "M1_AUTHORIZATION_UNAVAILABLE", "权限服务暂时不可用，请稍后重试");
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(currentIdentity, null, List.of()));

        if (!SAFE_METHODS.contains(request.getMethod().toUpperCase(Locale.ROOT))) {
            if (!publicOrigin.equals(request.getHeader("Origin"))) {
                errors.write(request, response, 403, "CSRF_ORIGIN_REJECTED", "请求来源无效，请从平台页面重试");
                return;
            }
            if (!csrf.isValid(sessionCookie, request.getHeader("X-M1-CSRF"))) {
                errors.write(request, response, 403, "CSRF_INVALID", "请求验证已过期，请刷新页面后重试");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private void authenticateInternal(HttpServletRequest request, HttpServletResponse response, String path)
        throws IOException {
        String source = internalSource(path);
        if (!internalCredentials.isValid(source, request.getHeader("Authorization"))) {
            errors.write(request, response, 401, "UNAUTHENTICATED", "服务身份验证失败");
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            source, null, List.of(new SimpleGrantedAuthority("M1_INTERNAL"))));
    }

    private String sessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        String value = null;
        int count = 0;
        for (Cookie cookie : cookies) {
            if ("SESSION".equals(cookie.getName())) {
                count++;
                value = cookie.getValue();
            }
        }
        return count == 1 && value != null && !value.isBlank() && value.length() <= 4096 ? value : null;
    }

    private String internalSource(String path) {
        String prefix = "/api/v1/m1/internal/occupancy-blocks/";
        if (!path.startsWith(prefix)) return null;
        String tail = path.substring(prefix.length());
        int separator = tail.indexOf('/');
        if (separator <= 0 || separator == tail.length() - 1) return null;
        return tail.substring(0, separator);
    }
}
