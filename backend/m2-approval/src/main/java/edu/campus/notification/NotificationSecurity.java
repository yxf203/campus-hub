package edu.campus.notification;

import edu.campus.identity.controller.ApiSupport;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration @Profile("!seed")
public class NotificationSecurity {
    @Bean @Order(-1)
    SecurityFilterChain internalNotifications(HttpSecurity http) throws Exception {
        // Only the exact service endpoint bypasses session CSRF. Controller verifies a source-specific bearer.
        http.securityMatcher("/api/v1/internal/notifications/**")
            .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(c->c.ignoringRequestMatchers("/api/v1/internal/notifications/**"))
            .authorizeHttpRequests(a->a.anyRequest().permitAll());
        return http.build();
    }
    @Bean @Order(0)
    SecurityFilterChain notificationUsers(HttpSecurity http,ApiSupport api) throws Exception {
        http.securityMatcher("/api/v1/notifications/**","/api/v1/notifications")
            .authorizeHttpRequests(a->a.anyRequest().hasAuthority("workspace:read"))
            .exceptionHandling(e->e.authenticationEntryPoint((req,res,x)->api.error(req,res,401,"UNAUTHENTICATED","请先登录"))
                .accessDeniedHandler((req,res,x)->api.error(req,res,403,"FORBIDDEN","请求未获授权，请刷新后重试")));
        return http.build();
    }
}
