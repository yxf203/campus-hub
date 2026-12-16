package edu.campus.reservation.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class M1SecurityConfiguration {
    @Bean
    FilterRegistrationBean<M1RequestSecurityFilter> disableContainerFilterRegistration(M1RequestSecurityFilter filter) {
        FilterRegistrationBean<M1RequestSecurityFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    SecurityFilterChain m1SecurityFilterChain(HttpSecurity http, M1RequestSecurityFilter requestSecurity,
        ApiErrorWriter errors) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
            .cors(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .requestCache(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .securityContext(context -> context.securityContextRepository(
                new org.springframework.security.web.context.NullSecurityContextRepository()))
            .authorizeHttpRequests(authorize -> authorize
                .requestMatchers("/api/v1/m1/internal/**").hasAuthority("M1_INTERNAL")
                .requestMatchers(HttpMethod.GET, "/api/v1/m1/me", "/api/v1/m1/csrf").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/m1/rooms", "/api/v1/m1/seats").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/m1/buildings").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/m1/availability/hourly", "/api/v1/m1/availability/seats",
                    "/api/v1/m1/availability/risk-day", "/api/v1/m1/availability/risk-window").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/m1/rooms/*/daily-code", "/api/v1/m1/bookings/mine", "/api/v1/m1/bookings/*").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/v1/m1/bookings").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/v1/m1/bookings/*/cancel", "/api/v1/m1/bookings/*/check-in").authenticated()
                .requestMatchers("/api/v1/m1/admin/**").authenticated()
                .anyRequest().denyAll())
            .exceptionHandling(errorsConfig -> errorsConfig
                .authenticationEntryPoint((request, response, failure) ->
                    errors.write(request, response, 401, "UNAUTHENTICATED", "请先登录"))
                .accessDeniedHandler((request, response, failure) ->
                    errors.write(request, response, 403, "FORBIDDEN", "请求未获授权")))
            .addFilterAfter(requestSecurity, SecurityContextHolderFilter.class);
        return http.build();
    }
}
