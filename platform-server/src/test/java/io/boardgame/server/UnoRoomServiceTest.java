package io.boardgame.server;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.boardgame.avalon.Avalon;
import io.boardgame.core.*;
import io.boardgame.uno.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class UnoRoomServiceTest {
    private static final String CODE = "012345", WINDOW = "a".repeat(32);
    private static final long NOW = 1_800_000_000_000L;
    private final JsonMapper json = JsonMapper.builder().build();
    private final GameRegistry games = new GameRegistry(List.of(new Avalon(),new Uno()),"avalon",true);
    private final SqliteRooms store = new SqliteRooms(":memory:");
    private RoomService rooms;
    private long now = NOW;
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    };

    UnoRoomServiceTest() throws Exception {}
    @AfterEach void close() throws Exception { store.close(); }

    private Input input(Object... pairs) {
        var fields=new LinkedHashMap<String,Object>();
        for (int i=0;i<pairs.length;i+=2) fields.put((String)pairs[i],pairs[i+1]);
        return new Input(fields);
    }

    private Map<?,?> request(int seat, String route, Object... pairs) {
        var fields=new HashMap<String,Object>(input(pairs).fields());
        fields.put("code",CODE);
        fields.put("window",WINDOW);
        return (Map<?,?>)rooms.request(route,"k"+seat,new Input(fields));
    }

    private void startService() { rooms=new RoomService(games,store,json,clock); }
    private EventStream connect(int n) { return rooms.subscribe(CODE,"k"+n,WINDOW,""); }
    private Map<?,?> recover() { return request(1,"recover"); }
    private Map<?,?> act(int seat, String type, Object stage) {
        return request(seat,"act","type",type,"stage",stage);
    }

    // Rebuild a deterministic, versioned snapshot from a shuffled, complete pack.
    private Room<UnoState> fixture(String phase) {
        var engine=new RoomEngine<>(new Uno());
        var room=engine.create(CODE,"k1",input("name","房主","practice",true,"size",4),NOW);
        var s=room.state;
        var pile = new ArrayList<>(s.draw);
        pile.addAll(s.discard);
        s.hands.values().forEach(pile::addAll);
        for (Player p:room.players) {
            p.key="k"+p.seat;
            p.bot=false;
            s.hands.put(p.seat,new ArrayList<>());
        }
        var top = pile.stream().filter(c->c.kind()==Card.Kind.wild4).findFirst().orElseThrow();
        pile.remove(top);
        s.draw=pile;
        s.discard=new ArrayList<>(List.of(top));
        int[] counts = phase.equals("end") ? new int[]{0,4,5,3} : new int[]{1,2,5,3};
        for(int seat=1;seat<=4;seat++) for(int n=0;n<counts[seat-1];n++)
            s.hands.get(seat).add(pile.removeLast());
        s.history.clear();
        s.direction=1;
        s.activeColor=Card.Color.blue;
        s.lastPenalty=null;
        s.botAt=null;
        s.completedTurns=41;
        s.deadlineAt=NOW+10_000;
        s.decisionSeat=1;
        switch(phase) {
            case "afterDraw" -> {
                var c=pile.stream().filter(x->x.color()==Card.Color.blue).findFirst().orElseThrow();
                pile.remove(c);
                s.hands.get(1).add(c);
                s.drawnId=c.id();
            }
            case "respond4","unoWindow" -> {
                s.effect=new UnoState.Effect(1,2,Card.Color.red,true);
                if (phase.equals("respond4")) s.decisionSeat=2;
                else s.deadlineAt=NOW+3000;
            }
            case "end" -> {
                s.deadlineAt=null;
                s.decisionSeat=null;
                s.winnerSeat=1;
            }
            case "turn" -> s.deadlineAt=NOW+30_000;
            default -> fail();
        }
        room.enter(phase,NOW);
        room.rev=1;
        room.practice=false;
        return room;
    }

    private Room<UnoState> load(String phase) {
        var room=fixture(phase);
        store.save(room,1,null,json.writeValueAsBytes(room));
        startService();
        return room;
    }

    @Test void catalogCreationGateAndDuplicateIds() {
        assertThrows(IllegalStateException.class,()->new GameRegistry(List.of(new Uno(),new Uno()),"uno",true));
        var closed=new GameRegistry(List.of(new Uno(),new Avalon()),"avalon",false);
        assertEquals(List.of("avalon"),closed.catalog().stream().map(Game.Info::id).toList());
        assertEquals("uno",closed.get("uno").game().info().id());
        assertThrows(Invalid.class,()->closed.forCreation("uno"));
        assertEquals("avalon",closed.forCreation(null).game().info().id());
        assertThrows(Invalid.class,()->closed.forCreation("missing"));
        assertEquals(1,games.get("uno").game().snapshotVersion());
    }

    @Test void versionAndRevisionMismatchStopStartup() {
        Room<?> room=fixture("turn");
        store.save(room,99,null,json.writeValueAsBytes(room));
        assertThrows(IllegalStateException.class,this::startService);
        store.delete(room);
        byte[] snapshot=json.writeValueAsBytes(room);
        room.code="012346";
        store.save(room,1,null,snapshot);
        assertThrows(IllegalStateException.class,this::startService);
        store.delete(room);
        store.save(room,1,null,new byte[]{42});
        assertThrows(IllegalStateException.class,this::startService);
    }

    @Test void creationBoundariesAndResizing() {
        var engine = new RoomEngine<>(new Uno());
        for(Object size:List.of(1,11,3.5,"2",false))
            assertThrows(Invalid.class,()->engine.create(CODE,"k1",input("name","a","size",size,"practice",false),now));
        for(Input bad:List.of(input("size",2,"name","a"),input("size",2,"name","a","practice",1),
                input("size",2,"name","a","practice",true,"config",Map.of())))
            assertThrows(Invalid.class,()->engine.create(CODE,"k1",bad,now));
        var r=engine.create(CODE,"k1",input("name","白露","size",2,"practice",false),now);
        engine.join(r,"k2",input("name","K"),now);
        engine.act(r,r.at(1),input("type","ready","ready",true,"stage",r.stage),p->true,now);
        engine.act(r,r.at(1),input("type","config","size",10,"stage",r.stage),p->true,now);
        assertFalse(r.at(1).ready);
        engine.act(r,r.at(1),input("type","fill","stage",r.stage),p->true,now);
        assertEquals(10,r.players.stream().map(p->p.name).distinct().count());
        assertTrue(r.players.stream().filter(p->p.bot).allMatch(p->p.ready));
        for (Input bad:List.of(input("type","config","size",5,"stage",r.stage),
                input("type","config","size",10,"stage",r.stage,"config",Map.of()),
                input("type","speech","stage",r.stage), input("type","start","stage",r.stage)))
            assertThrows(Invalid.class,()->engine.act(r,r.at(1),bad,p->true,now));
        assertEquals(10,r.size);
    }

    @ParameterizedTest @ValueSource(strings={"afterDraw","unoWindow","respond4","end"})
    void restartDoesNotExposePrivateFieldsOrChangeDecisions(String phase) {
        var before=load(phase);
        connect(1);
        var active=request(1,"act","type","chat","text","不存档","stage",before.stage);
        assertTrue(active.containsKey("self"));
        rooms.stop();
        now+=phase.equals("end")?30_000:phase.equals("afterDraw")?7000:900;
        startService();
        var saved=recover();
        for (String k:List.of("gameId","phase","stage","decisionSeat","deadlineAt","top","winnerSeat","handCounts","pending"))
            assertEquals(active.get(k),saved.get(k),k);
        assertEquals(List.of(),saved.get("messages"));
        for (var v:List.of(saved,request(1,"join","name","重复入座"))) {
            var raw=json.writeValueAsString(v);
            for(String key:List.of("self","hands","drawnId","hadColor","effect","botAt","completedTurns"))
                assertFalse(raw.contains("\""+key+"\""));
            assertFalse(raw.contains(before.state.discard.getLast().id()));
        }
        connect(1);
        connect(2);
        if (phase.equals("afterDraw")) {
            var frame=request(1,"act","type","chat","text","重连","stage",before.stage);
            var self=json.valueToTree(frame.get("self"));
            assertEquals(before.state.drawnId,self.get("drawnId").asString());
            assertEquals(3000,(Long)frame.get("deadlineAt")-now);
            now+=3000;
            rooms.tick();
            assertEquals(2,recover().get("turn"));
            assertEquals(Map.of(1,2,2,2,3,5,4,3),recover().get("handCounts"));
            assertThrows(Invalid.class,()->request(1,"act","type","play","cardId",before.state.drawnId,
                    "callUno",true,"stage",before.stage));
            assertThrows(Invalid.class,()->act(1,"pass",before.stage));
        } else if (phase.equals("end")) {
            rooms.tick();
            assertEquals(1,recover().get("winnerSeat"));
            assertEquals(Map.of(1,0,2,4,3,5,4,3),recover().get("handCounts"));
        } else {
            if (phase.equals("unoWindow")) act(1,"declare",before.stage);
            var result=act(2,"challenge4",recover().get("stage"));
            assertEquals(2,result.get("turn"));
            assertEquals(5,((Map<?,?>)result.get("handCounts")).get(1));
        }
    }

    @Test void idleResumeAdvancesOnceAndExpiryCannotBeBypassedByRacingScheduler() {
        load("respond4");
        now+=1_799_999;
        rooms.tick();
        assertEquals("respond4",recover().get("phase"));
        connect(2);
        rooms.tick();
        assertEquals(3,recover().get("turn"));
        assertEquals(Map.of(1,1,2,6,3,5,4,3),recover().get("handCounts"));
        assertEquals(2L,recover().get("rev"));
        assertEquals(now+30_000,recover().get("deadlineAt"));
        rooms.stop();
        now+=1_800_000;
        assertNull(recover());
        assertFalse(connect(2).active());
        assertTrue(store.load().isEmpty());
    }

    @ParameterizedTest @ValueSource(strings = {"tick", "stop", "late", "rejoin"})
    void disconnectDuringWriteFailureKeepsTheOriginalExpiry(String recovery) {
        var room = load("turn");
        var stream = connect(1);
        store.delete(room);
        long cutoff = now + Duration.ofMinutes(30).toMillis();
        stream.end(null, "");
        stream.writeTo(new ByteArrayOutputStream(), new MockHttpServletResponse());
        now += 1_000;
        rooms.tick(); // The expiry write still fails. No active player, no new game decision.
        assertEquals(1L, recover().get("rev"));
        store.save(room, 1, null, json.writeValueAsBytes(room));
        if (recovery.equals("rejoin")) {
            assertTrue(connect(1).active());
            rooms.tick();
            assertNull(store.load().getFirst().expiresAt());
            assertEquals(1L, recover().get("rev"));
            return;
        }
        if (!recovery.equals("late")) {
            if (recovery.equals("tick")) rooms.tick();
            else rooms.stop();
            assertEquals(cutoff, store.load().getFirst().expiresAt());
            startService();
        }
        now = cutoff - 1;
        assertEquals(room.stage, recover().get("stage"));
        now = cutoff;
        assertNull(recover());
        assertTrue(store.load().isEmpty());
    }

    @ParameterizedTest @ValueSource(strings={"respond4","unoWindow","turn","afterDraw"})
    void concurrentCommandsCommitExactlyOnce(String phase) throws Exception {
        var r=load(phase);
        for(int i=1;i<=4;i++) connect(i);
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var futures=IntStream.range(0,2).mapToObj(i->pool.submit(()->{
                gate.await();
                try {
                    switch (phase) {
                        case "respond4" -> act(2,i==0?"accept4":"challenge4",r.stage);
                        case "unoWindow" -> act(i+2,"catch",r.stage);
                        case "turn" -> act(1,"draw",r.stage);
                        case "afterDraw" -> request(1,"act","type","play","cardId",r.state.drawnId,
                                "callUno",true,"stage",r.stage);
                    }
                    return 1;
                } catch (Invalid ignored) { return 0; }
            })).toList();
            gate.countDown();
            assertEquals(1,futures.getFirst().get()+futures.getLast().get());
        }
        assertEquals(2L,recover().get("rev"));
        assertNotEquals(r.stage,recover().get("stage"));
        assertEquals(2L,store.load().getFirst().rev());
    }

    @Test void repeatedStorageFailuresAreLoggedOncePerThirtySecondsWithoutPayloads() {
        var logger = (Logger) LoggerFactory.getLogger(LiveRoom.class);
        var capture = new ListAppender<ILoggingEvent>();
        capture.start();
        logger.addAppender(capture);
        try {
            var room = load("respond4");
            connect(2);
            store.delete(room);
            capture.list.clear();
            now = room.state.deadlineAt;
            // Simulate the repeating scheduler and a failing conditional write.
            rooms.tick();
            now += 29_999;
            rooms.tick();
            assertEquals(1, capture.list.size());
            now++;
            rooms.tick();
            assertEquals(2, capture.list.size());
            for (var event : capture.list) {
                assertEquals("ERROR", event.getLevel().toString());
                String message = event.getFormattedMessage();
                assertTrue(message.contains("room.failed operation=snapshot.save"));
                assertTrue(message.contains("game=uno phase=turn rev=2"));
                assertFalse(message.contains(WINDOW));
                assertFalse(message.contains(room.stage));
                assertFalse(message.contains(room.state.hands.get(2).getFirst().id()));
                assertNull(event.getThrowableProxy());
            }
            assertEquals(1L, recover().get("rev"));
        } finally {
            logger.detachAppender(capture);
            capture.stop();
        }
    }

    @Test void failedCommitLeavesEvidenceAndRevisionUntouched() {
        var r=load("respond4");
        var stream=connect(2);
        var before=recover();
        store.delete(r);
        assertThrows(IllegalStateException.class,()->act(2,"challenge4",r.stage));
        assertEquals(before,recover());
        store.save(r,1,null,json.writeValueAsBytes(r));
        assertEquals(2L,act(2,"challenge4",r.stage).get("rev"));
        request(2,"act","type","chat","text","结束标记","stage",recover().get("stage"));
        // Drain through a marker after the retry. The rejected draft must have emitted no frame.
        var out=new ByteArrayOutputStream();
        stream.writeTo(out,new MockHttpServletResponse() {
            @Override public void flushBuffer() {
                String raw=out.toString(StandardCharsets.UTF_8);
                if (raw.contains("结束标记") && stream.active()) stream.end("gone","{}");
            }
        });
        var frames=out.toString(StandardCharsets.UTF_8).lines().filter(line->line.startsWith("data: {\"")).toList();
        assertEquals(3,frames.size());
        assertTrue(frames.getFirst().contains("\"rev\":1"));
        assertTrue(frames.get(1).contains("\"rev\":2"));
        assertTrue(frames.getLast().contains("\"rev\":3"));
    }
}
