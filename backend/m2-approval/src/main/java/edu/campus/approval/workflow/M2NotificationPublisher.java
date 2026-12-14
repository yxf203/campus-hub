package edu.campus.approval.workflow;

import edu.campus.notification.NotificationService;
import java.time.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Replays committed M2 facts. No callback into M1 and no business transaction depends on D. */
@Service
public class M2NotificationPublisher {
    private final JdbcTemplate db;private final NotificationService notifications;private final int reminderMinutes;
    public M2NotificationPublisher(JdbcTemplate db,NotificationService notifications,@Value("${m2.approval.reminder-minutes:30}") int minutes) {
        if(minutes<1||minutes>1440) throw new IllegalArgumentException("Reminder minutes must be 1–1440");
        this.db=db;this.notifications=notifications;this.reminderMinutes=minutes;
    }
    private static final String EVENTS="""
        WITH events AS (
          SELECT 'submission:'||e.id event_key,a.applicant_id recipient_id,'M2_APPLICATION_SUBMITTED' type,
            '整教室申请已提交' title,
            '申请已提交，最新进度请查看申请详情。' content,
            'APPLICATION' object_type,a.id object_id,'/app/m2/approval/applications/'||a.id target_path,e.created_at occurred_at,
            a.room_name_snapshot room_name,a.starts_at,a.ends_at
          FROM m2_application_event e JOIN m2_application a ON a.id=e.application_id
          WHERE e.event_type='SUBMITTED'
          UNION ALL
          SELECT 'withdrawn:'||c.id,c.applicant_id,'M2_APPLICATION_WITHDRAWN','整教室申请已撤回',
            '申请已撤回，审批流程已终止。','APPLICATION',a.id,'/app/m2/approval/applications/'||a.id,
            c.closed_at,a.room_code,a.starts_at,a.ends_at
          FROM m2_approval_case c JOIN m2_application a ON a.id=c.application_id
          WHERE c.status='WITHDRAWN' AND c.closed_at IS NOT NULL
          UNION ALL
          SELECT 'record:'||r.id,c.applicant_id,
            CASE r.action WHEN 'APPROVED' THEN CASE WHEN t.level=1 THEN 'M2_INITIAL_APPROVED' ELSE 'M2_APPROVAL_COMPLETE' END
              WHEN 'REJECTED' THEN 'M2_REJECTED' WHEN 'RESOURCE_CONFIRMED' THEN 'M2_RESERVATION_CONFIRMED'
              WHEN 'RESOURCE_CONFLICT' THEN 'M2_RESOURCE_CONFLICT' ELSE 'M2_EXPIRED' END,
            CASE r.action WHEN 'APPROVED' THEN CASE WHEN t.level=1 THEN '第一级审批已通过' ELSE '审批已完成，等待资源确认' END
              WHEN 'REJECTED' THEN '整教室申请已驳回' WHEN 'RESOURCE_CONFIRMED' THEN '整教室预约最终成功'
              WHEN 'RESOURCE_CONFLICT' THEN '资源确认失败' ELSE '整教室申请已超时撤销' END,
            CASE r.action WHEN 'APPROVED' THEN CASE WHEN t.level=1 THEN '正在等待第二级审批。' ELSE '两级审批均通过；资源尚未确认，暂未预约成功。' END
              WHEN 'REJECTED' THEN '驳回原因：'||r.comment WHEN 'RESOURCE_CONFIRMED' THEN 'M1已确认整室占用，预约最终成立。'
              WHEN 'RESOURCE_CONFLICT' THEN '审批已通过，但资源确认存在冲突：'||r.comment ELSE coalesce(c.closure_reason,r.comment) END,
            'APPLICATION',a.id,'/app/m2/approval/applications/'||a.id,r.created_at,a.room_name_snapshot,a.starts_at,a.ends_at
          FROM m2_approval_record r JOIN m2_approval_case c ON c.id=r.case_id JOIN m2_application a ON a.id=c.application_id
          LEFT JOIN m2_approval_task t ON t.id=r.task_id
          WHERE r.action IN ('APPROVED','REJECTED','EXPIRED','RESOURCE_CONFIRMED','RESOURCE_CONFLICT')
            OR (r.action='RESOURCE_RELEASED' AND c.termination_kind='EXPIRED')
          UNION ALL
          SELECT 'activation:'||r.id,t.assignee_id,'M2_APPROVAL_TASK','有新的待审批教室申请',
            '第'||t.level||'级审批；申请人：'||a.applicant_name_snapshot||'；用途：'||a.purpose||'；截止：'||
            to_char(t.deadline_at AT TIME ZONE 'Asia/Shanghai','YYYY-MM-DD HH24:MI')||'（上海时间）。',
            'APPROVAL_TASK',t.id,'/app/m2/approval/tasks/'||t.id,r.created_at,a.room_name_snapshot,a.starts_at,a.ends_at
          FROM m2_approval_record r JOIN m2_approval_case c ON c.id=r.case_id JOIN m2_application a ON a.id=c.application_id
          LEFT JOIN m2_approval_task previous ON previous.id=r.task_id
          JOIN m2_approval_task t ON t.case_id=c.id AND t.level=CASE WHEN r.action='SUBMITTED' THEN 1 ELSE 2 END
          WHERE r.action='SUBMITTED' OR (r.action='APPROVED' AND previous.level=1)
          UNION ALL
          SELECT 'withdrawal:'||r.id,t.assignee_id,'M2_TASK_WITHDRAWN','申请人已撤回，审批任务失效',
            '申请人已撤回此申请，无需继续处理。','APPROVAL_TASK',t.id,'/app/m2/approval/tasks/'||t.id,
            r.created_at,a.room_name_snapshot,a.starts_at,a.ends_at
          FROM m2_approval_record r JOIN m2_approval_case c ON c.id=r.case_id JOIN m2_application a ON a.id=c.application_id
          JOIN m2_approval_task t ON t.case_id=c.id AND t.level=1 WHERE r.action='WITHDRAWN'
          UNION ALL
          SELECT 'reminder:'||t.id,t.assignee_id,'M2_TASK_DUE','审批任务即将截止',
            '第'||t.level||'级审批尚未处理；截止：'||to_char(t.deadline_at AT TIME ZONE 'Asia/Shanghai','YYYY-MM-DD HH24:MI')||'（上海时间）。',
            'APPROVAL_TASK',t.id,'/app/m2/approval/tasks/'||t.id,
            t.deadline_at-make_interval(mins=>?),a.room_name_snapshot,a.starts_at,a.ends_at
          FROM m2_approval_task t JOIN m2_approval_case c ON c.id=t.case_id JOIN m2_application a ON a.id=c.application_id
          WHERE t.status='PENDING' AND t.level=c.current_level AND c.status='PENDING_REVIEW'
            AND t.deadline_at>now() AND t.deadline_at<=now()+make_interval(mins=>?)
          UNION ALL
          SELECT 'delay:'||c.id||':'||c.resource_version,c.applicant_id,'M2_RESOURCE_DELAYED','资源确认暂未完成',
            '两级审批已通过，但资源确认暂未完成：'||c.last_error||'。系统会继续重试，请稍后查看申请详情。',
            'APPLICATION',a.id,'/app/m2/approval/applications/'||a.id,c.updated_at,a.room_name_snapshot,a.starts_at,a.ends_at
          FROM m2_approval_case c JOIN m2_application a ON a.id=c.application_id
          WHERE c.status='CONFIRMING' AND c.last_error IS NOT NULL
        )
        SELECT e.* FROM events e JOIN iam_user recipient ON recipient.id=e.recipient_id WHERE NOT EXISTS (
          SELECT 1 FROM d_notification_delivery d WHERE d.source='M2' AND d.event_key=e.event_key AND d.recipient_id=e.recipient_id AND d.type=e.type
        ) ORDER BY e.occurred_at,e.event_key LIMIT 100
        """;
    @Scheduled(fixedDelayString="${m2.notifications.poll-ms:2000}",initialDelayString="${m2.notifications.poll-ms:2000}")
    public void poll() {
        try { publish(); } catch(org.springframework.dao.DataAccessException ex) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("M2 notification projection unavailable ({})",ex.getClass().getSimpleName());
        }
    }
    public void publish() {
        var rows=db.queryForList(EVENTS,reminderMinutes,reminderMinutes);
        for(var row:rows) {
            var zone=ZoneId.of("Asia/Shanghai");var format=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
            String window=format.format(((java.sql.Timestamp)row.get("starts_at")).toInstant().atZone(zone))+" — "+format.format(((java.sql.Timestamp)row.get("ends_at")).toInstant().atZone(zone));
            String content=row.get("content")+"\n教室："+row.get("room_name")+"；时段："+window+"（上海时间）。";
            // Long user input is bounded to the public notification contract; authoritative detail stays in M2.
            if(content.length()>2000) content=content.substring(0,1999)+"…";
            notifications.enqueue("M2",new NotificationService.Command(row.get("event_key").toString(),((Number)row.get("recipient_id")).longValue(),
                row.get("type").toString(),row.get("title").toString(),content,row.get("object_type").toString(),row.get("object_id").toString(),
                row.get("target_path").toString(),((java.sql.Timestamp)row.get("occurred_at")).toInstant().atOffset(ZoneOffset.UTC)));
        }
    }
}
