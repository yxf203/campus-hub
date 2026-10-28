package edu.campus.approval;

import edu.campus.identity.infrastructure.Accounts;
import java.time.*;
import java.sql.Types;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static edu.campus.approval.M2Models.*;

@Service
public class ClassroomService {
    private final NamedParameterJdbcTemplate db;
    public ClassroomService(NamedParameterJdbcTemplate db) { this.db=db; }
    private static final String CHECKED="""
        WITH checked AS (
          SELECT r.room_code,r.name,r.active,p.max_attendees,p.enabled,
            EXISTS(SELECT 1 FROM v_m1_m2_opening_window w WHERE w.room_code=r.room_code
              AND w.day_of_week=:dow AND w.opens_at<=CAST(:localStart AS time) AND w.closes_at>=CAST(:localEnd AS time)) AS opened,
            EXISTS(SELECT 1 FROM v_m1_m2_busy_window b WHERE b.room_code=r.room_code AND b.block_kind='PERSONAL'
              AND b.starts_at<:endsAt AND (b.ends_at IS NULL OR b.ends_at>:startsAt)) AS personal_busy,
            EXISTS(SELECT 1 FROM v_m1_m2_busy_window b WHERE b.room_code=r.room_code AND b.block_kind='M2'
              AND b.starts_at<:endsAt AND (b.ends_at IS NULL OR b.ends_at>:startsAt)) AS room_busy,
            EXISTS(SELECT 1 FROM v_m1_m2_busy_window b WHERE b.room_code=r.room_code AND b.block_kind='M3'
              AND b.starts_at<:endsAt AND (b.ends_at IS NULL OR b.ends_at>:startsAt)) AS maintenance_busy
          FROM v_m1_m2_room r LEFT JOIN m2_room_policy p ON p.room_code=r.room_code
          WHERE (r.department_code IS NULL OR r.department_code=:department)
            AND (:roomCode='' OR r.room_code=:roomCode)
            AND (:keyword='' OR position(lower(:keyword) in lower(r.room_code || ' ' || r.name))>0)
        )
        """;
    private static final String FILTER="""
        WHERE (:onlyAvailable=false OR (active AND enabled AND opened AND NOT personal_busy AND NOT room_busy
          AND NOT maintenance_busy AND max_attendees>=:attendees))
        """;
    @Transactional(readOnly=true)
    public ClassroomPage search(Accounts.CurrentUser user,OffsetDateTime start,OffsetDateTime end,String keyword,
        String roomCode,Integer attendees,boolean onlyAvailable,int page,int pageSize) {
        M2Validation.window(start,end,Instant.now());
        if(page<1 || page>100000 || pageSize<1 || pageSize>100 || (attendees!=null && attendees<1)) throw M2Exception.input("人数或分页参数不正确");
        var s=start.atZoneSameInstant(M2Validation.CAMPUS_ZONE); var e=end.atZoneSameInstant(M2Validation.CAMPUS_ZONE);
        var params=new MapSqlParameterSource().addValue("startsAt",start).addValue("endsAt",end)
            .addValue("dow",s.getDayOfWeek().getValue()).addValue("localStart",s.toLocalTime().toString())
            .addValue("localEnd",e.toLocalTime().toString()).addValue("department",user.departmentCode(),Types.VARCHAR)
            .addValue("keyword",M2Validation.text(keyword,"关键字",120,false)).addValue("roomCode",M2Validation.text(roomCode,"教室编号",64,false))
            .addValue("attendees",attendees==null?1:attendees).addValue("onlyAvailable",onlyAvailable)
            .addValue("limit",pageSize).addValue("offset",(page-1)*pageSize);
        Long total=db.queryForObject(CHECKED+"SELECT count(*) FROM checked "+FILTER,params,Long.class);
        var rooms=db.query(CHECKED+"SELECT * FROM checked "+FILTER+" ORDER BY room_code LIMIT :limit OFFSET :offset",params,(rs,n)->{
            List<String> reasons=new ArrayList<>();
            Integer max=rs.getObject("max_attendees",Integer.class);
            if(!rs.getBoolean("active")) reasons.add("ROOM_INACTIVE");
            if(max==null) reasons.add("POLICY_UNCONFIGURED");
            else if(!rs.getBoolean("enabled")) reasons.add("POLICY_DISABLED");
            if(max!=null && attendees!=null && attendees>max) reasons.add("CAPACITY_EXCEEDED");
            if(!rs.getBoolean("opened")) reasons.add("OUTSIDE_OPENING_HOURS");
            if(rs.getBoolean("personal_busy")) reasons.add("PERSONAL_BOOKING_CONFLICT");
            if(rs.getBoolean("room_busy")) reasons.add("ROOM_OCCUPANCY_CONFLICT");
            if(rs.getBoolean("maintenance_busy")) reasons.add("MAINTENANCE_CONFLICT");
            return new Classroom(rs.getString("room_code"),rs.getString("name"),rs.getBoolean("active"),max,
                reasons.isEmpty()?"AVAILABLE":"UNAVAILABLE",List.copyOf(reasons));
        });
        return new ClassroomPage(rooms,page,pageSize,total==null?0:total,OffsetDateTime.now(ZoneOffset.UTC));
    }
}
