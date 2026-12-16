package edu.campus.identity;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.*;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

// A cached context would keep polling approval jobs in the next class's test database.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "app.login-limit=3","app.login-window-seconds=3"})
class AuthenticationIntegrationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired SessionRepository<? extends Session> sessions;
    CookieManager cookies;
    HttpClient client;
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        String url=System.getenv("TEST_DB_URL");
        if(url==null || !url.endsWith("/campus_test")) throw new IllegalStateException("Run scripts/test.ps1: isolated campus_test database required");
        registry.add("spring.datasource.url",()->url);
    }
    @BeforeEach void browser() {
        cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        client=HttpClient.newBuilder().cookieHandler(cookies).build();
        db.update("DELETE FROM iam_login_audit");
    }
    HttpResponse<String> request(String method,String path,String body,String token) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1"+path));
        if(token!=null) builder.header("X-CSRF-TOKEN",token);
        if("POST".equals(method)) builder.header("Content-Type","application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body==null?"":body));
        else builder.GET();
        return client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
    String csrf() throws Exception { return json.readTree(request("GET","/auth/csrf",null,null).body()).get("token").asText(); }
    String password() { return System.getenv("APP_DEMO_PASSWORD"); }
    String form(String name,String password) {
        return "username="+URLEncoder.encode(name,StandardCharsets.UTF_8)+"&password="+URLEncoder.encode(password,StandardCharsets.UTF_8);
    }
    String cookie() { return cookies.getCookieStore().getCookies().stream().filter(c->c.getName().equals("SESSION")).findFirst().orElseThrow().getValue(); }
    void login() throws Exception { assertEquals(200,request("POST","/auth/login",form("member",password()),csrf()).statusCode()); }

    @Test void unauthenticatedAndCsrfFailuresAreRejected() throws Exception {
        assertEquals(401,request("GET","/auth/me",null,null).statusCode());
        assertEquals(403,request("POST","/auth/login",form("member",password()),null).statusCode());
        csrf();
        assertEquals(403,request("POST","/auth/login",form("member",password()),"wrong").statusCode());
        assertEquals(401,request("GET","/auth/me",null,null).statusCode());
    }
    @Test void wrongUnknownAndDisabledHaveIdenticalErrors() throws Exception {
        String token=csrf();
        for(String name:List.of("member","unknown","disabled")) {
            var response=request("POST","/auth/login",form(name,"wrong-password"),token);
            assertEquals(401,response.statusCode());
            var error=json.readTree(response.body());
            assertEquals("INVALID_CREDENTIALS",error.get("code").asText());
            assertEquals("账号或密码不正确",error.get("message").asText());
            assertNotNull(error.get("requestId"));
            assertEquals(401,request("GET","/auth/me",null,null).statusCode());
        }
        assertEquals(401,request("POST","/auth/login",form("disabled",password()),token).statusCode());
    }
    @Test void loginRotatesSessionRestoresUserAndLogoutInvalidatesOldCookie() throws Exception {
        String oldCsrf=csrf(), anonymousCookie=cookie();
        var response=request("POST","/auth/login",form(" MEMBER ",password()),oldCsrf);
        assertEquals(200,response.statusCode());
        String authenticatedCookie=cookie();
        assertNotEquals(anonymousCookie,authenticatedCookie);
        assertTrue(response.headers().allValues("Set-Cookie").stream().anyMatch(v->v.contains("HttpOnly") && v.contains("SameSite=Lax")));
        var me=request("GET","/auth/me",null,null);
        assertEquals(200,me.statusCode());
        assertEquals("member",json.readTree(me.body()).get("username").asText());
        assertFalse(me.body().contains("password"));
        assertTrue(me.body().contains("workspace:read"));
        assertEquals(200,request("GET","/auth/me",null,null).statusCode());
        assertEquals(403,request("POST","/auth/logout","",oldCsrf).statusCode());
        assertEquals(403,request("POST","/auth/logout","",null).statusCode());
        assertEquals(204,request("POST","/auth/logout","",csrf()).statusCode());
        var oldRequest=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/auth/me"))
            .header("Cookie","SESSION="+authenticatedCookie).GET().build();
        assertEquals(401,HttpClient.newHttpClient().send(oldRequest,HttpResponse.BodyHandlers.ofString()).statusCode());
    }
    @Test void clientCannotInjectRoles() throws Exception {
        assertEquals(400,request("POST","/auth/login",form("member",password())+"&role=ADMIN",csrf()).statusCode());
        assertEquals(400,request("POST","/auth/login",form("member","密".repeat(25)),csrf()).statusCode());
        assertEquals(400,request("POST","/auth/login",form("member",password())+"&username=other",csrf()).statusCode());
        assertEquals(401,request("GET","/auth/me",null,null).statusCode());
    }
    @Test void expiredSessionRequiresNewLogin() throws Exception {
        login();
        String sessionId=new String(Base64.getDecoder().decode(cookie()),StandardCharsets.UTF_8);
        expire(sessions,sessionId);
        assertEquals(401,request("GET","/auth/me",null,null).statusCode());
    }
    private <S extends Session> void expire(SessionRepository<S> repository,String id) {
        S session=repository.findById(id);assertNotNull(session);
        session.setLastAccessedTime(Instant.now().minusSeconds(3600));repository.save(session);
    }
    @Test void failedLoginsAreThrottledAndRecover() throws Exception {
        String token=csrf();
        for(int i=0;i<3;i++) assertEquals(401,request("POST","/auth/login",form("unknown","wrong"),token).statusCode());
        assertEquals(429,request("POST","/auth/login",form("unknown","wrong"),token).statusCode());
        Thread.sleep(3200);
        assertEquals(401,request("POST","/auth/login",form("unknown","wrong"),token).statusCode());
    }
    @Test void runtimeRoleCannotCreateTablesOrModifyUsers() {
        assertThrows(org.springframework.dao.DataAccessException.class,()->db.execute("CREATE TABLE forbidden_test(id int)"));
        assertThrows(org.springframework.dao.DataAccessException.class,()->db.update("UPDATE iam_user SET enabled=false WHERE username='member'"));
        var hashes=db.queryForList("SELECT password_hash FROM iam_user",String.class);
        assertTrue(hashes.stream().allMatch(v->v.startsWith("$2a$12$") && !v.equals(password())));
    }
    @Test void authenticatedUnknownApiIsDeniedWithJson() throws Exception {
        login();var response=request("GET","/unimplemented",null,null);
        assertEquals(403,response.statusCode());
        assertEquals("FORBIDDEN",json.readTree(response.body()).get("code").asText());
    }
}
