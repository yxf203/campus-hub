package edu.campus.notification;

import edu.campus.identity.infrastructure.Accounts;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class NotificationService {
    public record Command(String eventKey,long recipientId,String type,String title,String content,
        String objectType,String objectId,String targetPath,OffsetDateTime occurredAt) {}
    private final JdbcTemplate db; private final Accounts accounts;
    public NotificationService(JdbcTemplate db,Accounts accounts) { this.db=db;this.accounts=accounts; }
    private static NotificationException error(int status,String code,String text) { return new NotificationException(status,code,text); }
    // The producer calls this AFTER its business commit. A failure is retried from the durable business event.
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public UUID enqueue(String source,Command c) {
        if(!Set.of("M1","M2","M3").contains(source)||c==null||c.recipientId()<1||!text(c.eventKey(),200)||
            !text(c.type(),80)||!c.type().matches(source+"_[A-Z0-9_]+")||!text(c.title(),160)||!text(c.content(),2000)||
            !text(c.objectType(),60)||!text(c.objectId(),128)||c.occurredAt()==null||c.targetPath()==null||
            !c.targetPath().matches("/app/[a-zA-Z0-9/_-]{1,240}")) throw error(400,"INVALID_INPUT","通知内容或关联对象不正确");
        if(!Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM iam_user WHERE id=?)",Boolean.class,c.recipientId())))
            throw error(400,"INVALID_RECIPIENT","通知接收账号不存在");
        String hash=hash(c);
        UUID id=UUID.randomUUID();
        db.update("""
            INSERT INTO d_notification_delivery(id,source,event_key,recipient_id,type,title,content,object_type,object_id,target_path,occurred_at,request_hash)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(source,event_key,recipient_id,type) DO NOTHING
            """,id,source,c.eventKey(),c.recipientId(),c.type(),c.title(),c.content(),c.objectType(),c.objectId(),c.targetPath(),c.occurredAt(),hash);
        var row=db.queryForMap("SELECT id,request_hash FROM d_notification_delivery WHERE source=? AND event_key=? AND recipient_id=? AND type=?",source,c.eventKey(),c.recipientId(),c.type());
        if(!hash.equals(row.get("request_hash"))) throw error(409,"IDEMPOTENCY_CONFLICT","该通知事件已用于不同内容");
        return (UUID)row.get("id");
    }
    private static boolean text(String s,int max) { return s!=null&&!s.isBlank()&&s.length()<=max&&s.indexOf('\0')<0; }
    private static String hash(Command c) {
        // Length-delimited values avoid ambiguous concatenation. occurredAt normalizes equivalent offsets.
        var values=List.of(c.eventKey(),Long.toString(c.recipientId()),c.type(),c.title(),c.content(),c.objectType(),c.objectId(),c.targetPath(),c.occurredAt().toInstant().toString());
        var raw=new StringBuilder();for(String value:values) raw.append(value.length()).append(':').append(value);
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.toString().getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private long owner(Principal p) {
        if(p==null) throw error(401,"UNAUTHENTICATED","请先登录");
        try { var u=accounts.current(p.getName());
            if(!u.permissions().contains("workspace:read")) throw error(403,"FORBIDDEN","没有访问权限");return u.id();
        } catch(org.springframework.dao.EmptyResultDataAccessException ex) { throw error(401,"UNAUTHENTICATED","账号已停用"); }
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object list(Principal p,int page,int size,boolean unreadOnly) {
        long user=owner(p);if(page<1||page>100000||size<1||size>100) throw error(400,"INVALID_INPUT","分页参数无效");
        String condition=" WHERE recipient_id=?"+(unreadOnly?" AND read_at IS NULL":"");
        long total=db.queryForObject("SELECT count(*) FROM d_notification"+condition,Long.class,user);
        var items=db.queryForList("SELECT id,source,type,title,content,object_type,object_id,target_path,occurred_at,created_at,read_at FROM d_notification"+condition+" ORDER BY occurred_at DESC,id DESC LIMIT ? OFFSET ?",user,size,(page-1)*size);
        return Map.of("items",items,"total",total,"page",page,"pageSize",size);
    }
    public Object summary(Principal p) {
        return Map.of("unreadCount",db.queryForObject("SELECT count(*) FROM d_notification WHERE recipient_id=? AND read_at IS NULL",Long.class,owner(p)));
    }
    @Transactional
    public void read(Principal p,UUID id) {
        long user=owner(p);
        if(db.update("UPDATE d_notification SET read_at=coalesce(read_at,now()) WHERE id=? AND recipient_id=?",id,user)==0)
            throw error(404,"NOT_FOUND","通知不存在或不属于当前账号");
    }
}
