package io.boardgame.server;

import io.boardgame.avalon.Avalon;
import io.boardgame.core.*;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class RoomServiceTest {
    private static final String WINDOW = "a".repeat(32);
    private static final class TestClock extends Clock {
        private Instant time = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(time, zone); }
        @Override public Instant instant() { return time; }
        void advance(long millis) { time = time.plusMillis(millis); }
    }

    private final TestClock clock = new TestClock();
    private final GameRegistry games = new GameRegistry(List.of(new Avalon()), "avalon", true);
    private final JsonMapper json = JsonMapper.builder().build();
    private SqliteRooms store;
    private RoomService rooms;
    private String code;

    @BeforeEach void setUp() throws Exception {
        store = new SqliteRooms(":memory:");
        rooms = new RoomService(games, store, json, clock);
    }

    @AfterEach void close() throws Exception {
        store.close();
    }

    private Map<?,?> request(String key, String route, Object... params) {
        var fields = new HashMap<String,Object>();
        fields.put("window",WINDOW);
        fields.put("code",code);
        for (int i = 0; i < params.length; i += 2) fields.put((String)params[i],params[i + 1]);
        return (Map<?,?>) rooms.request(route, key, new Input(fields));
    }

    private Map<?,?> create(boolean practice) {
        var view = request("host", "create", "name","房主", "size",5, "practice",practice);
        code = (String) view.get("code");
        return view;
    }

    @Test void rosterChangesInvalidateReadyAndSessionOwnsSeat() {
        var first = create(false);
        rooms.subscribe(code,"host",WINDOW,"");
        request("host","act","stage",first.get("stage"),"type","ready","ready",true);
        assertThrows(Invalid.class, () -> request("other","join","name","房主"));
        var joined = request("other","join","name","Ａlice ");
        assertThrows(Invalid.class, () -> request("third","join","name","alice"));
        assertEquals(2,joined.get("me"));
        assertFalse((boolean)((Map<?,?>)((List<?>)joined.get("players")).getFirst()).get("ready"));
        assertThrows(Invalid.class, () -> request("host","act","stage",first.get("stage"),"type","ready","ready",true));
        rooms.subscribe(code,"other",WINDOW,"");
        assertThrows(Invalid.class, () -> request("other","act","stage",joined.get("stage"),"type","fill"));
        var after = request("host","act","stage",joined.get("stage"),"type","kick","seat",2);
        assertNull(request("other","recover"));
        assertEquals(1, ((List<?>)after.get("players")).size());
        assertNull(request("host","act","stage",after.get("stage"),"type","leave"));
        assertTrue(store.load().isEmpty());
    }

    @Test void hostTransferAndEmptyRoomExpiryFollowServerTime() {
        create(false);
        request("second","join","name","二号");
        rooms.subscribe(code,"second",WINDOW,"");
        clock.advance(59_999);
        rooms.tick();
        assertEquals(1,request("second","recover").get("host"));
        clock.advance(1);
        rooms.tick();
        assertEquals(2,request("host","recover").get("host"));
        rooms.stop();
        rooms = new RoomService(games,store,json,clock);
        clock.advance(1_799_999);
        rooms.tick();
        assertNotNull(request("host","recover"));
        clock.advance(1);
        rooms.tick();
        assertNull(request("host","recover"));
        assertTrue(store.load().isEmpty());
    }

    @Test void botsWaitForAConnectionAndResumeTheSameSpeechAfterRestart() {
        var first = create(true);
        clock.advance(2000);
        rooms.tick();
        assertEquals(0, request("host","recover").get("count"));
        rooms.subscribe(code,"host",WINDOW,"");
        rooms.tick();
        assertEquals(4,request("host","recover").get("count"));
        var speaking = request("host","act","stage",first.get("stage"),"type","confirm");
        assertEquals("discuss",speaking.get("phase"));
        rooms.stop();
        rooms = new RoomService(games,store,json,clock);
        assertEquals(speaking.get("floor"), request("host","recover").get("floor"));
        rooms.subscribe(code,"host",WINDOW,"");
        for (int turn = 0; turn < 5; turn++) {
            clock.advance(60_000);
            rooms.tick();
        }
        assertEquals("propose",request("host","recover").get("phase"));
    }

    @Test void failedWriteLeavesThePreviouslyCommittedViewIntact() {
        var first = create(false);
        rooms.subscribe(code,"host",WINDOW,"");
        request("host","act","stage",first.get("stage"),"type","chat","text","临时内容");
        var before = request("host","recover");
        var row = store.load().getFirst();
        assertFalse(new String(row.snapshot(), StandardCharsets.UTF_8).contains("临时内容"));
        // Simulate a lost revision race without introducing a test-only hook in the server.
        Room<?> stale = new Room<>();
        stale.code = code;
        stale.rev = row.rev();
        store.delete(stale);
        assertThrows(IllegalStateException.class, () -> request("host","act","stage",first.get("stage"),
                "type","ready","ready",true));
        assertEquals(before,request("host","recover"));
    }
}
