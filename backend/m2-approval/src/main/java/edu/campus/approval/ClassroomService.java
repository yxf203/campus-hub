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
    private record RoomRow(String buildingCode,String buildingName,String roomCode,String name,boolean active,Integer maxAttendees,boolean policyEnabled) {}
    private record Opening(String roomCode,LocalTime opens,LocalTime closes) {}
    private record Busy(String roomCode,OffsetDateTime startsAt,OffsetDateTime endsAt,String kind) {}
    private record Pending(String roomCode,OffsetDateTime startsAt,OffsetDateTime endsAt) {}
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

    @Transactional(readOnly=true)
    public HourlyClassroomPage searchHourly(Accounts.CurrentUser user,LocalDate date,String buildingCode,String roomCode,String keyword,
        Integer attendees,boolean onlyAvailable,int page,int pageSize) {
        if(date==null || date.isBefore(LocalDate.now(M2Validation.CAMPUS_ZONE)) || date.getYear()<2000 || date.getYear()>9999)
            throw M2Exception.input("请选择今天或未来日期");
        String building=M2Validation.text(buildingCode,"教学楼",2,true);
        if(!Set.of("JA","JB").contains(building)) throw M2Exception.input("教学楼代码无效");
        String cleanRoomCode=M2Validation.text(roomCode,"教室编号",64,false);
        String cleanKeyword=M2Validation.text(keyword,"关键字",120,false);
        if(page<1 || page>100000 || pageSize<1 || pageSize>100 || (attendees!=null && attendees<1))
            throw M2Exception.input("人数或分页参数不正确");

        Boolean hasBuildingFields=db.getJdbcTemplate().queryForObject("""
            SELECT count(*)=2 FROM information_schema.columns
            WHERE table_schema=current_schema() AND table_name='v_m1_m2_room'
              AND column_name IN ('building_code','building_name')
            """,Boolean.class);
        if(!Boolean.TRUE.equals(hasBuildingFields))
            throw new M2Exception(503,"BUILDING_DATA_UNAVAILABLE","楼宇信息尚未由 M1 接入，请稍后再试");

        var params=new MapSqlParameterSource().addValue("buildingCode",building)
            .addValue("department",user.departmentCode(),Types.VARCHAR)
            .addValue("roomCode",cleanRoomCode)
            .addValue("keyword",cleanKeyword).addValue("attendees",attendees==null?1:attendees);
        var rooms=db.query("""
            SELECT r.building_code,r.building_name,r.room_code,r.name,r.active,p.max_attendees,coalesce(p.enabled,false) policy_enabled
            FROM v_m1_m2_room r LEFT JOIN m2_room_policy p ON p.room_code=r.room_code
            WHERE r.building_code=:buildingCode AND (r.department_code IS NULL OR r.department_code=:department)
              AND (:roomCode='' OR r.room_code=:roomCode)
              AND (:keyword='' OR position(lower(:keyword) in lower(r.room_code || ' ' || r.name))>0)
            ORDER BY r.room_code
            """,params,(rs,n)->new RoomRow(rs.getString("building_code"),rs.getString("building_name"),rs.getString("room_code"),
                rs.getString("name"),rs.getBoolean("active"),rs.getObject("max_attendees",Integer.class),rs.getBoolean("policy_enabled")));
        if(rooms.isEmpty()) return new HourlyClassroomPage(List.of(),page,pageSize,0,OffsetDateTime.now(ZoneOffset.UTC));

        var dayStart=date.atStartOfDay(M2Validation.CAMPUS_ZONE).toOffsetDateTime();
        var dayEnd=date.plusDays(1).atStartOfDay(M2Validation.CAMPUS_ZONE).toOffsetDateTime();
        var codes=rooms.stream().map(RoomRow::roomCode).toList();
        var openingParams=new MapSqlParameterSource().addValue("roomCodes",codes).addValue("dow",date.getDayOfWeek().getValue());
        var openings=db.query("SELECT room_code,opens_at,closes_at FROM v_m1_m2_opening_window WHERE room_code IN (:roomCodes) AND day_of_week=:dow",
            openingParams,(rs,n)->new Opening(rs.getString("room_code"),rs.getObject("opens_at",LocalTime.class),rs.getObject("closes_at",LocalTime.class)));
        var windowParams=new MapSqlParameterSource().addValue("roomCodes",codes).addValue("dayStart",dayStart).addValue("dayEnd",dayEnd);
        var busy=db.query("""
            SELECT room_code,starts_at,ends_at,block_kind FROM v_m1_m2_busy_window
            WHERE room_code IN (:roomCodes) AND starts_at<:dayEnd AND (ends_at IS NULL OR ends_at>:dayStart)
            """,windowParams,(rs,n)->new Busy(rs.getString("room_code"),rs.getObject("starts_at",OffsetDateTime.class),
                rs.getObject("ends_at",OffsetDateTime.class),rs.getString("block_kind")));
        var pending=db.query("""
            SELECT a.room_code,a.starts_at,a.ends_at FROM m2_application a
            LEFT JOIN m2_approval_case c ON c.application_id=a.id
            WHERE a.applicant_id<>:userId AND a.room_code IN (:roomCodes)
              AND a.starts_at<:dayEnd AND a.ends_at>:dayStart
              AND ((c.id IS NULL AND a.status='PENDING_REVIEW') OR c.status IN ('PENDING_REVIEW','CONFIRMING'))
            ORDER BY a.starts_at,a.ends_at
            """,new MapSqlParameterSource().addValue("roomCodes",codes).addValue("dayStart",dayStart).addValue("dayEnd",dayEnd)
                .addValue("userId",user.id()),(rs,n)->new Pending(rs.getString("room_code"),rs.getObject("starts_at",OffsetDateTime.class),rs.getObject("ends_at",OffsetDateTime.class)));

        Map<String,List<Opening>> openingByRoom=new HashMap<>(); openings.forEach(x->openingByRoom.computeIfAbsent(x.roomCode(),k->new ArrayList<>()).add(x));
        Map<String,List<Busy>> busyByRoom=new HashMap<>(); busy.forEach(x->busyByRoom.computeIfAbsent(x.roomCode(),k->new ArrayList<>()).add(x));
        Map<String,List<Pending>> pendingByRoom=new HashMap<>(); pending.forEach(x->pendingByRoom.computeIfAbsent(x.roomCode(),k->new ArrayList<>()).add(x));
        var now=OffsetDateTime.now(M2Validation.CAMPUS_ZONE);
        List<HourlyClassroom> items=new ArrayList<>();
        for(var room:rooms) {
            List<HourlyAvailabilitySlot> slots=new ArrayList<>(24);
            for(int hour=0;hour<24;hour++) {
                var localStart=date.atTime(hour,0); var localEnd=localStart.plusHours(1);
                var start=localStart.atZone(M2Validation.CAMPUS_ZONE).toOffsetDateTime();
                var end=localEnd.atZone(M2Validation.CAMPUS_ZONE).toOffsetDateTime();
                List<String> reasons=new ArrayList<>();
                boolean opened=openingByRoom.getOrDefault(room.roomCode(),List.of()).stream()
                    .anyMatch(w->!w.opens().isAfter(localStart.toLocalTime()) && !w.closes().isBefore(localEnd.toLocalTime()));
                if(!room.active()) reasons.add("ROOM_INACTIVE");
                if(room.maxAttendees()==null) reasons.add("POLICY_UNCONFIGURED");
                else if(!room.policyEnabled()) reasons.add("POLICY_DISABLED");
                if(room.maxAttendees()!=null && attendees!=null && attendees>room.maxAttendees()) reasons.add("CAPACITY_EXCEEDED");
                if(!opened) reasons.add("OUTSIDE_OPENING_HOURS");
                if(hour==23) reasons.add("CROSS_DAY_WINDOW");
                if(!start.isAfter(now)) reasons.add("PAST_TIME");
                var overlaps=busyByRoom.getOrDefault(room.roomCode(),List.of()).stream()
                    .filter(b->b.startsAt().isBefore(end) && (b.endsAt()==null || b.endsAt().isAfter(start))).toList();
                for(var b:overlaps) {
                    String reason=switch(b.kind()) { case "PERSONAL"->"PERSONAL_BOOKING_CONFLICT"; case "M3"->"MAINTENANCE_CONFLICT"; default->"ROOM_OCCUPANCY_CONFLICT"; };
                    if(!reasons.contains(reason)) reasons.add(reason);
                }
                var pendingWindows=pendingByRoom.getOrDefault(room.roomCode(),List.of()).stream()
                    .filter(p->p.startsAt().isBefore(end) && p.endsAt().isAfter(start))
                    .map(p->new PendingApplicationWindow(p.startsAt(),p.endsAt())).toList();
                boolean baseUnavailable=reasons.stream().anyMatch(r->Set.of("ROOM_INACTIVE","POLICY_UNCONFIGURED","POLICY_DISABLED","CAPACITY_EXCEEDED","OUTSIDE_OPENING_HOURS","PAST_TIME","CROSS_DAY_WINDOW").contains(r));
                boolean occupied=reasons.stream().anyMatch(r->Set.of("PERSONAL_BOOKING_CONFLICT","ROOM_OCCUPANCY_CONFLICT","MAINTENANCE_CONFLICT").contains(r));
                String status=baseUnavailable?"UNAVAILABLE":occupied?"BOOKED":!pendingWindows.isEmpty()?"PENDING_APPLICATION":"AVAILABLE";
                if(status.equals("PENDING_APPLICATION")) reasons.add("PENDING_APPLICATION");
                slots.add(new HourlyAvailabilitySlot(start,end,status,List.copyOf(reasons),pendingWindows));
            }
            if(!onlyAvailable || slots.stream().anyMatch(s->s.status().equals("AVAILABLE")||s.status().equals("PENDING_APPLICATION")))
                items.add(new HourlyClassroom(room.buildingCode(),room.buildingName(),room.roomCode(),room.name(),room.active(),room.maxAttendees(),slots));
        }
        long total=items.size(); int from=Math.min(items.size(),(page-1)*pageSize); int to=Math.min(items.size(),from+pageSize);
        return new HourlyClassroomPage(List.copyOf(items.subList(from,to)),page,pageSize,total,OffsetDateTime.now(ZoneOffset.UTC));
    }

    public List<AvailabilityConflict> conflicts(Accounts.CurrentUser user,OffsetDateTime start,OffsetDateTime end,String roomCode,int attendees) {
        List<AvailabilityConflict> raw=new ArrayList<>();
        var first=start.atZoneSameInstant(M2Validation.CAMPUS_ZONE).toLocalDateTime();
        int hours=Math.toIntExact(Duration.between(start,end).toHours());
        for(int i=0;i<hours;i++) {
            var slotStart=first.plusHours(i).atZone(M2Validation.CAMPUS_ZONE).toOffsetDateTime();
            var slotEnd=slotStart.plusHours(1);
            var result=search(user,slotStart,slotEnd,"",roomCode,attendees,false,1,1);
            if(result.items().isEmpty()) throw new M2Exception(404,"ROOM_NOT_FOUND","教室不存在或不在可申请范围内");
            for(String reason:result.items().getFirst().reasons()) {
                if(reason.equals("PENDING_APPLICATION")) continue;
                raw.add(new AvailabilityConflict(slotStart,slotEnd,reason));
            }
        }
        Map<String,List<AvailabilityConflict>> byReason=new TreeMap<>();
        raw.forEach(item->byReason.computeIfAbsent(item.reasonCode(),ignored->new ArrayList<>()).add(item));
        List<AvailabilityConflict> merged=new ArrayList<>();
        for(var entry:byReason.entrySet()) {
            var intervals=entry.getValue().stream().sorted(Comparator.comparing(AvailabilityConflict::startsAt)).toList();
            for(var item:intervals) {
                if(!merged.isEmpty()) {
                    var previous=merged.getLast();
                    if(previous.reasonCode().equals(item.reasonCode())&&previous.endsAt().equals(item.startsAt())) {
                        merged.set(merged.size()-1,new AvailabilityConflict(previous.startsAt(),item.endsAt(),item.reasonCode()));
                        continue;
                    }
                }
                merged.add(item);
            }
        }
        return merged.stream().sorted(Comparator.comparing(AvailabilityConflict::startsAt)
            .thenComparing(AvailabilityConflict::reasonCode)).toList();
    }
}
