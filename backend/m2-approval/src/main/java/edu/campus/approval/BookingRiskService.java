package edu.campus.approval;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookingRiskService {
    private final NamedParameterJdbcTemplate db;
    public BookingRiskService(NamedParameterJdbcTemplate db) { this.db=db; }

    public record Window(UUID applicationId,String roomCode,OffsetDateTime startsAt,OffsetDateTime endsAt,String status) {}
    public record Result(List<Window> items) {}

    @Transactional(readOnly=true)
    public Result lookup(List<String> roomCodes,OffsetDateTime startsAt,OffsetDateTime endsAt) {
        if(roomCodes==null || roomCodes.isEmpty() || roomCodes.size()>100 || startsAt==null || endsAt==null
                || !endsAt.isAfter(startsAt) || Duration.between(startsAt,endsAt).compareTo(Duration.ofDays(31))>0
                || startsAt.getYear()<2000 || endsAt.getYear()>9999)
            throw M2Exception.input("查询教室或时段无效");
        var codes=roomCodes.stream().map(code->M2Validation.text(code,"教室编号",64,true)).distinct().toList();
        var params=new MapSqlParameterSource().addValue("roomCodes",codes).addValue("startsAt",startsAt).addValue("endsAt",endsAt);
        var windows=db.query("""
            SELECT a.id AS application_id,a.room_code, greatest(a.starts_at,:startsAt) AS starts_at,
              least(a.ends_at,:endsAt) AS ends_at,
              CASE WHEN coalesce(c.status,a.status)='CONFIRMING' THEN 'APPROVED_AWAITING_RESOURCE_CONFIRMATION'
                   ELSE 'PENDING_REVIEW' END AS risk_status
            FROM m2_application a
            LEFT JOIN m2_approval_case c ON c.application_id=a.id
            LEFT JOIN m2_approval_policy p ON p.room_code=a.room_code
            WHERE a.room_code IN (:roomCodes) AND a.starts_at<:endsAt AND a.ends_at>:startsAt
              AND (
                (c.status='PENDING_REVIEW' AND c.deadline_at>now() AND a.starts_at>now())
                OR c.status='CONFIRMING'
                OR (c.id IS NULL AND a.status='PENDING_REVIEW' AND a.starts_at>now()
                    AND (p.room_code IS NULL OR NOT p.enabled OR a.applicant_id IN (p.initial_approver_id,p.final_approver_id)
                         OR a.created_at+make_interval(hours=>p.timeout_hours)>now()))
                OR (c.id IS NULL AND a.status='CONFIRMING' AND a.resource_confirmation IN ('NOT_REQUESTED','PENDING','UNKNOWN'))
              )
            ORDER BY a.room_code,starts_at,ends_at,risk_status,a.id
            """,params,(rs,n)->new Window(rs.getObject("application_id",UUID.class),rs.getString("room_code"),rs.getObject("starts_at",OffsetDateTime.class),
                rs.getObject("ends_at",OffsetDateTime.class),rs.getString("risk_status")));
        return new Result(windows);
    }
}
