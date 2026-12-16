package edu.campus.approval;

import edu.campus.approval.workflow.*;
import edu.campus.notification.*;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.security.Principal;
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
@SpringBootTest(classes=edu.campus.identity.IdentityApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"m2.approval.poll-ms=3600000","m2.notifications.poll-ms=3600000","notifications.delivery-poll-ms=3600000"})
@AutoConfigureMockMvc
class ApprovalWorkflowIntegrationTest {
    static final ObjectMapper JSON=new ObjectMapper();
    // These fixtures share campus_test with the identity security tests in CI.
    // Keep real password storage invariants even though requests use test principals.
    static final String FIXTURE_PASSWORD_HASH=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12).encode(UUID.randomUUID().toString());
    static final HttpServer M1;
    static volatile int responseCode=200;
    static volatile boolean wrongWindow=false;
    static final java.util.concurrent.atomic.AtomicInteger occupancyCalls=new java.util.concurrent.atomic.AtomicInteger();
    static { try {
        M1=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        M1.createContext("/occupancy/",exchange->{
            occupancyCalls.incrementAndGet();
            byte[] response;
            try {
                var payload=JSON.readTree(exchange.getRequestBody());
                var map=new LinkedHashMap<String,Object>();
                map.put("source","M2");map.put("sourceId",exchange.getRequestURI().getPath().substring("/occupancy/".length()));
                map.put("startsAt",wrongWindow?"2000-01-01T00:00:00Z":payload.path("startsAt").asText());map.put("endsAt",payload.path("endsAt").asText());
                map.put("roomCode",payload.path("roomCode").asText());map.put("sourceVersion",payload.path("sourceVersion").asLong());map.put("state",payload.path("state").asText());
                response=JSON.writeValueAsBytes(map);
            } catch(Exception ex) { response="{}".getBytes(); }
            exchange.getResponseHeaders().add("Content-Type","application/json");exchange.sendResponseHeaders(responseCode,response.length);
            exchange.getResponseBody().write(response);exchange.close();
        });M1.start();
    } catch(Exception ex) { throw new ExceptionInInitializerError(ex); } }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        String url=testUrl();
        r.add("spring.datasource.url",()->url);
        r.add("M1_M2_TOKEN",()->"isolated-test-token");
        r.add("m2.approval.occupancy-mode",()->"SUBMISSION_SNAPSHOT");
        r.add("D_NOTIFICATION_M3_TOKEN",()->"isolated-m3-notice-token");
        r.add("m2.approval.occupancy-url",()->"http://127.0.0.1:"+M1.getAddress().getPort()+"/occupancy/{applicationId}");
    }
    static String testUrl() {
        String url=System.getenv().getOrDefault("APPROVAL_TEST_DB_URL",System.getenv("TEST_DB_URL"));
        if(url==null||!url.matches("jdbc:postgresql://(127\\.0\\.0\\.1|localhost|postgres)(:\\d+)?/(campus_approval_test|campus_test)"))
            throw new IllegalStateException("Explicit isolated approval/test database required");
        return url;
    }
    @Autowired ApprovalWorkflow workflow;
    @Autowired NotificationService notices;
    @Autowired JdbcTemplate runtime;
    @Autowired ObjectMapper mapper;
    @Autowired M2NotificationPublisher publisher;
    @Autowired NotificationDelivery delivery;
    @Autowired MockMvc mvc;
    @LocalServerPort int port;
    JdbcTemplate admin;
    long applicant,b,c;
    String room;UUID app;
    @BeforeEach void fixture() {
        admin=new JdbcTemplate(new DriverManagerDataSource(testUrl(),System.getenv("DB_MIGRATION_USER"),System.getenv("DB_MIGRATION_PASSWORD")));
        admin.update("UPDATE m2_approval_case SET next_retry_at=now()+interval '1 day' WHERE status IN ('CONFIRMING','CANCELLING')");
        for(String name:List.of("wf_applicant","wf_b","wf_c")) admin.update("INSERT INTO iam_user(username,password_hash,display_name) VALUES (?,?,?) ON CONFLICT (username) DO UPDATE SET password_hash=EXCLUDED.password_hash",name,FIXTURE_PASSWORD_HASH,name);
        applicant=user("wf_applicant");b=user("wf_b");c=user("wf_c");
        admin.update("INSERT INTO iam_user_role(user_id,role_code) VALUES (?,'MEMBER'),(?,'M2_APPROVER'),(?,'M2_APPROVER') ON CONFLICT DO NOTHING",applicant,b,c);
        room="WF-"+UUID.randomUUID();app=UUID.randomUUID();responseCode=200;wrongWindow=false;occupancyCalls.set(0);
        admin.update("INSERT INTO m2_approval_policy(room_code,initial_approver_id,final_approver_id,enabled) VALUES (?,?,?,true)",room,b,c);
        admin.update("""
            INSERT INTO m2_application(id,application_no,applicant_id,applicant_name_snapshot,room_code,room_name_snapshot,
            max_attendees_snapshot,starts_at,ends_at,activity_name,purpose,expected_attendees,request_key,request_hash)
            VALUES (?,?,?,'Test applicant',?,'Synthetic room',30,?,?,'Test activity','Synthetic test',10,?,?)
            """,app,"WF-"+app,applicant,room,OffsetDateTime.now(ZoneOffset.ofHours(8)).plusDays(7).withHour(10).withMinute(0).withSecond(0).withNano(0),OffsetDateTime.now(ZoneOffset.ofHours(8)).plusDays(7).withHour(12).withMinute(0).withSecond(0).withNano(0),UUID.randomUUID(),"a".repeat(64));
        admin.update("INSERT INTO m2_application_event(application_id,event_type,actor_id,request_id) VALUES (?,'SUBMITTED',?,?)",app,applicant,UUID.randomUUID());
        workflow.importApplications();
    }
    long user(String name) { return admin.queryForObject("SELECT id FROM iam_user WHERE username=?",Long.class,name); }
    Principal principal(String name) { return ()->name; }
    UUID task(int level) { return admin.queryForObject("SELECT t.id FROM m2_approval_task t JOIN m2_approval_case c ON c.id=t.case_id WHERE c.application_id=? AND t.level=?",UUID.class,app,level); }
    String state() { return admin.queryForObject("SELECT status FROM m2_approval_case WHERE application_id=?",String.class,app); }
    ApprovalController.Decision decision(String action,String comment,UUID key) { return new ApprovalController.Decision(action,comment,key); }
    void first() { workflow.decide(principal("wf_b"),task(1),decision("APPROVED","初审通过",UUID.randomUUID())); }
    UUID copyApplication(String code,long owner,OffsetDateTime start,OffsetDateTime submitted) {
        UUID id=UUID.randomUUID();
        admin.update("""
            INSERT INTO m2_application(id,application_no,applicant_id,applicant_name_snapshot,room_code,room_name_snapshot,
            max_attendees_snapshot,starts_at,ends_at,activity_name,purpose,expected_attendees,request_key,request_hash,created_at)
            SELECT ?,?,?,applicant_name_snapshot,?,room_name_snapshot,max_attendees_snapshot,?,?,
            activity_name,purpose,expected_attendees,?,request_hash,? FROM m2_application WHERE id=?
            """,id,"WF-"+id,owner,code,start,start.plusHours(1),UUID.randomUUID(),submitted,app);
        return id;
    }
    @Test void buildingAndLiteralRoomSearchRespectOwnerDateStatusAndPagination() {
        var now=OffsetDateTime.now(ZoneOffset.ofHours(8));
        var start=now.plusDays(2).withHour(9).withMinute(0).withSecond(0).withNano(0);
        String number=Long.toString(ThreadLocalRandom.current().nextLong(1000000000L,9999999999L))+"101";
        String ja="JA"+number,jb="JB"+number;
        admin.update("INSERT INTO m1_room(room_code,name) VALUES (?,?),(?,?)",ja,ja,jb,jb);
        var id=copyApplication(ja,applicant,start,now);
        var other=copyApplication(jb,applicant,start,now.minusSeconds(1));
        copyApplication(ja,c,start,now);
        copyApplication(ja,applicant,start.plusDays(1),now.minusDays(2));
        assertEquals("JA",ownApplication(id).get("building_code"));
        assertEquals("智华楼",ownApplication(other).get("building_name"));
        assertNull(ownApplication(app).get("building_name"));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
            ()->admin.update("UPDATE m1_room SET building_code='JB' WHERE room_code=?",ja));
        assertThrows(org.springframework.dao.DataAccessException.class,
            ()->runtime.update("UPDATE campus_building SET building_name=building_name WHERE false"));
        var owner=principal("wf_applicant");
        LocalDate today=now.toLocalDate();
        var result=(Map<?,?>)workflow.own(owner,2,1,"PENDING_REVIEW",today.minusDays(1),today,"  "+number+" ");
        assertEquals(2L,result.get("total"));
        assertEquals(other,((Map<?,?>)((List<?>)result.get("items")).getFirst()).get("application_id"));
        var match=(Map<?,?>)workflow.own(owner,1,10,"ALL",today,today," "+ja.toLowerCase(Locale.ROOT)+" ");
        assertEquals(1L,match.get("total"));
        assertEquals(id,((Map<?,?>)((List<?>)match.get("items")).getFirst()).get("application_id"));
        for(String word:List.of("%"+number,"_"+number))
            assertEquals(0L,((Map<?,?>)workflow.own(owner,1,10,"ALL",null,null,word)).get("total"));
        assertThrows(M2Exception.class,()->workflow.own(owner,1,10,"ALL",null,null,"x".repeat(65)));
    }
    @Test void pendingTasksSortByUseThenSubmissionThenTaskIdAcrossPages() {
        var now=OffsetDateTime.now(ZoneOffset.ofHours(8));
        var start=now.plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0);
        String reviewer="rank_"+UUID.randomUUID().toString().substring(0,12);
        admin.update("INSERT INTO iam_user(username,password_hash,display_name) VALUES (?,?,?)",reviewer,FIXTURE_PASSWORD_HASH,reviewer);
        long reviewerId=user(reviewer);
        admin.update("INSERT INTO iam_user_role(user_id,role_code) VALUES (?,'M2_APPROVER')",reviewerId);
        var ids=new ArrayList<UUID>();
        for(int i=0;i<4;i++){
            String code=room+"-"+i;
            admin.update("INSERT INTO m2_approval_policy(room_code,initial_approver_id,final_approver_id,enabled) VALUES (?,?,?,true)",code,reviewerId,c);
            ids.add(copyApplication(code,applicant,i==0?start.plusHours(2):start,now.minusHours(i==0?4:i==1?1:2)));
        }
        workflow.importApplications();
        var ties=admin.queryForList("""
            SELECT c.application_id FROM m2_approval_case c JOIN m2_approval_task t ON t.case_id=c.id
            WHERE t.assignee_id=? AND c.application_id IN (?,?) ORDER BY t.id
            """,UUID.class,reviewerId,ids.get(2),ids.get(3));
        var expected=List.of(ties.get(0),ties.get(1),ids.get(1),ids.get(0));
        for(int page:List.of(1,2,1)) {
            var result=(Map<?,?>)workflow.tasks(principal(reviewer),"PENDING",page,2);
            assertEquals(4L,result.get("total"));
            assertEquals(expected.subList(2*(page-1),2*page),
                ((List<?>)result.get("items")).stream().map(row->((Map<?,?>)row).get("application_id")).toList());
        }
    }
    @Test void importsOnceAndHidesSecondLevel() {
        workflow.importApplications();assertEquals(2,admin.queryForObject("SELECT count(*) FROM m2_approval_task WHERE case_id=(SELECT id FROM m2_approval_case WHERE application_id=?)",Integer.class,app));
        assertThrows(M2Exception.class,()->workflow.detail(principal("wf_c"),task(2)));
        assertEquals("PENDING_REVIEW",state());
    }
    @Test void twoLevelsRequireResourceAcknowledgement() {
        first();assertEquals("PENDING_REVIEW",state());
        assertEquals("PENDING",admin.queryForObject("SELECT status FROM m2_approval_task WHERE id=?",String.class,task(2)));
        workflow.decide(principal("wf_c"),task(2),decision("APPROVED","终审通过",UUID.randomUUID()));
        assertEquals("CONFIRMING",state());workflow.synchronizeResource();assertEquals("APPROVED",state());
        assertEquals("PENDING_REVIEW",admin.queryForObject("SELECT status FROM m2_application WHERE id=?",String.class,app));
    }
    @Test void faultFeedUsesConfirmationTimeAndRetriesWithoutDuplicateNotices() throws Exception {
        first();workflow.decide(principal("wf_c"),task(2),decision("APPROVED","",UUID.randomUUID()));
        workflow.synchronizeResource();
        assertEquals("APPROVED",state());
        String token=UUID.randomUUID().toString();
        long after=admin.queryForObject("SELECT last_cursor FROM m2_fault_report_cursor",Long.class);
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var now=OffsetDateTime.now();
        var events=new ArrayList<Map<String,String>>();
        for(int n=1;n<=4;n++) {
            var at=switch(n){case 1 -> now.minusHours(1);case 2 -> now.plusDays(10);default -> now;};
            events.add(Map.of("eventId","M3:REPORT:"+(after+n),"roomCode",n==3?"OTHER-"+room:room,
                "faultSummary","投影故障"+n,"occurredAt",at.toString()));
        }
        server.createContext("/reports",exchange->{
            boolean auth=("Bearer "+token).equals(exchange.getRequestHeaders().getFirst("Authorization"));
            boolean query=("after="+after+"&limit=50").equals(exchange.getRequestURI().getQuery());
            int call=calls.incrementAndGet();
            var page=Map.of("events",events,"nextCursor",call==2?after+5:after+4);
            byte[] body=JSON.writeValueAsBytes(page);
            exchange.sendResponseHeaders(!auth||!query?403:call==1?503:200,body.length);
            exchange.getResponseBody().write(body);exchange.close();
        });
        server.start();
        try {
            var feed=new FaultReportConsumer(runtime,notices,mapper,"http://127.0.0.1:"+server.getAddress().getPort()+"/reports",token);
            String cursor="SELECT last_cursor FROM m2_fault_report_cursor";
            feed.poll();feed.poll();
            assertEquals(after,admin.queryForObject(cursor,Long.class));
            assertEquals(0,noticeCount(applicant,"M2_RESERVATION_FAULT",app));
            admin.execute("ALTER TABLE d_notification_delivery ADD CONSTRAINT isolated_fault_delivery CHECK(object_id<>'"+app+"' OR type<>'M2_RESERVATION_FAULT')");
            try {
                feed.poll();
                assertEquals(after,admin.queryForObject(cursor,Long.class));
            } finally { admin.execute("ALTER TABLE d_notification_delivery DROP CONSTRAINT isolated_fault_delivery"); }
            feed.poll();
            assertEquals(after+4,admin.queryForObject(cursor,Long.class));
            admin.update("UPDATE m2_fault_report_cursor SET last_cursor=?",after);
            feed.poll();flushNotices();
            assertEquals(5,calls.get());
            assertEquals(after+4,admin.queryForObject(cursor,Long.class));
            assertEquals(1,noticeCount(applicant,"M2_RESERVATION_FAULT",app));
            assertEquals(0,noticeCount(b,"M2_RESERVATION_FAULT",app));
            var message=admin.queryForMap("SELECT content,target_path FROM d_notification WHERE object_id=? AND type='M2_RESERVATION_FAULT'",app.toString());
            assertTrue(message.get("content").toString().contains("投影故障4"));
            assertTrue(message.get("content").toString().contains("预约仍有效"));
            assertEquals("/app/m2/approval/applications/"+app,message.get("target_path"));
            assertEquals("APPROVED",state());
        } finally { server.stop(0); }
    }
    @Test void firstRejectionTerminatesChain() {
        workflow.decide(principal("wf_b"),task(1),decision("REJECTED","用途不符合",UUID.randomUUID()));
        assertEquals("REJECTED",state());assertEquals("CANCELLED",admin.queryForObject("SELECT status FROM m2_approval_task WHERE id=?",String.class,task(2)));
    }
    @Test void secondRejectionAndBlankReason() {
        first();assertThrows(M2Exception.class,()->workflow.decide(principal("wf_c"),task(2),decision("REJECTED"," ",UUID.randomUUID())));
        workflow.decide(principal("wf_c"),task(2),decision("REJECTED","二审原因",UUID.randomUUID()));assertEquals("REJECTED",state());
    }
    @Test void foreignOwnerAndApplicantDenied() {
        assertThrows(M2Exception.class,()->workflow.detail(principal("wf_c"),task(1)));
        assertThrows(M2Exception.class,()->workflow.decide(principal("wf_c"),task(1),decision("APPROVED","",UUID.randomUUID())));
        assertThrows(M2Exception.class,()->workflow.tasks(principal("wf_applicant"),"PENDING",1,20));
        assertThrows(M2Exception.class,()->workflow.ownDetail(principal("wf_b"),app));
    }
    @Test void idempotentDecisionAndConflictingReplay() {
        UUID key=UUID.randomUUID();var d=decision("APPROVED","same",key);
        workflow.decide(principal("wf_b"),task(1),d);workflow.decide(principal("wf_b"),task(1),d);
        assertEquals(1,admin.queryForObject("SELECT count(*) FROM m2_approval_record WHERE request_id=?",Integer.class,key));
        assertThrows(M2Exception.class,()->workflow.decide(principal("wf_b"),task(1),decision("REJECTED","other",key)));
    }
    @Test void concurrentApprovalOnlyOneWins() throws Exception {
        var pool=Executors.newFixedThreadPool(2);
        try {
            List<Callable<Boolean>> calls=List.of(()->attempt(),()->attempt());
            var futures=pool.invokeAll(calls);int successes=0;for(var f:futures) if(f.get()) successes++;
            assertEquals(1,successes);
        } finally { pool.shutdownNow(); }
    }
    boolean attempt() { try { first();return true; } catch(M2Exception ex) { return false; } }
    @Test void timeoutTerminatesPendingTasks() {
        admin.update("UPDATE m2_approval_case SET deadline_at=now()-interval '1 minute' WHERE application_id=?",app);
        workflow.expire();assertEquals("EXPIRED",state());assertThrows(M2Exception.class,()->first());
    }
    @Test void remoteFailureDoesNotApprove() {
        first();workflow.decide(principal("wf_c"),task(2),decision("APPROVED","",UUID.randomUUID()));
        responseCode=503;workflow.synchronizeResource();assertEquals("CONFIRMING",state());
        admin.update("UPDATE m2_approval_case SET next_retry_at=now() WHERE application_id=?",app);
        responseCode=409;workflow.synchronizeResource();assertEquals("CONFIRMING",state());
        assertTrue(ownApplication(app).get("last_error").toString().contains("版本或请求冲突"));
    }
    @Test void unauthenticatedHttpIsDenied() throws Exception {
        var r=HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/m2/approval/tasks")).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(401,r.statusCode());
    }
    Map<?,?> ownApplication(UUID id) {
        return (Map<?,?>)((Map<?,?>)workflow.ownDetail(principal("wf_applicant"),id)).get("application");
    }
    ApprovalController.Withdrawal withdrawal(UUID key) { return new ApprovalController.Withdrawal(key,"申请人主动撤回"); }
    @Test void applicantWithdrawalClosesTasksAndIsIdempotent() {
        UUID key=UUID.randomUUID();
        assertEquals(true,ownApplication(app).get("can_withdraw"));
        workflow.withdraw(principal("wf_applicant"),app,withdrawal(key));
        workflow.withdraw(principal("wf_applicant"),app,withdrawal(key));
        flushNotices();flushNotices();
        assertEquals(1,noticeCount(applicant,"M2_APPLICATION_WITHDRAWN",app));
        assertEquals(0,noticeCount(b,"M2_APPLICATION_WITHDRAWN",app));
        var receipt=admin.queryForMap("SELECT * FROM d_notification WHERE object_id=? AND type='M2_APPLICATION_WITHDRAWN'",app.toString());
        assertTrue(receipt.get("content").toString().contains(room));
        assertEquals("/app/m2/approval/applications/"+app,receipt.get("target_path"));
        assertNull(receipt.get("read_at"));
        assertEquals("WITHDRAWN",state());
        assertEquals(false,ownApplication(app).get("can_withdraw"));
        assertEquals(0,admin.queryForObject("SELECT count(*) FROM m2_approval_task WHERE case_id=(SELECT id FROM m2_approval_case WHERE application_id=?) AND status IN ('PENDING','WAITING')",Integer.class,app));
        assertEquals(1,admin.queryForObject("SELECT count(*) FROM m2_approval_record WHERE request_id=?",Integer.class,key));
        assertThrows(M2Exception.class,()->first());
        assertEquals("PENDING_REVIEW",admin.queryForObject("SELECT status FROM m2_application WHERE id=?",String.class,app));
    }
    @Test void withdrawalOwnershipAndRequestKeyAreChecked() {
        UUID key=UUID.randomUUID();
        assertThrows(M2Exception.class,()->workflow.withdraw(principal("wf_b"),app,withdrawal(key)));
        workflow.withdraw(principal("wf_applicant"),app,withdrawal(key));
        assertThrows(M2Exception.class,()->workflow.withdraw(principal("wf_applicant"),app,new ApprovalController.Withdrawal(key,"不同内容")));
    }
    void assertWithdrawalDenied() {
        assertEquals(false,ownApplication(app).get("can_withdraw"));
        UUID key=UUID.randomUUID();
        var ex=assertThrows(M2Exception.class,()->workflow.withdraw(principal("wf_applicant"),app,withdrawal(key)));
        assertEquals(409,ex.status);assertEquals("WITHDRAWAL_NOT_ALLOWED",ex.code);
        assertEquals(0,admin.queryForObject("SELECT count(*) FROM m2_approval_record WHERE request_id=?",Integer.class,key));
    }
    @Test void secondLevelPendingCannotWithdraw() {
        first();assertWithdrawalDenied();assertEquals("PENDING_REVIEW",state());
        assertEquals("PENDING",admin.queryForObject("SELECT status FROM m2_approval_task WHERE id=?",String.class,task(2)));
        assertEquals(2,ownApplication(app).get("current_level"));
    }
    @Test void confirmingAndApprovedCannotWithdraw() {
        first();workflow.decide(principal("wf_c"),task(2),decision("APPROVED","",UUID.randomUUID()));
        assertWithdrawalDenied();assertEquals("CONFIRMING",state());
        assertEquals("PENDING",ownApplication(app).get("resource_state"));
        assertEquals(0,occupancyCalls.get());
        workflow.synchronizeResource();
        assertEquals(1,occupancyCalls.get());
        assertEquals("APPROVED",state());
        assertWithdrawalDenied();assertEquals("APPROVED",state());
        assertEquals("CONFIRMED",ownApplication(app).get("resource_state"));
    }
    @Test void timeoutStillReleasesUncertainResourcesAndRetriesFailure() {
        first();workflow.decide(principal("wf_c"),task(2),decision("APPROVED","",UUID.randomUUID()));
        admin.update("UPDATE m2_approval_case SET starts_at=now()-interval '1 minute',next_retry_at=now() WHERE application_id=?",app);
        responseCode=503;workflow.synchronizeResource();assertEquals("CANCELLING",state());
        assertEquals("EXPIRED",ownApplication(app).get("termination_kind"));
        admin.update("UPDATE m2_approval_case SET next_retry_at=now() WHERE application_id=?",app);
        responseCode=200;workflow.synchronizeResource();assertEquals("EXPIRED",state());
        assertEquals("RELEASED",ownApplication(app).get("resource_state"));
    }
    @Test void rejectedExpiredAndStartedApplicationsCannotWithdraw() {
        workflow.decide(principal("wf_b"),task(1),decision("REJECTED","拒绝原因",UUID.randomUUID()));
        assertThrows(M2Exception.class,()->workflow.withdraw(principal("wf_applicant"),app,withdrawal(UUID.randomUUID())));
        admin.update("UPDATE m2_application SET starts_at=starts_at-interval '8 days',ends_at=ends_at-interval '8 days' WHERE id=?",app);
        assertEquals(false,ownApplication(app).get("can_withdraw"));
        assertThrows(M2Exception.class,()->workflow.withdraw(principal("wf_applicant"),app,withdrawal(UUID.randomUUID())));
    }
    @Test void noPolicyApplicationStillHasDetailsAndCanWithdraw() {
        UUID other=UUID.randomUUID();
        admin.update("""
            INSERT INTO m2_application(id,application_no,applicant_id,applicant_name_snapshot,room_code,room_name_snapshot,
            max_attendees_snapshot,starts_at,ends_at,activity_name,purpose,expected_attendees,request_key,request_hash)
            SELECT ?,?,applicant_id,applicant_name_snapshot,?,room_name_snapshot,max_attendees_snapshot,starts_at,ends_at,
            activity_name,purpose,expected_attendees,?,request_hash FROM m2_application WHERE id=?
            """,other,"NO-POLICY-"+other,"NO-POLICY-"+other,UUID.randomUUID(),app);
        assertEquals(false,ownApplication(other).get("flow_configured"));
        admin.update("INSERT INTO m2_application_event(application_id,event_type,actor_id,request_id) VALUES (?,'SUBMITTED',?,?)",other,applicant,UUID.randomUUID());
        assertEquals(true,ownApplication(other).get("can_withdraw"));
        workflow.withdraw(principal("wf_applicant"),other,withdrawal(UUID.randomUUID()));
        assertEquals("WITHDRAWN",ownApplication(other).get("approval_status"));
        flushNotices();
        assertEquals(1,noticeCount(applicant,"M2_APPLICATION_WITHDRAWN",other));
        assertFalse(admin.queryForObject("SELECT content FROM d_notification WHERE object_id=? AND type='M2_APPLICATION_SUBMITTED'",String.class,other.toString()).contains("等待"));
        workflow.importApplications();
        assertEquals(1,admin.queryForObject("SELECT count(*) FROM m2_approval_case WHERE application_id=?",Integer.class,other));
    }
    @Test void withdrawalReceiptWaitsForLegacyRelease() {
        admin.update("""
            UPDATE m2_approval_case SET status='CANCELLING',resource_state='RELEASE_PENDING',termination_kind='WITHDRAWN',
            resource_version=2,next_retry_at=now() WHERE application_id=?
            """,app);
        flushNotices();
        assertEquals(0,noticeCount(applicant,"M2_APPLICATION_WITHDRAWN",app));
        workflow.synchronizeResource();flushNotices();
        assertEquals("WITHDRAWN",state());
        assertEquals(1,noticeCount(applicant,"M2_APPLICATION_WITHDRAWN",app));
    }
    @Test void ownerListFiltersStatusAndShanghaiSubmissionDates() {
        workflow.withdraw(principal("wf_applicant"),app,withdrawal(UUID.randomUUID()));
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var page=(Map<?,?>)workflow.own(principal("wf_applicant"),1,100,"WITHDRAWN",today,today);
        var items=(List<?>)page.get("items");assertFalse(items.isEmpty());
        assertTrue(items.stream().map(i->(Map<?,?>)i).anyMatch(i->app.equals(i.get("application_id"))));
        assertTrue(items.stream().map(i->(Map<?,?>)i).allMatch(i->"WITHDRAWN".equals(i.get("approval_status"))));
        var empty=(Map<?,?>)workflow.own(principal("wf_b"),1,100,"ALL",null,null);assertEquals(0L,empty.get("total"));
        assertThrows(M2Exception.class,()->workflow.own(principal("wf_applicant"),1,20,"ALL",today,today.minusDays(1)));
        assertThrows(M2Exception.class,()->workflow.own(principal("wf_applicant"),1,20,"INVALID",null,null));
    }
    @Test void concurrentFirstApprovalAndWithdrawalHaveOnlyOneWinner() throws Exception {
        var pool=Executors.newFixedThreadPool(2);
        try {
            List<Callable<Boolean>> calls=List.of(
                ()->{try { first();return true; } catch(M2Exception ex) {return false;}},
                ()->{try { workflow.withdraw(principal("wf_applicant"),app,withdrawal(UUID.randomUUID()));return true; } catch(M2Exception ex) {return false;}});
            int winners=0;for(var f:pool.invokeAll(calls)) if(f.get()) winners++;
            assertEquals(1,winners);
            if(state().equals("WITHDRAWN")) {
                assertEquals(0,admin.queryForObject("SELECT count(*) FROM m2_approval_task WHERE case_id=(SELECT id FROM m2_approval_case WHERE application_id=?) AND status IN ('PENDING','WAITING')",Integer.class,app));
            } else {
                assertEquals("PENDING_REVIEW",state());assertEquals(2,ownApplication(app).get("current_level"));
                assertWithdrawalDenied();
            }
        } finally {pool.shutdownNow();}
    }
    void flushNotices() {
        for(int i=0;i<50;i++) {
            long before=admin.queryForObject("SELECT count(*) FROM d_notification_delivery",Long.class);
            publisher.publish();delivery.drain();
            if(before==admin.queryForObject("SELECT count(*) FROM d_notification_delivery",Long.class)) return;
        }
        fail("Notification projection did not drain");
    }
    int noticeCount(long recipient,String type,UUID object) {
        return admin.queryForObject("SELECT count(*) FROM d_notification WHERE recipient_id=? AND type=? AND object_id=?",Integer.class,recipient,type,object.toString());
    }
    @Test void notificationProgressReflectsCommittedWorkflowAndDeduplicates() {
        flushNotices();
        assertEquals(1,noticeCount(applicant,"M2_APPLICATION_SUBMITTED",app));
        assertEquals(1,noticeCount(b,"M2_APPROVAL_TASK",task(1)));
        assertEquals(0,noticeCount(c,"M2_APPROVAL_TASK",task(2)));
        UUID key=UUID.randomUUID();var decision=decision("APPROVED","通知初审",key);
        workflow.decide(principal("wf_b"),task(1),decision);workflow.decide(principal("wf_b"),task(1),decision);
        flushNotices();
        assertEquals(1,noticeCount(applicant,"M2_INITIAL_APPROVED",app));
        assertEquals(1,noticeCount(c,"M2_APPROVAL_TASK",task(2)));
        workflow.decide(principal("wf_c"),task(2),decision("APPROVED","通知终审",UUID.randomUUID()));
        flushNotices();assertEquals("CONFIRMING",state());
        assertEquals(1,noticeCount(applicant,"M2_APPROVAL_COMPLETE",app));
        assertEquals(0,noticeCount(applicant,"M2_RESERVATION_CONFIRMED",app));
        workflow.synchronizeResource();flushNotices();flushNotices();
        assertEquals("APPROVED",state());assertEquals(1,noticeCount(applicant,"M2_RESERVATION_CONFIRMED",app));
    }
    @Test void rejectionAndExpiryNotificationsContainRealReason() {
        first();workflow.decide(principal("wf_c"),task(2),decision("REJECTED","用途不符-通知验证",UUID.randomUUID()));
        flushNotices();assertEquals(1,noticeCount(applicant,"M2_REJECTED",app));
        assertTrue(admin.queryForObject("SELECT content FROM d_notification WHERE recipient_id=? AND type='M2_REJECTED' AND object_id=?",String.class,applicant,app.toString()).contains("用途不符-通知验证"));
        assertEquals("REJECTED",state());
    }
    @Test void initialRejectionAlsoNotifiesAndNeverActivatesSecondReviewer() {
        workflow.decide(principal("wf_b"),task(1),decision("REJECTED","初审通知原因",UUID.randomUUID()));
        flushNotices();assertEquals(1,noticeCount(applicant,"M2_REJECTED",app));
        assertEquals(0,noticeCount(c,"M2_APPROVAL_TASK",task(2)));
        assertEquals("CANCELLED",admin.queryForObject("SELECT status FROM m2_approval_task WHERE id=?",String.class,task(2)));
    }
    @Test void reminderIsOnlyForCurrentTaskAndWithdrawalInvalidatesIt() {
        admin.update("UPDATE m2_approval_case SET deadline_at=now()+interval '10 minutes' WHERE application_id=?",app);
        admin.update("UPDATE m2_approval_task SET deadline_at=now()+interval '10 minutes' WHERE case_id=(SELECT id FROM m2_approval_case WHERE application_id=?)",app);
        flushNotices();flushNotices();
        assertEquals(1,noticeCount(b,"M2_TASK_DUE",task(1)));assertEquals(0,noticeCount(c,"M2_TASK_DUE",task(2)));
        workflow.withdraw(principal("wf_applicant"),app,withdrawal(UUID.randomUUID()));flushNotices();
        assertEquals(1,noticeCount(b,"M2_TASK_WITHDRAWN",task(1)));
        assertEquals(0,noticeCount(c,"M2_TASK_WITHDRAWN",task(2)));
        assertEquals("WITHDRAWN",state());
    }
    @Test void expiredTaskNotifiesApplicantAndIsNoLongerPending() {
        admin.update("UPDATE m2_approval_case SET deadline_at=now()-interval '1 minute' WHERE application_id=?",app);
        workflow.expire();flushNotices();
        assertEquals(1,noticeCount(applicant,"M2_EXPIRED",app));
        assertEquals(0,admin.queryForObject("SELECT count(*) FROM m2_approval_task WHERE case_id=(SELECT id FROM m2_approval_case WHERE application_id=?) AND status='PENDING'",Integer.class,app));
    }
    @Test void failedNoticeDeliveryRetriesWithoutChangingApproval() {
        var command=new NotificationService.Command("retry:"+app,applicant,"M2_RETRY_PROBE","重试测试","测试内容","APPLICATION",app.toString(),"/app/m2/approval/applications/"+app,OffsetDateTime.now());
        UUID id=notices.enqueue("M2",command);
        admin.execute("ALTER TABLE d_notification ADD CONSTRAINT isolated_notification_failure CHECK(delivery_id<>'"+id+"')");
        try {
            first();delivery.drain();assertEquals("PENDING_REVIEW",state());assertEquals(2,ownApplication(app).get("current_level"));
            assertEquals(0,admin.queryForObject("SELECT count(*) FROM d_notification WHERE delivery_id=?",Integer.class,id));
            assertTrue(admin.queryForObject("SELECT attempts FROM d_notification_delivery WHERE id=?",Integer.class,id)>0);
            assertNotNull(admin.queryForObject("SELECT last_error FROM d_notification_delivery WHERE id=?",String.class,id));
        } finally { admin.execute("ALTER TABLE d_notification DROP CONSTRAINT isolated_notification_failure"); }
        admin.update("UPDATE d_notification_delivery SET next_retry_at=now() WHERE id=?",id);
        delivery.drain();delivery.drain();assertEquals(1,admin.queryForObject("SELECT count(*) FROM d_notification WHERE delivery_id=?",Integer.class,id));
    }
    @Test void concurrentNotificationCreationIsIdempotentAndRejectsChangedContent() throws Exception {
        var command=new NotificationService.Command("concurrent:"+app,applicant,"M2_PROBE","并发测试","内容","APPLICATION",app.toString(),"/app/m2/approval/applications/"+app,OffsetDateTime.now());
        var pool=Executors.newFixedThreadPool(4);
        try {
            var jobs=new ArrayList<Callable<UUID>>();for(int i=0;i<8;i++) jobs.add(()->notices.enqueue("M2",command));
            var ids=new HashSet<UUID>();for(var future:pool.invokeAll(jobs)) ids.add(future.get());assertEquals(1,ids.size());
            delivery.drain();assertEquals(1,noticeCount(applicant,"M2_PROBE",app));
            assertThrows(NotificationException.class,()->notices.enqueue("M2",new NotificationService.Command(command.eventKey(),applicant,command.type(),"不同标题",command.content(),command.objectType(),command.objectId(),command.targetPath(),command.occurredAt())));
        } finally {pool.shutdownNow();}
    }
    @Test void notificationApiEnforcesOwnershipCsrfAndReadIdempotency() throws Exception {
        flushNotices();UUID id=admin.queryForObject("SELECT id FROM d_notification WHERE recipient_id=? AND type='M2_APPLICATION_SUBMITTED' AND object_id=?",UUID.class,applicant,app.toString());
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
        var owner=org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("wf_applicant").authorities(new SimpleGrantedAuthority("workspace:read"));
        var other=org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("wf_b").authorities(new SimpleGrantedAuthority("workspace:read"));
        mvc.perform(post("/api/v1/notifications/"+id+"/read").with(owner)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/notifications/"+id+"/read").with(other).with(csrf())).andExpect(status().isNotFound());
        assertNull(admin.queryForObject("SELECT read_at FROM d_notification WHERE id=?",OffsetDateTime.class,id));
        mvc.perform(post("/api/v1/notifications/"+id+"/read").with(owner).with(csrf())).andExpect(status().isNoContent());
        var read=admin.queryForObject("SELECT read_at FROM d_notification WHERE id=?",OffsetDateTime.class,id);
        mvc.perform(post("/api/v1/notifications/"+id+"/read").with(owner).with(csrf())).andExpect(status().isNoContent());
        assertEquals(read,admin.queryForObject("SELECT read_at FROM d_notification WHERE id=?",OffsetDateTime.class,id));
        var list=(Map<?,?>)notices.list(principal("wf_b"),1,100,false);
        assertTrue(((List<?>)list.get("items")).stream().map(x->(Map<?,?>)x).noneMatch(x->id.equals(x.get("id"))));
    }
    @Test void serviceNotificationCreationUsesSourceCredentialAndSafeTargets() throws Exception {
        String body=JSON.writeValueAsString(Map.of("eventKey","service:"+app,"recipientId",applicant,"type","M3_REPAIR_UPDATED","title","维修状态更新","content","合成测试","objectType","REPAIR","objectId",app.toString(),"targetPath","/app/m3/repairs/"+app,"occurredAt",OffsetDateTime.now().toString()));
        mvc.perform(post("/api/v1/internal/notifications/M3").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        var accepted=mvc.perform(post("/api/v1/internal/notifications/M3").header("Authorization","Bearer isolated-m3-notice-token").contentType("application/json").content(body)).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        mvc.perform(post("/api/v1/internal/notifications/M3").header("Authorization","Bearer isolated-m3-notice-token").contentType("application/json").content(body)).andExpect(status().isAccepted()).andExpect(content().json(accepted));
        mvc.perform(post("/api/v1/internal/notifications/M1").header("Authorization","Bearer isolated-m3-notice-token").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/internal/notifications/M3").header("Authorization","Bearer isolated-m3-notice-token").contentType("application/json").content(body.replace("/app/m3/repairs/","https://evil.invalid/"))).andExpect(status().isBadRequest());
        delivery.drain();assertEquals(1,noticeCount(applicant,"M3_REPAIR_UPDATED",app));
    }
    @Test void mismatchedResourceWindowNeverConfirmsOrSendsSuccessNotice() {
        first();workflow.decide(principal("wf_c"),task(2),decision("APPROVED","",UUID.randomUUID()));
        wrongWindow=true;workflow.synchronizeResource();flushNotices();
        assertEquals(1,occupancyCalls.get());assertEquals("CONFIRMING",state());
        assertEquals(0,noticeCount(applicant,"M2_RESERVATION_CONFIRMED",app));
        assertEquals(1,noticeCount(applicant,"M2_RESOURCE_DELAYED",app));
    }
    @Test void knownExternalConflictNotifiesWithoutCallingDestructiveEndpoint() {
        // Isolated dependency fixture only. Production code reads the authorized view, never writes M1 tables.
        admin.update("INSERT INTO m1_room(room_code,name) VALUES (?,'Synthetic dependency fixture')",room);
        admin.update("INSERT INTO m1_occupancy_block(source,source_id,source_version,room_code,state,starts_at,ends_at,reason) SELECT 'M3',?,1,room_code,'ACTIVE',starts_at,ends_at,'Synthetic maintenance' FROM m2_application WHERE id=?",UUID.randomUUID().toString(),app);
        first();workflow.decide(principal("wf_c"),task(2),decision("APPROVED","",UUID.randomUUID()));
        workflow.synchronizeResource();flushNotices();
        assertEquals(0,occupancyCalls.get());assertEquals("RESOURCE_CONFLICT",state());
        assertEquals(1,noticeCount(applicant,"M2_RESOURCE_CONFLICT",app));
        assertEquals(0,noticeCount(applicant,"M2_RESERVATION_CONFIRMED",app));
    }
    @AfterAll static void stop() { M1.stop(0); }
}
