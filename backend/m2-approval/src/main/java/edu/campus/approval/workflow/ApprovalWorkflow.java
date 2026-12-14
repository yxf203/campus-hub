package edu.campus.approval.workflow;

import edu.campus.approval.M2Exception;
import edu.campus.identity.infrastructure.Accounts;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

@Service
public class ApprovalWorkflow {
    private final JdbcTemplate db; private final Accounts accounts; private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final OccupancyGateway gateway;
    private static final String FIELDS="""
        a.id application_id,a.application_no,a.applicant_name_snapshot,a.room_code,a.room_name_snapshot,
        room.building_code,room.building_name,
        a.starts_at,a.ends_at,a.activity_name,a.purpose,a.expected_attendees,a.remarks,a.created_at submitted_at
        """;
    private static final String ROOM_JOIN=" LEFT JOIN v_m1_m2_room room ON room.room_code=a.room_code ";
    private static final String OWN_JOIN=" FROM m2_application a LEFT JOIN m2_approval_case c ON c.application_id=a.id"+ROOM_JOIN;
    private static final String TASK_SELECT="SELECT t.id task_id,t.status task_status,t.level task_level,t.deadline_at task_deadline,"+
        "c.id case_id,c.status approval_status,c.current_level,c.last_error,c.closure_reason,c.closed_at,c.resource_state,c.termination_kind,"+FIELDS+
        " FROM m2_approval_task t JOIN m2_approval_case c ON c.id=t.case_id JOIN m2_application a ON a.id=c.application_id"+ROOM_JOIN;
    private static final String OWN_FIELDS="""
        ,c.id case_id,coalesce(c.status,a.status) approval_status,c.current_level,c.deadline_at,
        c.last_error,c.closure_reason,c.closed_at,coalesce(c.resource_state,a.resource_confirmation) resource_state,
        c.termination_kind,(c.id IS NOT NULL) flow_configured,
        coalesce((a.starts_at>now() AND (
          (c.id IS NULL AND a.status='PENDING_REVIEW') OR
          (c.status='PENDING_REVIEW' AND c.current_level=1 AND c.deadline_at>now())
        )),false) can_withdraw
        """;
    public ApprovalWorkflow(JdbcTemplate db,Accounts accounts,PlatformTransactionManager manager,OccupancyGateway gateway) {
        this.db=db;this.accounts=accounts;this.tx=new TransactionTemplate(manager);this.gateway=gateway;
        this.readTx=new TransactionTemplate(manager);
        this.readTx.setReadOnly(true);
        this.readTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    private Accounts.CurrentUser user(Principal p,String permission) {
        if(p==null) throw error(401,"UNAUTHENTICATED","请先登录");
        Accounts.CurrentUser u;
        try { u=accounts.current(p.getName()); }
        catch(org.springframework.dao.EmptyResultDataAccessException ex) { throw error(401,"UNAUTHENTICATED","账号已停用"); }
        if(!u.permissions().contains("workspace:read") || (permission!=null&&!u.permissions().contains(permission)))
            throw error(403,"FORBIDDEN","没有审批权限");
        return u;
    }
    private static M2Exception error(int status,String code,String message) { return new M2Exception(status,code,message); }
    private void record(UUID caseId,UUID taskId,Long actor,String action,String comment,UUID request) {
        db.update("INSERT INTO m2_approval_record(case_id,task_id,actor_id,action,comment,request_id) VALUES (?,?,?,?,?,?)",
            caseId,taskId,actor,action,comment,request);
    }
    // Importing is atomic and idempotent, and never changes the teammate's application/event tables.
    public void importApplications() {
        tx.executeWithoutResult(s->{
            db.queryForObject("SELECT pg_advisory_xact_lock(20261026,11)",Object.class);
            var rows=db.queryForList("""
                SELECT a.*,p.initial_approver_id,p.final_approver_id,
                  least(a.created_at+make_interval(hours=>p.timeout_hours),a.starts_at) deadline
                FROM m2_application a JOIN m2_approval_policy p USING(room_code)
                WHERE p.enabled AND a.status='PENDING_REVIEW'
                AND a.applicant_id NOT IN (p.initial_approver_id,p.final_approver_id)
                AND NOT EXISTS(SELECT FROM m2_approval_case c WHERE c.application_id=a.id)
                ORDER BY a.created_at LIMIT 100
                """);
            for(var a:rows) {
                UUID id=UUID.randomUUID();
                db.update("""
                    INSERT INTO m2_approval_case(id,application_id,applicant_id,room_code,starts_at,ends_at,deadline_at)
                    VALUES (?,?,?,?,?,?,?)
                    """,id,a.get("id"),a.get("applicant_id"),a.get("room_code"),a.get("starts_at"),a.get("ends_at"),a.get("deadline"));
                for(int level=1;level<=2;level++) db.update("""
                    INSERT INTO m2_approval_task(case_id,applicant_id,level,assignee_id,status,deadline_at) VALUES (?,?,?,?,?,?)
                    """,id,a.get("applicant_id"),level,a.get(level==1?"initial_approver_id":"final_approver_id"),level==1?"PENDING":"WAITING",a.get("deadline"));
                record(id,null,null,"SUBMITTED","已建立两级审批流程",UUID.randomUUID());
            }
        });
    }
    public void expire() {
        tx.executeWithoutResult(s->{
            var rows=db.queryForList("SELECT id FROM m2_approval_case WHERE status='PENDING_REVIEW' AND deadline_at<=now() FOR UPDATE SKIP LOCKED");
            for(var row:rows) {
                UUID id=(UUID)row.get("id");
                db.update("UPDATE m2_approval_case SET status='EXPIRED',closed_at=now(),closure_reason='审批超时',updated_at=now(),version=version+1 WHERE id=?",id);
                db.update("UPDATE m2_approval_task SET status='EXPIRED',resolved_at=now() WHERE case_id=? AND status IN ('WAITING','PENDING')",id);
                record(id,null,null,"EXPIRED","审批超时，流程终止",UUID.randomUUID());
            }
        });
    }
    private void refresh() { importApplications();expire(); }
    private static final String PENDING_FILTER=" AND t.status='PENDING' AND c.status='PENDING_REVIEW' AND t.level=c.current_level AND c.deadline_at>now()";
    public Object tasks(Principal p,String status,int page,int pageSize) {
        var u=user(p,"m2:approval:read");paging(page,pageSize);refresh();
        String filter=switch(status) {
            case "PENDING" -> PENDING_FILTER;
            case "PROCESSED" -> " AND t.status IN ('APPROVED','REJECTED')";
            case "INVALID" -> " AND t.status IN ('CANCELLED','EXPIRED')";
            default -> throw error(400,"INVALID_INPUT","任务筛选无效");
        };
        return readTx.execute(s->{
            String count="SELECT count(*) FROM m2_approval_task t JOIN m2_approval_case c ON c.id=t.case_id WHERE t.assignee_id=?";
            long total=db.queryForObject(count+filter,Long.class,u.id());
            long pending=status.equals("PENDING") ? total : db.queryForObject(count+PENDING_FILTER,Long.class,u.id());
            String order=status.equals("PENDING")?"a.starts_at,a.created_at,t.id":"t.deadline_at,t.id";
            var items=db.queryForList(TASK_SELECT+" WHERE t.assignee_id=?"+filter+" ORDER BY "+order+" LIMIT ? OFFSET ?",u.id(),pageSize,(page-1)*pageSize);
            return Map.of("items",items,"total",total,"pendingCount",pending,"page",page,"pageSize",pageSize);
        });
    }
    private static void paging(int page,int size) { if(page<1||page>100000||size<1||size>100) throw error(400,"INVALID_INPUT","分页参数无效"); }
    public Object detail(Principal p,UUID task) {
        var u=user(p,"m2:approval:read");refresh();
        return readTx.execute(s->{
            var found=db.queryForList(TASK_SELECT+" WHERE t.id=? AND t.assignee_id=? AND t.status<>'WAITING'",task,u.id());
            if(found.isEmpty()) throw error(404,"NOT_FOUND","任务不存在或不属于当前账号");
            return withHistory(found.getFirst());
        });
    }
    private Object withHistory(Map<String,Object> item) {
        return Map.of("application",item,"steps",db.queryForList("""
            SELECT t.id,t.level,t.status,t.deadline_at,t.resolved_at,u.display_name approver_name
            FROM m2_approval_task t JOIN iam_user u ON u.id=t.assignee_id WHERE t.case_id=? ORDER BY t.level
            """,item.get("case_id")),"history",db.queryForList("""
            SELECT 'APPLICATION_SUBMITTED' action,'申请已提交' comment,e.created_at,NULL::smallint level,u.display_name actor_name
            FROM m2_application_event e LEFT JOIN iam_user u ON u.id=e.actor_id
            WHERE e.application_id=? AND e.event_type='SUBMITTED'
            UNION ALL
            SELECT r.action,r.comment,r.created_at,t.level,u.display_name actor_name FROM m2_approval_record r
            LEFT JOIN m2_approval_task t ON t.id=r.task_id LEFT JOIN iam_user u ON u.id=r.actor_id
            WHERE r.case_id=? ORDER BY created_at
            """,item.get("application_id"),item.get("case_id")));
    }
    public Object decide(Principal p,UUID task,ApprovalController.Decision input) {
        var u=user(p,"m2:approval:decide");user(p,"m2:approval:read");
        if(input==null||input.requestId()==null||!Set.of("APPROVED","REJECTED").contains(Objects.toString(input.decision(),"")))
            throw error(400,"INVALID_INPUT","请选择有效审批决定并提供请求标识");
        String comment=Objects.toString(input.comment(),"").strip();
        if(comment.length()>1000||(input.decision().equals("REJECTED")&&comment.isEmpty())) throw error(400,"INVALID_INPUT","驳回须填写原因，意见最多1000字");
        refresh();
        try { tx.executeWithoutResult(s->{
            var locked=db.queryForList("""
                SELECT c.id,c.status,c.current_level,c.applicant_id,c.deadline_at,t.status task_status,t.level
                FROM m2_approval_case c JOIN m2_approval_task t ON t.case_id=c.id
                WHERE t.id=? AND t.assignee_id=? FOR UPDATE OF c,t
                """,task,u.id());
            if(locked.isEmpty()) throw error(404,"NOT_FOUND","任务不存在或不属于当前账号");
            var c=locked.getFirst(); UUID id=(UUID)c.get("id");
            var old=db.queryForList("SELECT task_id,actor_id,action,comment FROM m2_approval_record WHERE request_id=?",input.requestId());
            if(!old.isEmpty()) {
                var r=old.getFirst();
                if(!task.equals(r.get("task_id"))||!Objects.equals(((Number)r.get("actor_id")).longValue(),u.id())||!input.decision().equals(r.get("action"))||!comment.equals(r.get("comment")))
                    throw error(409,"IDEMPOTENCY_CONFLICT","该请求标识已用于其他审批内容");
                return;
            }
            boolean inTime=Boolean.TRUE.equals(db.queryForObject("SELECT deadline_at>clock_timestamp() FROM m2_approval_case WHERE id=?",Boolean.class,id));
            if(!inTime||!c.get("status").equals("PENDING_REVIEW")||!c.get("task_status").equals("PENDING")||!c.get("level").equals(c.get("current_level"))||((Number)c.get("applicant_id")).longValue()==u.id())
                throw error(409,"TASK_NOT_ACTIONABLE","任务已处理、失效或不是当前审批级别，请刷新");
            db.update("UPDATE m2_approval_task SET status=?,resolved_at=now() WHERE id=?",input.decision(),task);
            record(id,task,u.id(),input.decision(),comment,input.requestId());
            if(input.decision().equals("REJECTED")) {
                db.update("UPDATE m2_approval_case SET status='REJECTED',closed_at=now(),closure_reason=?,version=version+1,updated_at=now() WHERE id=?",comment,id);
                db.update("UPDATE m2_approval_task SET status='CANCELLED',resolved_at=now() WHERE case_id=? AND status IN ('PENDING','WAITING')",id);
            } else if(((Number)c.get("level")).intValue()==1) {
                db.update("UPDATE m2_approval_task SET status='PENDING' WHERE case_id=? AND level=2 AND status='WAITING'",id);
                db.update("UPDATE m2_approval_case SET current_level=2,version=version+1,updated_at=now() WHERE id=?",id);
            } else {
                db.update("UPDATE m2_approval_case SET status='CONFIRMING',resource_state='PENDING',resource_version=1,next_retry_at=now(),version=version+1,updated_at=now() WHERE id=?",id);
            }
        }); } catch(org.springframework.dao.DataIntegrityViolationException ex) {
            throw error(409,"CONFLICT","审批记录重复或教室最终占用时段冲突，请刷新");
        }
        return detail(p,task);
    }
    public Object own(Principal p,int page,int size) {
        return own(p,page,size,"ALL",null,null);
    }
    public Object own(Principal p,int page,int size,String status,LocalDate from,LocalDate to) {
        return own(p,page,size,status,from,to,null);
    }
    public Object own(Principal p,int page,int size,String status,LocalDate from,LocalDate to,String roomKeyword) {
        var u=user(p,null);paging(page,size);
        String keyword=roomKeyword==null?"":roomKeyword.strip();
        if(keyword.length()>64) throw error(400,"INVALID_INPUT","教室编号不能超过64个字符");
        if(!Set.of("ALL","PENDING_REVIEW","CONFIRMING","APPROVED","REJECTED","WITHDRAWN","EXPIRED","RESOURCE_CONFLICT","CANCELLING").contains(status)
            || (from!=null&&to!=null&&from.isAfter(to))) throw error(400,"INVALID_INPUT","筛选状态或提交日期范围无效");
        refresh();
        var args=new ArrayList<Object>();args.add(u.id());
        String condition=" WHERE a.applicant_id=?";
        if(!keyword.isEmpty()) {
            condition+=" AND strpos(lower(a.room_code),lower(?))>0";
            args.add(keyword);
        }
        if(!status.equals("ALL")) { condition+=" AND coalesce(c.status,a.status)=?";args.add(status); }
        ZoneId zone=ZoneId.of("Asia/Shanghai");
        if(from!=null) { condition+=" AND a.created_at>=?";args.add(from.atStartOfDay(zone).toOffsetDateTime()); }
        if(to!=null) { condition+=" AND a.created_at<?";args.add(to.plusDays(1).atStartOfDay(zone).toOffsetDateTime()); }
        String where=condition;
        return readTx.execute(s->{
            long total=db.queryForObject("SELECT count(*)"+OWN_JOIN+where,Long.class,args.toArray());
            var paged=new ArrayList<>(args);paged.add(size);paged.add((page-1)*size);
            return Map.of("items",db.queryForList("SELECT "+FIELDS+OWN_FIELDS+OWN_JOIN+where+" ORDER BY a.created_at DESC,a.id LIMIT ? OFFSET ?",paged.toArray()),
                "total",total,"page",page,"pageSize",size);
        });
    }
    public Object ownDetail(Principal p,UUID app) {
        var u=user(p,null);refresh();
        return readTx.execute(s->{
            var rows=db.queryForList("SELECT "+FIELDS+OWN_FIELDS+OWN_JOIN+" WHERE a.id=? AND a.applicant_id=?",app,u.id());
            if(rows.isEmpty()) throw error(404,"NOT_FOUND","未找到本人申请");
            return withHistory(rows.getFirst());
        });
    }
    public Object withdraw(Principal p,UUID app,ApprovalController.Withdrawal input) {
        var u=user(p,null);
        if(input==null||input.requestId()==null) throw error(400,"INVALID_INPUT","撤回须提供有效请求标识");
        String reason=Objects.toString(input.reason(),"申请人主动撤回").strip();
        if(reason.isEmpty()||reason.length()>1000||reason.indexOf('\0')>=0) throw error(400,"INVALID_INPUT","撤回原因须为1–1000字");
        refresh();
        try { tx.executeWithoutResult(s->{
            // Same lock as import: a case-less withdrawal cannot race a new workflow import.
            db.queryForObject("SELECT pg_advisory_xact_lock(20261026,11)",Object.class);
            var applications=db.queryForList("SELECT * FROM m2_application WHERE id=? AND applicant_id=?",app,u.id());
            if(applications.isEmpty()) throw error(404,"NOT_FOUND","未找到本人申请");
            var a=applications.getFirst();
            var cases=db.queryForList("SELECT * FROM m2_approval_case WHERE application_id=? FOR UPDATE",app);
            var previous=db.queryForList("SELECT * FROM m2_approval_record WHERE request_id=?",input.requestId());
            if(!previous.isEmpty()) {
                var old=previous.getFirst();
                if(cases.isEmpty()||!old.get("case_id").equals(cases.getFirst().get("id"))||!Objects.equals(old.get("actor_id"),u.id())
                    ||!old.get("action").equals("WITHDRAWN")||!old.get("comment").equals(reason))
                    throw error(409,"IDEMPOTENCY_CONFLICT","该请求标识已用于其他操作");
                return;
            }
            if(!Boolean.TRUE.equals(db.queryForObject("SELECT starts_at>clock_timestamp() FROM m2_application WHERE id=?",Boolean.class,app)))
                throw error(409,"WITHDRAWAL_NOT_ALLOWED","使用时段已经开始，不能撤回");
            UUID id;
            if(cases.isEmpty()) {
                if(!a.get("status").equals("PENDING_REVIEW")) throw error(409,"WITHDRAWAL_NOT_ALLOWED","当前申请不能撤回");
                id=UUID.randomUUID();
                db.update("""
                    INSERT INTO m2_approval_case(id,application_id,applicant_id,room_code,starts_at,ends_at,status,deadline_at,
                      termination_kind,closed_at,closure_reason)
                    VALUES (?,?,?,?,?,?,'WITHDRAWN',?,'WITHDRAWN',now(),?)
                    """,id,app,u.id(),a.get("room_code"),a.get("starts_at"),a.get("ends_at"),a.get("starts_at"),reason);
            } else {
                var c=cases.getFirst();id=(UUID)c.get("id");String state=(String)c.get("status");
                if(!state.equals("PENDING_REVIEW")||!Objects.equals(c.get("current_level"),1))
                    throw error(409,"WITHDRAWAL_NOT_ALLOWED","仅第一级尚未通过的待审批申请可以撤回，请刷新");
                if(state.equals("PENDING_REVIEW")&&!Boolean.TRUE.equals(db.queryForObject("SELECT deadline_at>clock_timestamp() FROM m2_approval_case WHERE id=?",Boolean.class,id)))
                    throw error(409,"WITHDRAWAL_NOT_ALLOWED","申请已超时，不能撤回");
                db.update("""
                    UPDATE m2_approval_case SET status='WITHDRAWN',termination_kind='WITHDRAWN',closure_reason=?,
                    closed_at=now(),next_retry_at=NULL,last_error=NULL,version=version+1,updated_at=now() WHERE id=?
                    """,reason,id);
                db.update("UPDATE m2_approval_task SET status='CANCELLED',resolved_at=now() WHERE case_id=? AND status IN ('PENDING','WAITING')",id);
            }
            record(id,null,u.id(),"WITHDRAWN",reason,input.requestId());
        }); } catch(org.springframework.dao.DataIntegrityViolationException ex) {
            throw error(409,"CONFLICT","申请状态已变化或请求标识重复，请刷新确认");
        }
        return ownDetail(p,app);
    }
    @Scheduled(fixedDelayString="${m2.approval.poll-ms:2000}")
    public void poll() {
        try { refresh();synchronizeResource(); }
        catch(org.springframework.dao.DataAccessException ex) {
            // Startup before an explicitly-run migration may temporarily lack extension tables.
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Approval worker database operation failed ({})",ex.getClass().getSimpleName());
        }
    }
    public void synchronizeResource() {
        var command=tx.execute(s->{
            var rows=db.queryForList("SELECT * FROM m2_approval_case WHERE status IN ('CONFIRMING','CANCELLING') AND next_retry_at<=now() ORDER BY (status='CANCELLING') DESC,next_retry_at LIMIT 1 FOR UPDATE SKIP LOCKED");
            if(rows.isEmpty()) return null;
            var c=rows.getFirst();UUID id=(UUID)c.get("id");
            if(c.get("status").equals("CONFIRMING")&&Boolean.TRUE.equals(db.queryForObject("SELECT starts_at<=now() FROM m2_approval_case WHERE id=?",Boolean.class,id))) {
                db.update("UPDATE m2_approval_case SET status='CANCELLING',termination_kind='EXPIRED',closure_reason='使用开始前未完成资源确认',resource_state='RELEASE_PENDING',resource_version=resource_version+1 WHERE id=?",id);
                c=db.queryForMap("SELECT * FROM m2_approval_case WHERE id=?",id);
            }
            db.update("UPDATE m2_approval_case SET next_retry_at=now()+interval '30 seconds' WHERE id=?",id);
            return c;
        });
        if(command==null) return;
        var result=gateway.send(command);UUID id=(UUID)command.get("id");long version=((Number)command.get("resource_version")).longValue();
        tx.executeWithoutResult(s->{
            var rows=db.queryForList("SELECT * FROM m2_approval_case WHERE id=? AND resource_version=? AND status IN ('CONFIRMING','CANCELLING') FOR UPDATE",id,version);
            if(rows.isEmpty()) return;
            boolean release=command.get("status").equals("CANCELLING");
            String terminal="WITHDRAWN".equals(command.get("termination_kind"))?"WITHDRAWN":"EXPIRED";
            if(result.equals("OK")) {
                db.update("UPDATE m2_approval_case SET status=?,resource_state=?,next_retry_at=NULL,last_error=NULL,closed_at=CASE WHEN ? THEN now() ELSE NULL END,version=version+1,updated_at=now() WHERE id=?",
                    release?terminal:"APPROVED",release?"RELEASED":"CONFIRMED",release,id);
                record(id,null,null,release?"RESOURCE_RELEASED":"RESOURCE_CONFIRMED",release?"已释放本申请占用":"整教室占用已确认",UUID.randomUUID());
            } else if(result.equals("CONFLICT")&&!release) {
                db.update("UPDATE m2_approval_case SET status='RESOURCE_CONFLICT',resource_state='CONFLICT',next_retry_at=NULL,last_error='教室占用冲突',closed_at=now(),version=version+1,updated_at=now() WHERE id=?",id);
                record(id,null,null,"RESOURCE_CONFLICT","已有冲突占用，未最终批准",UUID.randomUUID());
            } else db.update("UPDATE m2_approval_case SET resource_state=?,last_error=?,next_retry_at=now()+interval '30 seconds',updated_at=now() WHERE id=?",release?"RELEASE_PENDING":"UNKNOWN",result,id);
        });
    }
}
