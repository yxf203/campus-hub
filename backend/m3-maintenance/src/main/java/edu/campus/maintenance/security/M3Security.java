package edu.campus.maintenance.security;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import edu.campus.maintenance.ApiErrors;
import edu.campus.maintenance.ApiException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class M3Security {
    @Bean FilterRegistrationBean<RequestFilter> registration(RequestFilter filter) {
        var registration = new FilterRegistrationBean<>(filter); registration.setEnabled(false); return registration;
    }
    @Bean SecurityFilterChain chain(HttpSecurity http, RequestFilter filter, ApiErrors errors) throws Exception {
        // Replaced by session-bound HMAC + exact Origin checks in RequestFilter, as in M1.
        return http.csrf(AbstractHttpConfigurer::disable).cors(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable).requestCache(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a.requestMatchers("/api/v1/m3/health").permitAll()
                // Service-to-service endpoints authenticate with a restricted bearer in the controller,
                // not with a browser SESSION or CSRF token.
                .requestMatchers("/api/v1/m3/internal/**").permitAll()
                .requestMatchers("/api/v1/m3/**").authenticated().anyRequest().denyAll())
            .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> errors.write(req, res,
                new ApiException(401, "UNAUTHENTICATED", "请先登录")))
                .accessDeniedHandler((req, res, ex) -> errors.write(req, res, ApiException.forbidden())))
            .addFilterAfter(filter, SecurityContextHolderFilter.class).build();
    }

    @Component
    public static class RequestFilter extends OncePerRequestFilter {
        private final IdentityGateway identity;
        private final M3Csrf csrf;
        private final ApiErrors errors;
        private final String origin;
        private final edu.campus.maintenance.notifications.IdentityLink identityLinks;
        public RequestFilter(IdentityGateway identity, M3Csrf csrf, ApiErrors errors,
            @Value("${m3.public-origin}") String origin,
            edu.campus.maintenance.notifications.IdentityLink identityLinks) {
            this.identity = identity; this.csrf = csrf; this.errors = errors; this.origin = origin;
            this.identityLinks = identityLinks;
        }
        @Override protected boolean shouldNotFilter(HttpServletRequest req) {
            String path = req.getRequestURI();
            return !path.startsWith("/api/v1/m3/") || path.startsWith("/api/v1/m3/internal/");
        }
        @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws IOException, ServletException {
            String requestId = UUID.randomUUID().toString(); req.setAttribute("m3RequestId", requestId);
            res.setHeader("X-Request-Id", requestId); res.setHeader("Cache-Control", "no-store");
            if (req.getRequestURI().equals("/api/v1/m3/health")) { chain.doFilter(req, res); return; }
            try {
                String session = session(req);
                Actor actor = identity.authenticate(session);
                // Trusted username -> identity id mapping for the public inbox; never read from IAM tables.
                identityLinks.remember(actor);
                if (!Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod())) {
                    if (!origin.equals(req.getHeader("Origin"))) throw new ApiException(403, "CSRF_ORIGIN_REJECTED", "请求来源无效");
                    if (!csrf.valid(session, req.getHeader("X-M3-CSRF"))) throw new ApiException(403, "M3_CSRF_INVALID", "请求验证已过期，请重试");
                }
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, List.of()));
                req.setAttribute("m3Session", session);
            } catch (ApiException e) { errors.write(req, res, e); return; }
            chain.doFilter(req, res);
        }
        private String session(HttpServletRequest req) {
            String session = null; int count = 0;
            if (req.getCookies() != null) for (Cookie c : req.getCookies()) if ("SESSION".equals(c.getName())) { session = c.getValue(); count++; }
            if (count != 1 || session == null || session.isBlank() || session.length() > 4096)
                throw new ApiException(401, "UNAUTHENTICATED", "请先登录");
            return session;
        }
    }
}
