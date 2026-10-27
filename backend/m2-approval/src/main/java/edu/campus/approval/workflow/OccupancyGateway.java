package edu.campus.approval.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class OccupancyGateway {
    private final String base,token,mode; private final ObjectMapper json;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
    public OccupancyGateway(@Value("${m2.approval.occupancy-url:${M2_OCCUPANCY_URL:}}") String base,@Value("${M1_M2_TOKEN:}") String token,ObjectMapper json,
        @Value("${m2.approval.occupancy-mode:${M2_OCCUPANCY_MODE:DISABLED}}") String mode,org.springframework.jdbc.core.JdbcTemplate db) {
        if(!base.isEmpty()) {
            URI uri=URI.create(base.replace("{applicationId}","00000000-0000-4000-8000-000000000000"));
            if(uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null||(!"https".equals(uri.getScheme())&&!("http".equals(uri.getScheme())&&Set.of("127.0.0.1","localhost","[::1]").contains(uri.getHost()))))
                throw new IllegalArgumentException("Occupancy endpoint requires HTTPS or explicit loopback HTTP");
        }
        if(!Set.of("DISABLED","SUBMISSION_SNAPSHOT").contains(mode)) throw new IllegalArgumentException("Unknown M2 occupancy mode");
        this.base=base;this.token=token;this.json=json;this.mode=mode;this.db=db;
    }
    public String send(Map<String,Object> c) {
        // Explicit configuration is required after the cross-team conflict policy is decided.
        if(base.isBlank()||token.isBlank()||mode.equals("DISABLED")) return "资源确认接口尚未启用，等待负责人配置";
        try {
            // Explicitly accepted development policy: submission's existing shared-view check protects committed earlier bookings.
            // In-flight earlier transactions remain an acknowledged limitation; never claim atomic timestamp priority.
            if(!c.get("status").equals("CANCELLING") && Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM v_m1_m2_busy_window b WHERE b.room_code=?
                  AND b.block_kind IN ('M2','M3') AND b.starts_at<? AND (b.ends_at IS NULL OR b.ends_at>?)
                  AND (b.block_kind<>'M2' OR b.source_id IS DISTINCT FROM ?))
                """,Boolean.class,c.get("room_code"),c.get("ends_at"),c.get("starts_at"),c.get("application_id").toString()))) return "CONFLICT";
            String url=base.replace("{applicationId}",c.get("application_id").toString());
            var body=new LinkedHashMap<String,Object>();
            body.put("roomCode",c.get("room_code"));body.put("startsAt",c.get("starts_at").toString().replace(' ','T'));
            body.put("endsAt",c.get("ends_at").toString().replace(' ','T'));
            body.put("state",c.get("status").equals("CANCELLING")?"RELEASED":"ACTIVE");
            body.put("reason","M2 application "+c.get("application_id"));body.put("sourceVersion",c.get("resource_version"));
            // Serialize PostgreSQL timestamps as ISO-8601 instants, independent of host timezone.
            body.put("startsAt",((java.sql.Timestamp)c.get("starts_at")).toInstant().toString());
            body.put("endsAt",((java.sql.Timestamp)c.get("ends_at")).toInstant().toString());
            var request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4)).header("Authorization","Bearer "+token)
                .header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            var response=http.send(request,HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()>=200&&response.statusCode()<300) {
                var ack=json.readTree(response.body());
                if(!Objects.toString(body.get("state")).equals(ack.path("state").asText())||
                    !"M2".equals(ack.path("source").asText())||!c.get("application_id").toString().equals(ack.path("sourceId").asText())||
                    !c.get("room_code").equals(ack.path("roomCode").asText())||ack.path("sourceVersion").asLong()!=((Number)c.get("resource_version")).longValue()||
                    !java.time.Instant.parse(ack.path("startsAt").asText()).equals(((java.sql.Timestamp)c.get("starts_at")).toInstant())||
                    !java.time.Instant.parse(ack.path("endsAt").asText()).equals(((java.sql.Timestamp)c.get("ends_at")).toInstant()))
                    return "资源确认响应不匹配，等待重试或人工核查";
                return "OK";
            }
            // Current M1 uses 409 for stale versions/payload mismatch, not an unambiguous resource conflict.
            return response.statusCode()==409?"资源服务返回版本或请求冲突，尚未确认占用，等待重试或核查":"资源服务返回状态 "+response.statusCode();
        } catch(InterruptedException ex) { Thread.currentThread().interrupt();return "资源确认被中断"; }
        catch(Exception ex) { return "资源确认暂不可用，稍后重试"; }
    }
}
