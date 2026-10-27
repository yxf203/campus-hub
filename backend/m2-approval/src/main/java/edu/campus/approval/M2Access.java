package edu.campus.approval;

import edu.campus.identity.infrastructure.Accounts;
import java.security.Principal;
import java.util.List;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class M2Access {
    private final Accounts accounts;
    private final JdbcTemplate db;
    public M2Access(Accounts accounts, JdbcTemplate db) { this.accounts=accounts; this.db=db; }
    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public Accounts.CurrentUser current(Principal principal) {
        if (principal==null) throw new M2Exception(401,"UNAUTHENTICATED","请先登录");
        try {
            var user=accounts.current(principal.getName());
            if (!user.permissions().contains("workspace:read")) throw new M2Exception(403,"FORBIDDEN","当前账号无工作区权限");
            return user;
        } catch (EmptyResultDataAccessException e) {
            throw new M2Exception(401,"UNAUTHENTICATED","账号已停用，请重新登录");
        }
    }
    public List<String> permissions(long userId) {
        return db.queryForList("SELECT permission_code FROM m2_user_permission WHERE user_id=? ORDER BY permission_code",String.class,userId);
    }
    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public Accounts.CurrentUser require(Principal principal,String permission) {
        var user=current(principal);
        if (!permissions(user.id()).contains(permission)) throw new M2Exception(403,"FORBIDDEN","当前账号未获 M2 对应权限，请联系模块负责人");
        return user;
    }
}
