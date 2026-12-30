package io.boardgame.server;

import io.boardgame.core.*;
import io.boardgame.ninja.Ninja;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class NinjaRoomServiceTest {
    private final GameRegistry games = new GameRegistry(List.of(new Ninja()),"ninja",true);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private long now = 1_800_000_000_000L;
    private final Clock clock = new Clock() {
        public Instant instant() { return Instant.ofEpochMilli(now); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
    };
    private static final String WINDOW = "a".repeat(32);
    private SqliteRooms store;
    private RoomService rooms;
    private String code;

    @BeforeEach void openTable() throws Exception {
        store = new SqliteRooms(":memory:");
        rooms = new RoomService(games,store,mapper,clock);
        var state = (Map<?,?>)rooms.request("create","1",new Input(Map.of("size",4,"name","一号")));
        code = (String)state.get("code");
        for (int i=2; i<=4; i++) state = request(i,"join",Map.of("name","玩家"+i));
        for (int i=1; i<=4; i++) {
            connect(i);
            act(i,state,"ready",Map.of("ready",true));
        }
        act(1,state,"start",Map.of());
    }

    @AfterEach void closeTable() throws Exception {
        rooms.stop();
        store.close();
    }

    private void connect(int seat) { rooms.subscribe(code,""+seat,WINDOW,""); }
    private Map<?,?> request(int seat,String route,Map<String,Object> fields) {
        var input = new HashMap<>(fields);
        input.put("code",code);
        input.put("window",WINDOW);
        return (Map<?,?>)rooms.request(route,""+seat,new Input(input));
    }
    private Map<?,?> act(int seat,Map<?,?> state,String type,Map<String,Object> args) {
        var input = new HashMap<>(args);
        input.put("type",type);
        input.put("stage",state.get("stage"));
        return request(seat,"act",input);
    }
    private Map<?,?> state() { return request(1,"recover",Map.of()); }
    private void restart() {
        rooms.stop();
        rooms = new RoomService(games,store,mapper,clock);
    }

    @Test void emptyTableSettlesJustOneOverdueWindowAndExpiresAfterThirtyMinutes() {
        restart();
        now += 300_000;
        rooms.tick();
        assertEquals(1,state().get("draft"));
        connect(1);
        assertEquals(2,state().get("draft"));
        assertEquals(now+30_000,state().get("until"));
        assertFalse(state().containsKey("self"));
        var active = act(1,state(),"chat",Map.of("text","我回来了"));
        var self = (Map<?,?>) active.get("self");
        assertEquals(1,((List<?>)self.get("hand")).size());
        assertEquals(2,((List<?>)self.get("offer")).size());
        restart();
        now += 1_799_999;
        rooms.tick();
        assertNotNull(state());
        now++;
        rooms.tick();
        assertNull(state());
        assertTrue(store.load().isEmpty());
    }

    @Test void transferUsesLowestOnlineHumanAfterSixtySecondsWithoutRestartingRound() {
        var gameId = state().get("gameId");
        restart();
        connect(4);
        connect(2);
        now += 59_999;
        rooms.tick();
        assertEquals(1,state().get("host"));
        now++;
        rooms.tick();
        assertEquals(2,state().get("host"));
        connect(1);
        assertEquals(2,state().get("host"));
        assertEquals(gameId,state().get("gameId"));
        assertEquals(2,state().get("draft"));
    }

    @Test void restoreAtScoringDoesNotDrawTwiceAndRetainsSeatsAndMarkers() {
        for (int window=0;window<8;window++) {
            now = (long)state().get("until");
            rooms.tick();
        }
        var scored = state();
        assertEquals("score",scored.get("phase"));
        var first = act(1,scored,"chat",Map.of("text","第一轮"));
        var tokens = (List<?>)((Map<?,?>)first.get("self")).get("tokens");
        assertEquals(1,tokens.size());
        restart();
        connect(1);
        var restored = act(1,scored,"chat",Map.of("text","结算"));
        assertEquals(first.get("self"),restored.get("self"));
        assertEquals(first.get("seats"),restored.get("seats"));
        now += 8_000;
        rooms.tick();
        var next = act(1,state(),"chat",Map.of("text","第二轮"));
        assertEquals(2,next.get("round"));
        assertEquals(tokens,((Map<?,?>)next.get("self")).get("tokens"));
        assertEquals(List.of(),((Map<?,?>)next.get("self")).get("intel"));
        assertThrows(Invalid.class,()->act(1,scored,"continue",Map.of()));
    }
}
