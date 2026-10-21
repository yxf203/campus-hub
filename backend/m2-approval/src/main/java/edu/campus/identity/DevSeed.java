package edu.campus.identity;
import org.springframework.boot.*;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Component @Profile("dev & seed")
public class DevSeed implements ApplicationRunner {
    private final JdbcTemplate db;
    private final String password;
    private final TransactionTemplate tx;
    private final ConfigurableApplicationContext context;
    public DevSeed(JdbcTemplate db,@Value("${app.demo-password}") String password,
        PlatformTransactionManager manager,ConfigurableApplicationContext context) {
        this.db=db;this.password=password;this.tx=new TransactionTemplate(manager);this.context=context;
    }
    @Override public void run(ApplicationArguments args) {
        if(password.length()<12 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72) throw new IllegalArgumentException("APP_DEMO_PASSWORD must have at least 12 characters");
        var encoder=new BCryptPasswordEncoder(12);
        tx.executeWithoutResult(status->{
            seed("member","项目成员",true,encoder);
            seed("disabled","停用测试账号",false,encoder);
        });
        System.out.println("Development seed complete; existing credentials preserved.");
        SpringApplication.exit(context);
    }
    private void seed(String name,String display,boolean enabled,BCryptPasswordEncoder encoder) {
        db.update("""
            INSERT INTO iam_user(username,password_hash,display_name,enabled,department_code)
            VALUES(?,?,?,?,'DEMO') ON CONFLICT(username) DO NOTHING
            """,name,encoder.encode(password),display,enabled);
        db.update("""
            INSERT INTO iam_user_role(user_id,role_code) SELECT id,'MEMBER' FROM iam_user WHERE username=?
            ON CONFLICT DO NOTHING
            """,name);
    }
}
