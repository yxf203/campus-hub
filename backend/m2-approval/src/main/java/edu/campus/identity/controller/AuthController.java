package edu.campus.identity.controller;
import java.util.Map;
import edu.campus.identity.infrastructure.Accounts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController @Profile("!seed") @RequestMapping("/api/v1")
public class AuthController {
    private final Accounts accounts;
    private final String revision;
    public AuthController(Accounts accounts,@Value("${app.revision}") String revision) { this.accounts=accounts;this.revision=revision; }
    @GetMapping("/auth/csrf") public Map<String,String> csrf(CsrfToken csrf) { return Map.of("token",csrf.getToken(),"headerName",csrf.getHeaderName()); }
    @GetMapping("/auth/me") public Accounts.CurrentUser me(Authentication auth) { return accounts.current(auth.getName()); }
    @GetMapping("/system/health") public Map<String,String> health() { return Map.of("status","UP"); }
    @GetMapping("/system/version") public Map<String,String> version() { return Map.of("version","0.1.0","revision",revision); }
}
