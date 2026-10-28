package edu.campus.notification;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class NotificationDelivery {
    private final JdbcTemplate db;private final TransactionTemplate tx;
    public NotificationDelivery(JdbcTemplate db,PlatformTransactionManager manager) { this.db=db;this.tx=new TransactionTemplate(manager); }
    @Scheduled(fixedDelayString="${notifications.delivery-poll-ms:2000}",initialDelayString="${notifications.delivery-poll-ms:2000}")
    public void poll() {
        try { drain(); } catch(org.springframework.dao.DataAccessException ex) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Notification queue unavailable ({})",ex.getClass().getSimpleName());
        }
    }
    public void drain() {
        var ids=db.queryForList("SELECT id FROM d_notification_delivery WHERE delivered_at IS NULL AND next_retry_at<=now() ORDER BY created_at,id LIMIT 100",UUID.class);
        for(UUID id:ids) {
            try { deliver(id); }
            catch(RuntimeException ex) {
                // A distinct transaction records retry state; notification failure never changes business state.
                tx.executeWithoutResult(s->db.update("UPDATE d_notification_delivery SET attempts=attempts+1,last_error=?,next_retry_at=now()+make_interval(secs=>least(300,5*(attempts+1))) WHERE id=? AND delivered_at IS NULL",ex.getClass().getSimpleName(),id));
            }
        }
    }
    public void deliver(UUID id) {
        tx.executeWithoutResult(s->{
            var locked=db.queryForList("SELECT id FROM d_notification_delivery WHERE id=? AND delivered_at IS NULL AND next_retry_at<=now() FOR UPDATE SKIP LOCKED",id);
            if(locked.isEmpty()) return;
            db.update("""
                INSERT INTO d_notification(delivery_id,source,recipient_id,type,title,content,object_type,object_id,target_path,occurred_at)
                SELECT id,source,recipient_id,type,title,content,object_type,object_id,target_path,occurred_at FROM d_notification_delivery WHERE id=?
                ON CONFLICT(delivery_id) DO NOTHING
                """,id);
            db.update("UPDATE d_notification_delivery SET delivered_at=now(),attempts=attempts+1,last_error=NULL WHERE id=?",id);
        });
    }
}
