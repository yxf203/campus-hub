package edu.campus.identity.infrastructure;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Repository;

@Repository
public class Accounts implements UserDetailsService {
    private final JdbcTemplate db;
    public Accounts(JdbcTemplate db) { this.db=db; }
    public static String normalize(String name) { return name==null ? "" : name.strip().toLowerCase(Locale.ROOT); }
    @Override public UserDetails loadUserByUsername(String name) {
        var users=db.query("SELECT username,password_hash,enabled FROM iam_user WHERE username=?",
            (rs,n)->User.withUsername(rs.getString(1)).password(rs.getString(2)).disabled(!rs.getBoolean(3))
                .authorities(permissions(rs.getString(1)).toArray(String[]::new)).build(),normalize(name));
        if(users.isEmpty()) throw new UsernameNotFoundException("Invalid credentials");
        return users.getFirst();
    }
    public List<String> permissions(String name) {
        return db.queryForList("""
            SELECT DISTINCT rp.permission_code FROM iam_user u
            JOIN iam_user_role ur ON ur.user_id=u.id JOIN iam_role_permission rp ON rp.role_code=ur.role_code
            WHERE u.username=? ORDER BY rp.permission_code
            """,String.class,name);
    }
    public record CurrentUser(long id,String username,String displayName,String departmentCode,List<String> roles,List<String> permissions) {}
    public CurrentUser current(String name) {
        return db.queryForObject("SELECT id,username,display_name,department_code FROM iam_user WHERE username=? AND enabled=true",
            (rs,n)->new CurrentUser(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),
                db.queryForList("""
                    SELECT ur.role_code FROM iam_user_role ur JOIN iam_user u ON u.id=ur.user_id
                    WHERE u.username=? ORDER BY ur.role_code
                    """,String.class,name),permissions(name)),name);
    }
}
