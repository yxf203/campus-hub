package edu.campus.approval;

import edu.campus.identity.controller.ApiSupport;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration @Profile("!seed")
public class BookingRiskSecurity {
    static final String PATH="/api/v1/internal/m2/booking-risks";

    @Bean @Order(-2)
    SecurityFilterChain bookingRiskFilterChain(HttpSecurity http,ApiSupport api,
            @Value("${m2.risk-lookup.token:}") String token) throws Exception {
        http.securityMatcher(PATH)
            .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .securityContext(s->s.disable())
            .requestCache(s->s.disable())
            .csrf(s->s.disable())
            .authorizeHttpRequests(a->a.anyRequest().permitAll());
        http.addFilterBefore(new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                    throws ServletException,IOException {
                res.setHeader("Cache-Control","no-store");
                var headers=Collections.list(req.getHeaders("Authorization"));
                String header=headers.size()==1?headers.getFirst():"";
                String actual=header.startsWith("Bearer ")?header.substring(7):"";
                if(token.isBlank() || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),actual.getBytes(StandardCharsets.UTF_8))) {
                    api.error(req,res,401,"INVALID_SERVICE_CREDENTIAL","服务凭据无效");return;
                }
                if(!"GET".equals(req.getMethod())) {
                    res.setHeader("Allow","GET");
                    api.error(req,res,405,"METHOD_NOT_ALLOWED","仅支持查询");return;
                }
                chain.doFilter(req,res);
            }
        },UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
