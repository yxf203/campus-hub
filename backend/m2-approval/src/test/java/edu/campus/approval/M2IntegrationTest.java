package edu.campus.approval;

import com.fasterxml.jackson.databind.*;
import edu.campus.identity.IdentityApplication;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

// A cached context would keep polling approval jobs in the next class's test database.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes=IdentityApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class M2IntegrationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate runtime;
    @Autowired ApplicationService service;
    @Autowired edu.campus.identity.infrastructure.Accounts accounts;
    JdbcTemplate owner;
    HttpClient client;
    String username,room,token,start,end;
    long userId;
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        String url=System.getenv("TEST_DB_URL");
        if(url==null || !url.endsWith("/campus_test")) throw new IllegalStateException("M2 requires isolated campus_test; never run fixtures against a shared database");
        registry.add("spring.datasource.url",()->url);
    }
    @BeforeEach void prepare() throws Exception {
        owner=new JdbcTemplate(new DriverManagerDataSource(System.getenv("TEST_DB_URL"),System.getenv("DB_MIGRATION_USER"),System.getenv("DB_MIGRATION_PASSWORD")));
        String suffix=UUID.randomUUID().toString().substring(0,12);
        username="m2test-"+suffix; room="M2TEST-"+suffix;
        userId=owner.queryForObject("""
            INSERT INTO iam_user(username,password_hash,display_name,department_code)
            SELECT ?,password_hash,'M2 隔离测试申请人','TEST-DEPT' FROM iam_user WHERE username='member' RETURNING id
            """,Long.class,username);
        owner.update("INSERT INTO iam_user_role(user_id,role_code) SELECT ?,role_code FROM iam_user_role WHERE user_id=(SELECT id FROM iam_user WHERE username='member')",userId);
        for(String permission:List.of("m2:classroom:read","m2:application:create","m2:application:self:read"))
            owner.update("INSERT INTO m2_user_permission(user_id,permission_code,assigned_by) VALUES (?,?,'isolated-test')",userId,permission);
        room(room,null,true);
        var date=LocalDate.now(M2Validation.CAMPUS_ZONE).plusDays(2);
        start=date+"T09:00:00+08:00"; end=date+"T10:00:00+08:00";
        client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        login();
    }
    void room(String code,String department,boolean policy) {
        owner.update("INSERT INTO m1_room(room_code,name,department_code) VALUES (?,'M2 测试教室',?)",code,department);
        owner.update("UPDATE m1_room SET building_code='JA' WHERE room_code=?",code);
        owner.update("INSERT INTO m1_opening_hour(room_code,day_of_week,opens_at,closes_at) SELECT ?,n,'07:00','22:00' FROM generate_series(1,7) n",code);
        if(policy) owner.update("INSERT INTO m2_room_policy(room_code,enabled,max_attendees,verification_source,verified_by,verified_at) VALUES (?,true,30,'synthetic test fixture, not real capacity','automated-test',now())",code);
    }
    HttpResponse<String> req(String method,String path,String body,String csrf,String key) throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(20));
        if(csrf!=null) b.header("X-CSRF-TOKEN",csrf);
        if(key!=null) b.header("Idempotency-Key",key);
        if(body!=null) b.header("Content-Type",path.endsWith("/auth/login")?"application/x-www-form-urlencoded":"application/json");
        b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body));
        return client.send(b.build(),HttpResponse.BodyHandlers.ofString());
    }
    void login() throws Exception {
        String before=json.readTree(req("GET","/api/v1/auth/csrf",null,null,null).body()).get("token").asText();
        assertEquals(200,req("POST","/api/v1/auth/login","username="+username+"&password="+URLEncoder.encode(System.getenv("APP_DEMO_PASSWORD"),StandardCharsets.UTF_8),before,null).statusCode());
        token=json.readTree(req("GET","/api/v1/auth/csrf",null,null,null).body()).get("token").asText();
    }
    Map<String,Object> input() {
        Map<String,Object> data=new LinkedHashMap<>();
        data.put("roomCode",room);data.put("startsAt",start);data.put("endsAt",end);data.put("activityName","课程研讨");
        data.put("purpose","软件过程课程测试用途");data.put("expectedAttendees",12);data.put("remarks","");return data;
    }
    HttpResponse<String> post(Map<String,Object> data,String key) throws Exception { return req("POST","/api/v1/m2/applications",json.writeValueAsString(data),token,key); }
    void assertSameInstant(String expected,String actual) {
        assertEquals(OffsetDateTime.parse(expected).toInstant(),OffsetDateTime.parse(actual).toInstant());
    }
    HttpResponse<String> query(String code,String extra) throws Exception {
        return req("GET","/api/v1/m2/classrooms?roomCode="+code+"&startsAt="+URLEncoder.encode(start,StandardCharsets.UTF_8)+"&endsAt="+URLEncoder.encode(end,StandardCharsets.UTF_8)+extra,null,null,null);
    }
    JsonNode firstRoom(String extra) throws Exception {
        var result=query(room,extra);assertEquals(200,result.statusCode(),result.body());return json.readTree(result.body()).get("items").get(0);
    }
    HttpResponse<String> hourly(String building,String code,String extra) throws Exception {
        return req("GET","/api/v1/m2/classrooms/hourly?date="+start.substring(0,10)+"&buildingCode="+building
            +(code==null?"":"&roomCode="+URLEncoder.encode(code,StandardCharsets.UTF_8))+extra,null,null,null);
    }
    @Test void queryUsesRealResourceAndConfiguredLimit() throws Exception {
        var result=firstRoom("&expectedAttendees=30");
        assertEquals("AVAILABLE",result.get("availability").asText());assertEquals(30,result.get("maxAttendees").asInt());
        assertFalse(result.has("availableSeats"));assertFalse(result.has("userId"));
        assertTrue(firstRoom("&expectedAttendees=31").get("reasons").toString().contains("CAPACITY_EXCEEDED"));
        assertEquals(0,json.readTree(query(room,"&expectedAttendees=31&onlyAvailable=true").body()).get("total").asInt());
    }
    @Test void hourlyQueryReturnsScopedSlotsAndPrioritizesRealOccupancyOverPending() throws Exception {
        String date=start.substring(0,10);
        long otherApplicant=owner.queryForObject("SELECT id FROM iam_user WHERE username='member'",Long.class);
        UUID applicationId=UUID.randomUUID();
        owner.update("""
            INSERT INTO m2_application(id,application_no,applicant_id,applicant_name_snapshot,room_code,room_name_snapshot,
              max_attendees_snapshot,starts_at,ends_at,activity_name,purpose,expected_attendees,request_key,request_hash)
            VALUES (?,? ,?,'Synthetic applicant',?,'M2 测试教室',30,?::timestamptz,?::timestamptz,'Test','Synthetic test',12,?,'%s')
            """.formatted("a".repeat(64)),applicationId,"M2-"+applicationId.toString().replace("-","").toUpperCase(Locale.ROOT),
            otherApplicant,room,date+"T09:00:00+08:00",date+"T11:00:00+08:00",UUID.randomUUID());
        owner.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES (?,?,'NONE')",room+"-hourly",room);
        owner.update("""
            INSERT INTO m1_booking(user_id,username,display_name,room_code,seat_code,starts_at,ends_at,status)
            VALUES (?,?, 'Synthetic',?,?,?::timestamptz,?::timestamptz,'RESERVED')
            """,otherApplicant,"member",room,room+"-hourly",date+"T10:00:00+08:00",date+"T11:00:00+08:00");

        var response=hourly("JA",room,"");assertEquals(200,response.statusCode(),response.body());
        var value=json.readTree(response.body());var item=value.get("items").get(0);var slots=item.get("slots");
        assertEquals(24,slots.size());assertEquals("JA",item.get("buildingCode").asText());
        assertEquals("PENDING_APPLICATION",slots.get(9).get("status").asText());
        assertEquals(1,slots.get(9).get("pendingApplications").size());
        assertFalse(slots.get(9).get("pendingApplications").get(0).has("applicantId"));
        assertEquals("BOOKED",slots.get(10).get("status").asText());
        assertTrue(slots.get(10).get("reasonCodes").toString().contains("PERSONAL_BOOKING_CONFLICT"));
        assertEquals("UNAVAILABLE",slots.get(6).get("status").asText());
        assertTrue(slots.get(6).get("reasonCodes").toString().contains("OUTSIDE_OPENING_HOURS"));
        assertEquals("UNAVAILABLE",slots.get(23).get("status").asText());
        assertEquals(0,json.readTree(hourly("JB",room,"").body()).get("total").asInt());
        assertEquals(200,hourly("JA",room,"&onlyAvailable=true&pageSize=1").statusCode());
    }
    @Test void unavailableSubmissionReturnsSortedMergedHourlyConflicts() throws Exception {
        String date=start.substring(0,10);long otherApplicant=owner.queryForObject("SELECT id FROM iam_user WHERE username='member'",Long.class);
        for(int hour=9;hour<=10;hour++) {
            String seat=room+"-conflict-"+hour;
            owner.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES (?,?,'NONE')",seat,room);
            owner.update("""
                INSERT INTO m1_booking(user_id,username,display_name,room_code,seat_code,starts_at,ends_at,status)
                VALUES (?,?, 'Synthetic',?,?,?::timestamptz,?::timestamptz,'RESERVED')
                """,otherApplicant,"member",room,seat,date+"T"+String.format("%02d:00:00+08:00",hour),
                date+"T"+String.format("%02d:00:00+08:00",hour+1));
        }
        owner.update("""
            INSERT INTO m1_occupancy_block(source,source_id,source_version,room_code,state,starts_at,ends_at,reason)
            VALUES ('M3',?,1,?,'ACTIVE',?::timestamptz,?::timestamptz,'synthetic test conflict')
            """,room+"-conflict",room,date+"T11:00:00+08:00",date+"T12:00:00+08:00");
        var draft=input();draft.put("endsAt",date+"T12:00:00+08:00");
        var response=post(draft,UUID.randomUUID().toString());assertEquals(409,response.statusCode(),response.body());
        var body=json.readTree(response.body());assertEquals("ROOM_UNAVAILABLE",body.get("code").asText());
        var conflicts=body.get("conflicts");assertEquals(2,conflicts.size());
        assertEquals("PERSONAL_BOOKING_CONFLICT",conflicts.get(0).get("reasonCode").asText());
        assertSameInstant(date+"T09:00:00+08:00",conflicts.get(0).get("startsAt").asText());
        assertSameInstant(date+"T11:00:00+08:00",conflicts.get(0).get("endsAt").asText());
        assertEquals("MAINTENANCE_CONFLICT",conflicts.get(1).get("reasonCode").asText());
        assertSameInstant(date+"T11:00:00+08:00",conflicts.get(1).get("startsAt").asText());
    }
    @Test void applicationAndEventPersistWithoutChangingM1() throws Exception {
        long before=owner.queryForObject("SELECT count(*) FROM m1_occupancy_block",Long.class);
        String key=UUID.randomUUID().toString();var response=post(input(),key);assertEquals(201,response.statusCode(),response.body());
        var value=json.readTree(response.body());String id=value.get("applicationId").asText();
        assertEquals("PENDING_REVIEW",value.get("status").asText());assertEquals("NOT_REQUESTED",value.get("resourceConfirmation").asText());
        assertEquals(userId,value.get("applicant").get("id").asLong());
        assertEquals(1L,owner.queryForObject("SELECT count(*) FROM m2_application_event WHERE application_id=?::uuid",Long.class,id));
        assertEquals(before,owner.queryForObject("SELECT count(*) FROM m1_occupancy_block",Long.class));
        assertEquals(200,req("GET","/api/v1/m2/applications/"+id,null,null,null).statusCode());
        assertEquals(id,json.readTree(req("GET","/api/v1/m2/applications/by-request/"+key,null,null,null).body()).get("applicationId").asText());
        assertEquals("AVAILABLE",firstRoom("").get("availability").asText());
    }
    @Test void retryIsIdempotentAndDifferentPayloadIsRejected() throws Exception {
        String key=UUID.randomUUID().toString();var first=post(input(),key);assertEquals(201,first.statusCode(),first.body());
        var second=post(input(),key);assertEquals(200,second.statusCode(),second.body());assertEquals(json.readTree(first.body()),json.readTree(second.body()));
        var changed=input();changed.put("purpose","不同用途");assertEquals(409,post(changed,key).statusCode());
        assertEquals(409,post(input(),UUID.randomUUID().toString()).statusCode());
    }
    @Test void concurrentSameKeyCreatesOneApplicationAndOneEvent() throws Exception {
        String key=UUID.randomUUID().toString();var pool=Executors.newFixedThreadPool(6);
        try {
            var tasks=new ArrayList<Callable<HttpResponse<String>>>();for(int i=0;i<6;i++) tasks.add(()->post(input(),key));
            var results=pool.invokeAll(tasks);int created=0;Set<String> ids=new HashSet<>();
            for(var f:results) {var response=f.get();assertTrue(Set.of(200,201).contains(response.statusCode()),response.body());if(response.statusCode()==201)created++;ids.add(json.readTree(response.body()).get("applicationId").asText());}
            assertEquals(1,created);assertEquals(1,ids.size());
            assertEquals(1L,owner.queryForObject("SELECT count(*) FROM m2_application_event WHERE actor_id=?",Long.class,userId));
        } finally {pool.shutdownNow();}
    }
    @Test void missingPermissionAndRevokedPermissionAreRejected() throws Exception {
        owner.update("DELETE FROM m2_user_permission WHERE user_id=?",userId);
        assertEquals(200,req("GET","/api/v1/m2/access",null,null,null).statusCode());
        assertEquals(403,query(room,"").statusCode());assertEquals(403,post(input(),UUID.randomUUID().toString()).statusCode());
        owner.update("UPDATE iam_user SET enabled=false WHERE id=?",userId);
        assertEquals(401,req("GET","/api/v1/m2/access",null,null,null).statusCode());
    }
    @Test void csrfAndAnonymousRequestsStayProtected() throws Exception {
        assertEquals(403,req("POST","/api/v1/m2/applications",json.writeValueAsString(input()),null,UUID.randomUUID().toString()).statusCode());
        client=HttpClient.newHttpClient();assertEquals(401,query(room,"").statusCode());
        assertEquals(401,req("GET","/api/v1/m2/access",null,null,null).statusCode());
    }
    @Test void forgedIdentityStatusAndMalformedInputsAreRejected() throws Exception {
        for(String field:List.of("applicantId","status","resourceConfirmation")) {var value=input();value.put(field,"FORGED");assertEquals(400,post(value,UUID.randomUUID().toString()).statusCode());}
        for(Object count:List.of(0,-1,1.5,"12")) {var value=input();value.put("expectedAttendees",count);assertEquals(400,post(value,UUID.randomUUID().toString()).statusCode(),"count="+count);}
        assertEquals(400,post(input(),"1-1-1-1-1").statusCode());
        var blank=input();blank.put("purpose","   ");assertEquals(400,post(blank,UUID.randomUUID().toString()).statusCode());
        var tooLong=input();tooLong.put("activityName","a".repeat(121));assertEquals(400,post(tooLong,UUID.randomUUID().toString()).statusCode());
    }
    @Test void outOfScopeRoomsAndOtherUsersReceiptsAreNotEnumerable() throws Exception {
        String other=room+"-private";room(other,"OTHER-DEPT",true);
        assertEquals(0,json.readTree(query(other,"").body()).get("total").asInt());
        var value=input();value.put("roomCode",other);assertEquals(404,post(value,UUID.randomUUID().toString()).statusCode());
        var created=post(input(),UUID.randomUUID().toString());assertEquals(201,created.statusCode(),created.body());String id=json.readTree(created.body()).get("applicationId").asText();
        owner.update("UPDATE m2_application SET applicant_id=applicant_id+1000000 WHERE id=?::uuid",id);
        assertEquals(404,req("GET","/api/v1/m2/applications/"+id,null,null,null).statusCode());
        assertEquals(404,req("GET","/api/v1/m2/applications/"+UUID.randomUUID(),null,null,null).statusCode());
    }
    @Test void invalidWindowsAndPaginationFailClosed() throws Exception {
        String date=start.substring(0,10);
        for(String[] times:List.of(new String[]{date+"T09:30:00+08:00",end},new String[]{start,date+"T14:00:00+08:00"},
            new String[]{start,start},new String[]{"2020-01-01T09:00:00+08:00","2020-01-01T10:00:00+08:00"},
            new String[]{date+"T23:00:00+08:00",LocalDate.parse(date).plusDays(1)+"T01:00:00+08:00"})) {
            var value=input();value.put("startsAt",times[0]);value.put("endsAt",times[1]);assertEquals(400,post(value,UUID.randomUUID().toString()).statusCode());
        }
        assertEquals(400,query(room,"&page=0").statusCode());assertEquals(400,query(room,"&pageSize=101").statusCode());
    }
    @Test void absentDisabledAndInactivePoliciesAreExplained() throws Exception {
        owner.update("DELETE FROM m2_room_policy WHERE room_code=?",room);
        assertTrue(firstRoom("").get("reasons").toString().contains("POLICY_UNCONFIGURED"));assertEquals(409,post(input(),UUID.randomUUID().toString()).statusCode());
        owner.update("INSERT INTO m2_room_policy(room_code,max_attendees,verification_source,verified_by,verified_at) VALUES (?,30,'test','test',now())",room);
        assertTrue(firstRoom("").get("reasons").toString().contains("POLICY_DISABLED"));
        owner.update("UPDATE m1_room SET active=false WHERE room_code=?",room);
        assertTrue(firstRoom("").get("reasons").toString().contains("ROOM_INACTIVE"));
    }
    @Test void openingMustCoverEntireWindowAndSubmissionRechecks() throws Exception {
        assertEquals("AVAILABLE",firstRoom("").get("availability").asText());
        owner.update("UPDATE m1_opening_hour SET opens_at='10:00' WHERE room_code=?",room);
        assertTrue(firstRoom("").get("reasons").toString().contains("OUTSIDE_OPENING_HOURS"));assertEquals(409,post(input(),UUID.randomUUID().toString()).statusCode());
    }
    @Test void personalBookingBlocksButIsNeverCancelled() throws Exception {
        owner.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES (?,?,'NONE')",room+"-seat",room);
        long booking=owner.queryForObject("""
            INSERT INTO m1_booking(user_id,username,display_name,room_code,seat_code,starts_at,ends_at,status)
            VALUES (?,?, 'Synthetic',?,?,?::timestamptz,?::timestamptz,'RESERVED') RETURNING booking_id
            """,Long.class,userId,username,room,room+"-seat",start,end);
        assertTrue(firstRoom("").get("reasons").toString().contains("PERSONAL_BOOKING_CONFLICT"));
        assertEquals(409,post(input(),UUID.randomUUID().toString()).statusCode());
        assertEquals("RESERVED",owner.queryForObject("SELECT status FROM m1_booking WHERE booking_id=?",String.class,booking));
        start=start.replace("T09:","T10:");end=end.replace("T10:","T11:");
        assertEquals("AVAILABLE",firstRoom("").get("availability").asText());
    }
    @Test void occupancyAndUnboundedMaintenanceBlockUntilReleased() throws Exception {
        for(String source:List.of("M2","M3")) {
            owner.update("INSERT INTO m1_occupancy_block(source,source_id,source_version,room_code,state,starts_at,ends_at,reason) VALUES (?,?,1,?,'ACTIVE',?::timestamptz,NULL,'synthetic')",source,room,room,start);
            assertTrue(firstRoom("").get("reasons").toString().contains(source.equals("M2")?"ROOM_OCCUPANCY_CONFLICT":"MAINTENANCE_CONFLICT"));
            assertEquals(409,post(input(),UUID.randomUUID().toString()).statusCode());
            owner.update("UPDATE m1_occupancy_block SET state='RELEASED' WHERE source=? AND source_id=?",source,room);
            assertEquals("AVAILABLE",firstRoom("").get("availability").asText());
        }
    }
    @Test void runtimeCannotWriteM1OrGrantItselfM2Privileges() {
        assertThrows(org.springframework.dao.DataAccessException.class,()->runtime.update("UPDATE m1_room SET active=false WHERE room_code=?",room));
        assertThrows(org.springframework.dao.DataAccessException.class,()->runtime.update("UPDATE v_m1_m2_room SET active=false WHERE room_code=?",room));
        assertThrows(org.springframework.dao.DataAccessException.class,()->runtime.update("UPDATE m2_room_policy SET enabled=false WHERE room_code=?",room));
        assertThrows(org.springframework.dao.DataAccessException.class,()->runtime.update("DELETE FROM m2_user_permission WHERE user_id=?",userId));
        assertThrows(org.springframework.dao.DataAccessException.class,()->runtime.queryForList("SELECT * FROM m1_booking"));
    }

    @Test void eventFailureRollsBackApplicationAndKey() {
        var value=new M2Models.ApplicationInput(room,OffsetDateTime.parse(start),OffsetDateTime.parse(end),"Rollback test","Synthetic test",12,"");
        UUID key=UUID.randomUUID();
        // A missing required audit request ID deliberately fails the event INSERT after the application INSERT.
        assertThrows(org.springframework.dao.DataAccessException.class,()->service.submit(accounts.current(username),key,value,null));
        assertEquals(0L,owner.queryForObject("SELECT count(*) FROM m2_application WHERE applicant_id=? AND request_key=?",Long.class,userId,key));
        assertEquals(0L,owner.queryForObject("SELECT count(*) FROM m2_application_event WHERE actor_id=?",Long.class,userId));
    }
    @Test void scopedPaginationAndLiteralKeywordAreStable() throws Exception {
        room(room+"-same","TEST-DEPT",true);room(room+"-foreign","OTHER",true);
        String prefix="&keyword="+room+"&pageSize=1";
        var first=json.readTree(query("",prefix).body());var second=json.readTree(query("",prefix+"&page=2").body());
        assertEquals(2,first.get("total").asInt());assertEquals(1,first.get("items").size());
        assertNotEquals(first.get("items").get(0).get("roomCode"),second.get("items").get(0).get("roomCode"));
        assertEquals(0,json.readTree(query("","&keyword="+URLEncoder.encode("%_' OR 1=1 --",StandardCharsets.UTF_8)).body()).get("total").asInt());
    }
    @Test void equivalentOffsetsReplayAndRecoveryIsApplicantScoped() throws Exception {
        String key=UUID.randomUUID().toString();var response=post(input(),key);assertEquals(201,response.statusCode(),response.body());
        var value=input();value.put("startsAt",OffsetDateTime.parse(start).withOffsetSameInstant(ZoneOffset.UTC).toString());
        value.put("endsAt",OffsetDateTime.parse(end).withOffsetSameInstant(ZoneOffset.UTC).toString());
        assertEquals(200,post(value,key).statusCode());
        owner.update("UPDATE m2_application SET applicant_id=applicant_id+1000000 WHERE applicant_id=?",userId);
        assertEquals(404,req("GET","/api/v1/m2/applications/by-request/"+key,null,null,null).statusCode());
    }
    @Test void everyPersonalBookingStatusUsesTheSharedBusyView() throws Exception {
        owner.update("INSERT INTO m1_seat(seat_code,room_code,outlet_type) VALUES (?,?,'NONE')",room+"-seat",room);
        long booking=owner.queryForObject("""
            INSERT INTO m1_booking(user_id,username,display_name,room_code,seat_code,starts_at,ends_at,status)
            VALUES (?,?, 'Synthetic',?,?,?::timestamptz,?::timestamptz,'CHECKED_IN') RETURNING booking_id
            """,Long.class,userId,username,room,room+"-seat",start,end);
        assertTrue(firstRoom("").get("reasons").toString().contains("PERSONAL_BOOKING_CONFLICT"));
        for(String status:List.of("CANCELLED","CANCELLED_EXTERNAL","NO_SHOW","COMPLETED")) {
            owner.update("UPDATE m1_booking SET status=? WHERE booking_id=?",status,booking);
            assertEquals("AVAILABLE",firstRoom("").get("availability").asText());
        }
    }
    @Test void exactNowIsInvalidAndFourHoursIsValid() {
        var beginning=OffsetDateTime.parse(start);
        assertThrows(M2Exception.class,()->M2Validation.window(beginning,beginning.plusHours(1),beginning.toInstant()));
        assertDoesNotThrow(()->M2Validation.window(beginning,beginning.plusHours(4),beginning.minusSeconds(1).toInstant()));
    }
}
