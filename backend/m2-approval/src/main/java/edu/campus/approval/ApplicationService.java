package edu.campus.approval;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.identity.infrastructure.Accounts;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static edu.campus.approval.M2Models.*;

@Service
public class ApplicationService {
    private final JdbcTemplate db;
    private final ClassroomService classrooms;
    private final ObjectMapper json;
    public ApplicationService(JdbcTemplate db,ClassroomService classrooms,ObjectMapper json) { this.db=db; this.classrooms=classrooms; this.json=json; }
    private static final RowMapper<Application> MAPPER=(rs,n)->new Application(rs.getObject("id",UUID.class),rs.getString("application_no"),
        new Applicant(rs.getLong("applicant_id"),rs.getString("applicant_name_snapshot")),rs.getString("room_code"),rs.getString("room_name_snapshot"),
        rs.getInt("max_attendees_snapshot"),rs.getObject("starts_at",OffsetDateTime.class),rs.getObject("ends_at",OffsetDateTime.class),
        rs.getString("activity_name"),rs.getString("purpose"),rs.getInt("expected_attendees"),rs.getString("remarks"),rs.getString("status"),
        rs.getString("resource_confirmation"),rs.getObject("created_at",OffsetDateTime.class),rs.getObject("updated_at",OffsetDateTime.class),rs.getLong("version"));
    public Application own(long applicant,UUID id) { return find("id",applicant,id); }
    public Application byRequest(long applicant,UUID key) { return find("request_key",applicant,key); }
    private Application find(String column,long applicant,UUID value) {
        var found=db.query("SELECT * FROM m2_application WHERE applicant_id=? AND "+column+"=?",MAPPER,applicant,value);
        if(found.isEmpty()) throw new M2Exception(404,"APPLICATION_NOT_FOUND","未找到本人申请；请求仍在处理时请稍后再查");
        return found.getFirst();
    }
    @Transactional
    public Submission submit(Accounts.CurrentUser user,UUID key,ApplicationInput raw,UUID requestId) {
        var input=M2Validation.normalize(raw);
        String hash=fingerprint(input);
        // Serialize this applicant's submissions, including concurrent different keys for the same intent.
        db.execute((ConnectionCallback<Void>) connection->{
            try(var ps=connection.prepareStatement("SELECT pg_advisory_xact_lock(20261025,?)")) {
                ps.setInt(1,Long.hashCode(user.id())); ps.execute();
            }
            return null;
        });
        var hashes=db.queryForList("SELECT request_hash FROM m2_application WHERE applicant_id=? AND request_key=?",String.class,user.id(),key);
        if(!hashes.isEmpty()) {
            if(!hashes.getFirst().equals(hash)) throw new M2Exception(409,"IDEMPOTENCY_CONFLICT","同一提交标识不能用于不同的申请内容");
            return new Submission(byRequest(user.id(),key),false);
        }
        var rooms=classrooms.search(user,input.startsAt(),input.endsAt(),"",input.roomCode(),input.expectedAttendees(),false,1,1).items();
        if(rooms.isEmpty()) throw new M2Exception(404,"ROOM_NOT_FOUND","教室不存在或不在可申请范围内");
        var room=rooms.getFirst();
        if(!room.availability().equals("AVAILABLE")) {
            var conflicts=classrooms.conflicts(user,input.startsAt(),input.endsAt(),input.roomCode(),input.expectedAttendees());
            throw new M2Exception(409,"ROOM_UNAVAILABLE","所选时段当前不可申请，请查看冲突时段并刷新查询结果",conflicts);
        }
        if(Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM m2_application WHERE applicant_id=? AND room_code=? AND starts_at=? AND ends_at=?
                AND status IN ('PENDING_REVIEW','CONFIRMING','APPROVED'))
            """,Boolean.class,user.id(),input.roomCode(),input.startsAt(),input.endsAt())))
            throw new M2Exception(409,"DUPLICATE_ACTIVE_APPLICATION","您已提交该教室同一时段的有效申请，请勿重复提交");
        UUID id=UUID.randomUUID(); String number="M2-"+id.toString().replace("-","").toUpperCase(Locale.ROOT);
        db.update("""
            INSERT INTO m2_application(id,application_no,applicant_id,applicant_name_snapshot,room_code,room_name_snapshot,
                max_attendees_snapshot,starts_at,ends_at,activity_name,purpose,expected_attendees,remarks,request_key,request_hash)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,id,number,user.id(),user.displayName(),room.roomCode(),room.name(),room.maxAttendees(),input.startsAt(),input.endsAt(),
            input.activityName(),input.purpose(),input.expectedAttendees(),input.remarks(),key,hash);
        db.update("INSERT INTO m2_application_event(application_id,event_type,actor_id,request_id) VALUES (?,'SUBMITTED',?,?)",id,user.id(),requestId);
        return new Submission(own(user.id(),id),true);
    }
    private String fingerprint(ApplicationInput input) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsString(input).getBytes(StandardCharsets.UTF_8))); }
        catch(JsonProcessingException | java.security.NoSuchAlgorithmException e) { throw new IllegalStateException("Cannot fingerprint application",e); }
    }
}
