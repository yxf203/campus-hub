package edu.campus.identity.application;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import edu.campus.identity.infrastructure.Accounts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class LoginAudit {
    private final JdbcTemplate db;
    private final int limit,window,retention;
    public LoginAudit(JdbcTemplate db,@Value("${app.login-limit}") int limit,
        @Value("${app.login-window-seconds}") int window,@Value("${app.audit-retention-days}") int retention) {
        this.db=db;this.limit=limit;this.window=window;this.retention=retention;
    }
    private String key(String name) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(Accounts.normalize(name).getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    public boolean blocked(String name) {
        return db.queryForObject("""
            SELECT count(*) FROM iam_login_audit WHERE account_key=? AND NOT success
            AND created_at>now()-make_interval(secs => ?)
            AND id>coalesce((SELECT max(id) FROM iam_login_audit WHERE account_key=? AND success),0)
            """,Long.class,key(name),window,key(name))>=limit;
    }
    public void record(String name,boolean success,String requestId) {
        db.update("INSERT INTO iam_login_audit(account_key,success,request_id) VALUES(?,?,?)",key(name),success,UUID.fromString(requestId));
    }
    @Scheduled(fixedDelay=3600000) public void prune() {
        db.update("DELETE FROM iam_login_audit WHERE created_at<now()-make_interval(days => ?)",retention);
    }
}
