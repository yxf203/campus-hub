package edu.campus.identity;
import java.io.IOException;
import java.util.Set;
import edu.campus.identity.application.LoginAudit;
import edu.campus.identity.controller.ApiSupport;
import edu.campus.identity.infrastructure.Accounts;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration @Profile("!seed")
public class SecurityConfig {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean SecurityFilterChain security(HttpSecurity http,Accounts accounts,LoginAudit audit,ApiSupport api,
        PasswordEncoder encoder,@Value("${app.login-window-seconds}") int window) throws Exception {
        var provider=new DaoAuthenticationProvider(accounts);provider.setPasswordEncoder(encoder);
        http.authenticationProvider(provider);
        http.authorizeHttpRequests(auth->auth
            .requestMatchers("/api/v1/auth/csrf","/api/v1/auth/login","/api/v1/system/health","/api/v1/system/version").permitAll()
            .requestMatchers("/api/v1/auth/me").hasAuthority("workspace:read")
            .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/v1/m2/access","/api/v1/m2/classrooms",
                "/api/v1/m2/classrooms/hourly","/api/v1/m2/applications/by-request/{key}",
                "/api/v1/m2/applications/{id}").hasAuthority("workspace:read")
            .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/v1/m2/applications").hasAuthority("workspace:read")
            .anyRequest().denyAll());
        http.exceptionHandling(errors->errors
            .authenticationEntryPoint((req,res,e)->api.error(req,res,401,"UNAUTHENTICATED","请先登录"))
            .accessDeniedHandler((req,res,e)->api.error(req,res,403,"FORBIDDEN","请求未获授权，请刷新页面后重试")));
        http.formLogin(form->form.loginProcessingUrl("/api/v1/auth/login")
            .successHandler((req,res,auth)->{
                audit.record(auth.getName(),true,ApiSupport.requestId(req));
                res.setContentType("application/json;charset=UTF-8");
                res.getWriter().write("{\"authenticated\":true}");
            })
            .failureHandler((req,res,e)->{
                audit.record(req.getParameter("username"),false,ApiSupport.requestId(req));
                api.error(req,res,401,"INVALID_CREDENTIALS","账号或密码不正确");
            }));
        http.logout(logout->logout.logoutUrl("/api/v1/auth/logout").invalidateHttpSession(true)
            .clearAuthentication(true).deleteCookies("SESSION").logoutSuccessHandler((req,res,auth)->res.setStatus(204)));
        http.addFilterBefore(new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                throws ServletException,IOException {
                if("POST".equals(req.getMethod()) && "/api/v1/auth/login".equals(req.getServletPath())) {
                    String name=Accounts.normalize(req.getParameter("username")), password=req.getParameter("password"), type=req.getContentType();
                    if(type==null || !type.startsWith("application/x-www-form-urlencoded") || !name.matches("[a-z0-9._-]{1,64}")
                        || password==null || password.isEmpty() || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72
                        || req.getParameterMap().keySet().stream().anyMatch(k->!Set.of("username","password","_csrf").contains(k))
                        || req.getParameterValues("username").length!=1 || req.getParameterValues("password").length!=1) {
                        api.error(req,res,400,"INVALID_INPUT","请输入有效的账号和密码");return;
                    }
                    if(audit.blocked(name)) {
                        res.setHeader("Retry-After",String.valueOf(window));
                        api.error(req,res,429,"LOGIN_THROTTLED","尝试次数过多，请稍后重试");return;
                    }
                    chain.doFilter(new HttpServletRequestWrapper(req) {
                        @Override public String getParameter(String key) { return "username".equals(key)?name:super.getParameter(key); }
                    },res);return;
                }
                chain.doFilter(req,res);
            }
        },UsernamePasswordAuthenticationFilter.class);
        // Keep Spring Security's default session CSRF repository, XOR tokens and session fixation protection.
        return http.build();
    }
}
