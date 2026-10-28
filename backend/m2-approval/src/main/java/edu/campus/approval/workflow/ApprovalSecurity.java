package edu.campus.approval.workflow;

import edu.campus.identity.controller.ApiSupport;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration @Profile("!seed")
public class ApprovalSecurity {
    // A narrow additional chain preserves the teammate's existing security configuration.
    @Bean @Order(1)
    SecurityFilterChain approvalFilterChain(HttpSecurity http, ApiSupport api) throws Exception {
        http.securityMatcher("/api/v1/m2/approval/**")
            .authorizeHttpRequests(a->a.anyRequest().hasAuthority("workspace:read"))
            .exceptionHandling(e->e.authenticationEntryPoint((req,res,x)->api.error(req,res,401,"UNAUTHENTICATED","请先登录"))
                .accessDeniedHandler((req,res,x)->api.error(req,res,403,"FORBIDDEN","请求未获授权，请刷新页面后重试")));
        // Default session CSRF is intentionally retained, sharing the identity session token.
        return http.build();
    }
}
