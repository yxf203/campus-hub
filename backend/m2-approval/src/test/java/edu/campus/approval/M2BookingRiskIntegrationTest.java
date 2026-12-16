package edu.campus.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.identity.IdentityApplication;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=IdentityApplication.class, properties={
    "m2.risk-lookup.token=isolated-risk-token", "M1_M2_TOKEN=another-service-token",
    "m2.approval.poll-ms=3600000", "m2.notifications.poll-ms=3600000", "notifications.delivery-poll-ms=3600000"})
@AutoConfigureMockMvc
class M2BookingRiskIntegrationTest {
    static final String PATH="/api/v1/internal/m2/booking-risks";
    static final String TOKEN="Bearer isolated-risk-token";
    static final String FIXTURE_PASSWORD_HASH=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12)
        .encode(UUID.randomUUID().toString());
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    JdbcTemplate owner;
    long applicant;
    String room;
    OffsetDateTime day;

    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url",M2BookingRiskIntegrationTest::testUrl);
    }

    static String testUrl() {
        String url=System.getenv("M2_RISK_TEST_DB_URL");
        if(url!=null) {
            if(!url.matches("jdbc:postgresql://(127\\.0\\.0\\.1|localhost)(:\\d+)?/campus_m2_risk_test")
                || !"true".equals(System.getenv("M2_RISK_TEST_DB_DISPOSABLE")))
                throw new IllegalStateException("Explicit disposable local campus_m2_risk_test database required");
            return url;
        }
        url=System.getenv("TEST_DB_URL");
        if(url==null || !url.matches("jdbc:postgresql://(127\\.0\\.0\\.1|localhost|postgres)(:\\d+)?/campus_test")
            || !"true".equals(System.getenv("M1_TEST_DB_DISPOSABLE")))
            throw new IllegalStateException("Explicit disposable campus_test database required");
        return url;
    }

    @BeforeEach void fixtures() {
        owner=new JdbcTemplate(new DriverManagerDataSource(testUrl(),
            System.getenv("DB_MIGRATION_USER"),System.getenv("DB_MIGRATION_PASSWORD")));
        String unique=UUID.randomUUID().toString();
        applicant=owner.queryForObject("INSERT INTO iam_user(username,password_hash,display_name) VALUES (?,?,?) RETURNING id",
            Long.class,"risk-"+unique,FIXTURE_PASSWORD_HASH,"Synthetic applicant");
        room="RISK-"+unique.substring(0,12);
        day=LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(7).atStartOfDay().atOffset(ZoneOffset.ofHours(8));
    }

    UUID application(String code,int start,int end,String status,String confirmation) {
        UUID id=UUID.randomUUID();
        owner.update("""
            INSERT INTO m2_application(id,application_no,applicant_id,applicant_name_snapshot,room_code,room_name_snapshot,
              max_attendees_snapshot,starts_at,ends_at,activity_name,purpose,expected_attendees,status,resource_confirmation,request_key,request_hash)
            VALUES (?,?,?,'Private name',?,'Private room',30,?,?,'Private activity','Private purpose',10,?,?,?,?)
            """,id,"R-"+id,applicant,code,day.plusHours(start),day.plusHours(end),status,confirmation,UUID.randomUUID(),"a".repeat(64));
        return id;
    }

    void approval(UUID application,String code,int start,int end,String status,int level,String resource,OffsetDateTime deadline) {
        owner.update("""
            INSERT INTO m2_approval_case(application_id,applicant_id,room_code,starts_at,ends_at,status,current_level,resource_state,deadline_at)
            VALUES (?,?,?,?,?,?,?,?,?)
            """,application,applicant,code,day.plusHours(start),day.plusHours(end),status,level,resource,deadline);
    }

    MockHttpServletRequestBuilder query(String[] rooms,OffsetDateTime start,OffsetDateTime end) {
        return get(PATH).param("roomCodes",rooms).param("startsAt",start.toString()).param("endsAt",end.toString());
    }

    @Test void returnsOnlyClippedOverlapsAndDistinguishesApprovalStateForBatches() throws Exception {
        application(room,14,16,"PENDING_REVIEW","NOT_REQUESTED");
        String second=room+"-B";
        UUID reviewing=application(second,13,15,"PENDING_REVIEW","NOT_REQUESTED");
        approval(reviewing,second,13,15,"PENDING_REVIEW",2,"NOT_REQUESTED",day.minusDays(1));
        String third=room+"-C";
        UUID confirming=application(third,14,16,"PENDING_REVIEW","NOT_REQUESTED");
        approval(confirming,third,14,16,"CONFIRMING",2,"UNKNOWN",day.minusDays(1));
        application(room+"-D",14,16,"CONFIRMING","PENDING");
        application(room,11,13,"PENDING_REVIEW","NOT_REQUESTED");
        application(room,16,18,"PENDING_REVIEW","NOT_REQUESTED");
        application(room+"-OTHER",14,16,"PENDING_REVIEW","NOT_REQUESTED");

        var response=mvc.perform(query(new String[]{room,second,third,room+"-D"},day.plusHours(13),day.plusHours(16))
            .header("Authorization",TOKEN)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")))
            .andReturn().getResponse().getContentAsString();
        JsonNode root=json.readTree(response), items=root.path("items");
        assertEquals(Set.of("items"),fieldNames(root));
        assertEquals(4,items.size(),response);
        Map<String,JsonNode> byRoom=new HashMap<>();
        items.forEach(item->{assertEquals(Set.of("applicationId","roomCode","startsAt","endsAt","status"),fieldNames(item));
            assertDoesNotThrow(()->UUID.fromString(item.path("applicationId").asText()));byRoom.put(item.path("roomCode").asText(),item);});
        assertEquals("PENDING_REVIEW",byRoom.get(room).path("status").asText());
        assertEquals("PENDING_REVIEW",byRoom.get(second).path("status").asText());
        assertEquals("APPROVED_AWAITING_RESOURCE_CONFIRMATION",byRoom.get(third).path("status").asText());
        assertEquals("APPROVED_AWAITING_RESOURCE_CONFIRMATION",byRoom.get(room+"-D").path("status").asText());
        assertEquals(day.plusHours(14).toInstant(),OffsetDateTime.parse(byRoom.get(room).path("startsAt").asText()).toInstant());
        assertEquals(day.plusHours(15).toInstant(),OffsetDateTime.parse(byRoom.get(second).path("endsAt").asText()).toInstant());
        assertFalse(response.contains("Private"));
    }

    @Test void excludesTerminalCasesAndPendingCasesPastTheirDeadlineEvenWhenApplicationIsStale() throws Exception {
        for(String status:List.of("REJECTED","WITHDRAWN","EXPIRED","RESOURCE_CONFLICT","CANCELLING","APPROVED")) {
            String code=room+"-"+status;
            UUID application=application(code,14,16,"PENDING_REVIEW","NOT_REQUESTED");
            approval(application,code,14,16,status,2,status.equals("APPROVED")?"CONFIRMED":"NOT_REQUESTED",day.minusDays(1));
        }
        String timedOut=room+"-TIMEOUT";
        UUID pending=application(timedOut,14,16,"PENDING_REVIEW","NOT_REQUESTED");
        approval(pending,timedOut,14,16,"PENDING_REVIEW",1,"NOT_REQUESTED",OffsetDateTime.now().minusMinutes(1));
        for(String status:List.of("REJECTED","WITHDRAWN","EXPIRED","APPROVED"))
            application(room+"-LEGACY-"+status,14,16,status,status.equals("APPROVED")?"CONFIRMED":"NOT_REQUESTED");
        var rooms=List.of("REJECTED","WITHDRAWN","EXPIRED","RESOURCE_CONFLICT","CANCELLING","APPROVED").stream()
            .map(s->room+"-"+s).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        rooms.add(timedOut);
        for(String status:List.of("REJECTED","WITHDRAWN","EXPIRED","APPROVED")) rooms.add(room+"-LEGACY-"+status);
        mvc.perform(query(rooms.toArray(String[]::new),day.plusHours(13),day.plusHours(17)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andExpect(content().json("{\"items\":[]}"));
    }

    @Test void singleRoomAndHalfOpenAdjacentWindowsWork() throws Exception {
        application(room,14,16,"PENDING_REVIEW","NOT_REQUESTED");
        mvc.perform(query(new String[]{room},day.plusHours(12),day.plusHours(14)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andExpect(content().json("{\"items\":[]}"));
        var response=mvc.perform(query(new String[]{room},day.plusHours(13),day.plusHours(15)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode row=json.readTree(response).path("items").get(0);
        assertEquals(day.plusHours(14).toInstant(),OffsetDateTime.parse(row.path("startsAt").asText()).toInstant());
        assertEquals(day.plusHours(15).toInstant(),OffsetDateTime.parse(row.path("endsAt").asText()).toInstant());
    }

    @Test void identicalClippedWindowsRetainStableApplicationIdsForReconfirmation() throws Exception {
        UUID first=application(room,14,16,"PENDING_REVIEW","NOT_REQUESTED");
        var before=mvc.perform(query(new String[]{room},day.plusHours(15),day.plusHours(16)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(first.toString(),json.readTree(before).path("items").get(0).path("applicationId").asText());
        UUID second=application(room,15,17,"PENDING_REVIEW","NOT_REQUESTED");
        var after=mvc.perform(query(new String[]{room},day.plusHours(15),day.plusHours(16)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode rows=json.readTree(after).path("items");
        assertEquals(2,rows.size());
        Set<String> ids=new HashSet<>();rows.forEach(row->ids.add(row.path("applicationId").asText()));
        assertEquals(Set.of(first.toString(),second.toString()),ids);
        assertEquals(rows.get(0).path("startsAt"),rows.get(1).path("startsAt"));
        assertEquals(rows.get(0).path("endsAt"),rows.get(1).path("endsAt"));
        var expanded=mvc.perform(query(new String[]{room},day.plusHours(13),day.plusHours(18)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Set<String> expandedIds=new HashSet<>();json.readTree(expanded).path("items").forEach(row->expandedIds.add(row.path("applicationId").asText()));
        assertEquals(ids,expandedIds);
    }

    @Test void approvalProgressChangesTheSnapshotWithoutChangingTheApplicationId() throws Exception {
        UUID id=application(room,14,16,"PENDING_REVIEW","NOT_REQUESTED");
        approval(id,room,14,16,"PENDING_REVIEW",1,"NOT_REQUESTED",day.minusDays(1));
        var before=mvc.perform(query(new String[]{room},day.plusHours(13),day.plusHours(17)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode pending=json.readTree(before).path("items").get(0);
        assertEquals(id.toString(),pending.path("applicationId").asText());
        assertEquals("PENDING_REVIEW",pending.path("status").asText());
        owner.update("UPDATE m2_approval_case SET status='CONFIRMING',current_level=2,resource_state='PENDING' WHERE application_id=?",id);
        var after=mvc.perform(query(new String[]{room},day.plusHours(13),day.plusHours(17)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode confirming=json.readTree(after).path("items").get(0);
        assertEquals(id.toString(),confirming.path("applicationId").asText());
        assertEquals("APPROVED_AWAITING_RESOURCE_CONFIRMATION",confirming.path("status").asText());
    }

    @Test void excludesOverdueEligibleApplicationBeforeWorkflowImport() throws Exception {
        long initial=owner.queryForObject("INSERT INTO iam_user(username,password_hash,display_name) VALUES (?,?,?) RETURNING id",
            Long.class,"review-"+UUID.randomUUID(),FIXTURE_PASSWORD_HASH,"Synthetic reviewer");
        long last=owner.queryForObject("INSERT INTO iam_user(username,password_hash,display_name) VALUES (?,?,?) RETURNING id",
            Long.class,"review-"+UUID.randomUUID(),FIXTURE_PASSWORD_HASH,"Synthetic reviewer");
        owner.update("INSERT INTO m2_approval_policy(room_code,initial_approver_id,final_approver_id,timeout_hours,enabled) VALUES (?,?,?,1,true)",room,initial,last);
        UUID id=application(room,14,16,"PENDING_REVIEW","NOT_REQUESTED");
        owner.update("UPDATE m2_application SET created_at=now()-interval '2 hours' WHERE id=?",id);
        mvc.perform(query(new String[]{room},day.plusHours(13),day.plusHours(17)).header("Authorization",TOKEN))
            .andExpect(status().isOk()).andExpect(content().json("{\"items\":[]}"));
    }

    @Test void requiresDedicatedCredentialEvenForAuthenticatedUsers() throws Exception {
        mvc.perform(query(new String[]{room},day,day.plusDays(1))).andExpect(status().isUnauthorized());
        mvc.perform(query(new String[]{room},day,day.plusDays(1)).header("Authorization","Bearer wrong")).andExpect(status().isUnauthorized());
        mvc.perform(query(new String[]{room},day,day.plusDays(1)).header("Authorization","Bearer another-service-token")).andExpect(status().isUnauthorized());
        mvc.perform(query(new String[]{room},day,day.plusDays(1)).with(user("member").authorities(()->"workspace:read"))).andExpect(status().isUnauthorized());
        mvc.perform(query(new String[]{room},day,day.plusDays(1)).header("Authorization",TOKEN,"Bearer wrong")).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).header("Authorization",TOKEN)).andExpect(status().isMethodNotAllowed());
    }

    @Test void rejectsInvalidOrExcessiveQueries() throws Exception {
        mvc.perform(query(new String[]{room},day,day).header("Authorization",TOKEN)).andExpect(status().isBadRequest());
        mvc.perform(query(new String[]{room},day,day.plusDays(32)).header("Authorization",TOKEN)).andExpect(status().isBadRequest());
        mvc.perform(query(new String[]{" "},day,day.plusDays(1)).header("Authorization",TOKEN)).andExpect(status().isBadRequest());
        String[] tooMany=new String[101]; Arrays.fill(tooMany,room);
        mvc.perform(query(tooMany,day,day.plusDays(1)).header("Authorization",TOKEN)).andExpect(status().isBadRequest());
        mvc.perform(get(PATH).header("Authorization",TOKEN).param("roomCodes",room).param("startsAt","not-a-date").param("endsAt",day.toString()))
            .andExpect(status().isBadRequest());
    }

    @Test void databaseFailureDoesNotBecomeAnEmptyRiskList() throws Exception {
        Assumptions.assumeTrue(System.getenv("M2_RISK_TEST_DB_URL")!=null,
            "Permission changes require a dedicated risk test database");
        owner.execute("REVOKE SELECT ON m2_application FROM campus_identity");
        try {
            mvc.perform(query(new String[]{room},day,day.plusDays(1)).header("Authorization",TOKEN))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        } finally { owner.execute("GRANT SELECT ON m2_application TO campus_identity"); }
    }

    static Set<String> fieldNames(JsonNode node) {
        Set<String> fields=new HashSet<>();node.fieldNames().forEachRemaining(fields::add);return fields;
    }
}

@SpringBootTest(classes=IdentityApplication.class, properties={
    "m2.risk-lookup.token=", "m2.approval.poll-ms=3600000", "m2.notifications.poll-ms=3600000", "notifications.delivery-poll-ms=3600000"})
@AutoConfigureMockMvc
class M2BookingRiskUnconfiguredIntegrationTest {
    @Autowired MockMvc mvc;
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) { M2BookingRiskIntegrationTest.database(properties); }

    @Test void unconfiguredCredentialFailsClosed() throws Exception {
        mvc.perform(get(M2BookingRiskIntegrationTest.PATH).header("Authorization",M2BookingRiskIntegrationTest.TOKEN)
            .param("roomCodes","JA101").param("startsAt","2030-01-01T09:00:00+08:00").param("endsAt","2030-01-01T10:00:00+08:00"))
            .andExpect(status().isUnauthorized());
    }
}

@SpringBootTest(classes=IdentityApplication.class, properties={
    "m2.risk-lookup.token=isolated-risk-token", "m2.approval.poll-ms=3600000", "m2.notifications.poll-ms=3600000", "notifications.delivery-poll-ms=3600000"})
@AutoConfigureMockMvc
class M2BookingRiskUnavailableIntegrationTest {
    @Autowired MockMvc mvc;
    @MockitoBean BookingRiskService service;
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) { M2BookingRiskIntegrationTest.database(properties); }

    @Test void persistenceFailureReturnsUnavailableInsteadOfAnEmptySnapshot() throws Exception {
        org.mockito.Mockito.when(service.lookup(org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any(OffsetDateTime.class),org.mockito.ArgumentMatchers.any(OffsetDateTime.class)))
            .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic database outage"));
        mvc.perform(get(M2BookingRiskIntegrationTest.PATH).header("Authorization",M2BookingRiskIntegrationTest.TOKEN)
            .param("roomCodes","JA101").param("startsAt","2030-01-01T09:00:00+08:00").param("endsAt","2030-01-01T10:00:00+08:00"))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }
}
