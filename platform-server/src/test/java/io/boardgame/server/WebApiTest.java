package io.boardgame.server;

import io.boardgame.core.*;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import tools.jackson.databind.json.JsonMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class WebApiTest {
    private static final String WINDOW = "a".repeat(32);
    private final BoardgameApplication app = new BoardgameApplication();
    private final GameRegistry games = new GameRegistry(List.of(app.uno(),app.avalon()),"avalon",true);
    private final SqliteRooms store = new SqliteRooms(":memory:");
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final RoomService rooms = new RoomService(games,store,mapper,app.clock());
    private final RequestGuard guard = new RequestGuard("");
    private final WebApi api = new WebApi(rooms,games,mapper,guard,false,"");
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    WebApiTest() throws Exception {}
    @AfterEach void close() throws Exception {store.close();}

    private Object command(String route, String data) throws IOException {
        request.setCookies(new Cookie("avalon_session","a".repeat(64)));
        request.setContent(data.getBytes(StandardCharsets.UTF_8));
        return api.command(route,request);
    }

    @Test void malformedBodiesAndErrorsRemainSafe() throws Exception {
        for (String raw:List.of("null","42","[1]","{","{}".repeat(2100)))
            assertThrows(Invalid.class,()->command("create",raw));
        assertEquals("null",command("recover","{\"code\":\"000123\"}").toString());
        assertThrows(Invalid.class,()->command("voice","{}"));
        assertThrows(Invalid.class,()->command("act","{\"type\":\"chat\"}"));
        assertEquals("无效",api.invalid(new Invalid("无效")).get("error"));
        assertFalse(api.unavailable(new IllegalStateException("PRIVATE")).get("error").contains("PRIVATE"));
        assertEquals(List.of("avalon","uno"),api.games().stream().map(Game.Info::id).toList());
        assertEquals("1.4.1",api.health().get("version"));
        assertTrue(api.invitation().exists());
    }

    @Test void onlySecureRequestsSetSecureCookieAndExistingSessionIsReused() throws Exception {
        assertThrows(Invalid.class,()->Sessions.key(request));
        var res = new MockHttpServletResponse();
        api.session(request,res);
        String header=res.getHeader("Set-Cookie");
        assertTrue(header.contains("HttpOnly") && header.contains("SameSite=Lax"));
        assertFalse(header.contains("Secure"));
        request.setSecure(true);
        request.setCookies(new Cookie("other","bad"),new Cookie("avalon_session","short"));
        res=new MockHttpServletResponse();
        var cloud=new WebApi(rooms,games,mapper,guard,false,"https://example.test");
        assertEquals(List.of("https://example.test"),cloud.session(request,res).get("local"));
        assertTrue(res.getHeader("Set-Cookie").contains("Secure"));
        String value="f".repeat(64);
        request.setCookies(new Cookie("avalon_session",value));
        assertNotEquals(value,Sessions.key(request));
        res=new MockHttpServletResponse();
        assertEquals(false,api.session(request,res).get("lan"));
        assertNull(res.getHeader("Set-Cookie"));
        var lan=new WebApi(rooms,games,mapper,guard,true,"");
        assertEquals(true,lan.session(request,res).get("lan"));
    }

    @Test void sseIsPrivateAndUnbufferedAndLosingTabIsRevoked() throws Exception {
        var table=(Map<?,?>)command("create","""
                {"game":"uno","name":"青山","size":2,"practice":true}
                """);
        String code=(String)table.get("code");
        assertFalse(table.containsKey("self"));
        var res=new MockHttpServletResponse();
        var first=api.events(request,res,code,WINDOW,"");
        assertEquals("no",first.getHeaders().getFirst("X-Accel-Buffering"));
        var second=api.events(request,res,code,"b".repeat(32),"");
        var output=new ByteArrayOutputStream();
        second.getBody().writeTo(output);
        assertTrue(output.toString().contains("event: occupied"));
        api.events(request,res,code,"b".repeat(32),WINDOW);
        output.reset();
        first.getBody().writeTo(output);
        assertTrue(output.toString().contains("event: replaced"));
        assertFalse(output.toString().contains("self"));
        assertThrows(Invalid.class,()->rooms.subscribe(code,"a","bad",""));
        assertThrows(Invalid.class,()->rooms.subscribe("bad","a",WINDOW,""));
        assertFalse(rooms.subscribe(code,"intruder",WINDOW,"").active());
        rooms.stop();
    }

    @Test void boundedStreamDropsAudioFirstThenDisconnectsWithoutDeliveringStaleHands() {
        var count=new AtomicInteger();
        var stream=new EventStream(WINDOW,s->count.incrementAndGet());
        for(int n=0;n<50;n++)stream.voice("packet");
        for(int n=0;n<24;n++)stream.send("private state");
        assertTrue(stream.active());
        stream.send("overflow");
        assertFalse(stream.active());
        var out=new ByteArrayOutputStream();
        stream.writeTo(out,new MockHttpServletResponse());
        assertEquals(1,count.get());
        assertFalse(out.toString().contains("private state"));
        assertFalse(out.toString().contains("packet"));
        var broken=new EventStream(WINDOW,s->count.incrementAndGet());
        broken.writeTo(new OutputStream(){
            @Override public void write(int value) throws IOException {throw new IOException();}
        },new MockHttpServletResponse());
        assertEquals(2,count.get());
    }

    private int filter(RequestGuard filter,String path,String origin) throws Exception {
        var req=new MockHttpServletRequest("POST",path);
        req.addHeader("Host","localhost");
        if (origin!=null) req.addHeader("Origin",origin);
        var res=new MockHttpServletResponse();
        filter.doFilter(req,res,new MockFilterChain());
        assertEquals("no-store",res.getHeader("Cache-Control"));
        return res.getStatus();
    }

    @Test void originAndRateBucketsAreIndependent() throws Exception {
        assertThrows(IllegalArgumentException.class,()->new RequestGuard("http://invalid"));
        assertEquals(403,filter(guard,"/api/act",null));
        assertEquals(403,filter(guard,"/api/act","https://elsewhere"));
        assertEquals(403,filter(new RequestGuard("https://example.test"),"/api/act","http://localhost"));
        for(int i=0;i<16;i++) assertEquals(i==15?429:200,filter(guard,"/api/create","http://localhost"));
        for(int i=0;i<41;i++) assertEquals(i==40?429:200,filter(guard,"/api/join","http://localhost"));
        assertEquals(200,filter(guard,"/api/voice","http://localhost"));
        assertEquals(200,filter(guard,"/api/act","http://localhost"));
        guard.purge();
        assertTrue(guard.allow("independent",1));
        assertFalse(guard.allow("independent",1));
    }
}
