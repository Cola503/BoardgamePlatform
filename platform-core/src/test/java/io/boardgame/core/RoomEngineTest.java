package io.boardgame.core;

import org.junit.jupiter.api.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class RoomEngineTest {
    private final Game<Integer> module = new Game<>() {
        public Info info() { return new Info("test","测试",2,4,"","",false); }
        public Class<Integer> stateType() { return Integer.class; }
        public List<String> botNames() { return List.of("甲","乙","丙","丁"); }
        public Integer initial(int size, Input a) { return 0; }
        public void begin(Room<Integer> r, long now) { r.enter("playing",now); }
        public void move(Room<Integer> r, Player p, Input a, Predicate<Player> online, long now) {
            r.state=p.seat;
            r.enter("end",now);
        }
        public Object identity(Room<Integer> r, Player p) { return p.seat; }
        public String revealedRole(Room<Integer> r, int seat) { return "public"; }
        public Map<String,Object> view(Room<Integer> r, Player p, Predicate<Player> online, long now) {
            return Map.of("state",r.state,"code","cannot override");
        }
    };
    private final RoomEngine<Integer> engine=new RoomEngine<>(module);
    private final Room<Integer> room=engine.create("012345","a",new Input(Map.of("size",3,"name","甲")),1);
    private void act(int seat,String type,Object... extra) {
        Map<String,Object> data=new HashMap<>();
        data.put("type",type);
        data.put("stage",room.stage);
        for(int i=0;i<extra.length;i+=2)data.put((String)extra[i],extra[i+1]);
        engine.act(room,room.at(seat),new Input(data),p->true,2);
    }
    private Player join(String key,String name) {
        return engine.join(room,key,new Input(Map.of("name",name)),1);
    }

    @Test void defaultsOptOutOfSecretsTimersAndVoice() {
        var view=engine.projectActive(room,room.at(1),p->true,1);
        assertEquals("012345",view.get("code"));
        assertEquals(false,view.get("canTransmit"));
        assertFalse(view.containsKey("self"));
        assertEquals(1,module.snapshotVersion());
        assertEquals(Duration.ofMinutes(30),module.idleLimit());
        assertFalse(module.settleOnResume());
        assertEquals(Long.MAX_VALUE,module.deadline(room));
        module.tick(room,10);
        assertThrows(Invalid.class,()->act(1,"config","size",3));
        assertThrows(Invalid.class,()->act(1,"config","size",6));
        assertThrows(Invalid.class,()->act(1,"kick","seat",1));
        assertThrows(Invalid.class,()->act(1,"kick","seat",4));
        assertThrows(Invalid.class,()->engine.identity(room,room.at(1),Input.of("identity")));
    }

    @Test void changingRosterResetsReadinessAndTransfersHost() {
        act(1,"ready","ready",true);
        var second=join("b","Ｂob ");
        assertEquals("Bob",second.name);
        assertFalse(room.at(1).ready);
        assertSame(second,join("b","again"));
        assertThrows(Invalid.class,()->join("c","bob"));
        assertThrows(Invalid.class,()->act(2,"start"));
        act(1,"fill");
        assertTrue(room.at(3).ready);
        assertTrue(room.at(3).bot);
        assertThrows(Invalid.class,()->act(3,"leave"));
        assertThrows(Invalid.class,()->act(1,"config","size",2));
        assertThrows(Invalid.class,()->act(1,"start"));
        assertThrows(Invalid.class,()->join("d","D"));
        act(1,"ready","ready",true);
        act(1,"fill");
        assertTrue(room.at(1).ready);
        act(1,"kick","seat",2);
        assertEquals(2,join("c","C").seat);
        assertThrows(Invalid.class,()->engine.act(room,second,Input.of("ready"),p->true,2));
        act(1,"leave");
        assertEquals(2,room.host);
        act(2,"leave");
        assertEquals(0,room.host);
        assertEquals(0,room.humans());
    }

    @Test void stageAndGameIdServeDifferentPurposes() {
        join("b","B");
        act(1,"fill");
        act(1,"ready","ready",true);
        act(2,"ready","ready",true);
        assertEquals(false,engine.project(room,room.at(1),p->p.seat!=2,1).get("canStart"));
        String lobby=room.stage;
        act(1,"start");
        assertThrows(Invalid.class,()->join("c","C"));
        assertThrows(Invalid.class,()->engine.act(room,room.at(1),
                new Input(Map.of("type","chat","stage",lobby)),p->true,1));
        var byId=new Input(Map.of("gameId",room.gameId));
        var byStage=new Input(Map.of("stage",room.stage));
        assertEquals(2,engine.identity(room,room.at(2),byStage));
        act(2,"finish");
        assertThrows(Invalid.class,()->engine.identity(room,room.at(2),byStage));
        assertEquals(2,engine.identity(room,room.at(2),byId));
        assertEquals(2,engine.project(room,room.at(2),p->true,2).get("state"));
        assertThrows(Invalid.class,()->act(2,"rematch"));
        act(1,"rematch");
        assertNull(room.gameId);
        assertEquals(0,room.state);
        assertEquals("lobby",room.phase);
        assertFalse(room.at(2).ready);
        assertTrue(room.at(3).ready);
    }

    @Test void chatIsBoundedAndNeverMovesTheStage() {
        String stage=room.stage;
        for(int i=0;i<102;i++)act(1,"chat","text","msg"+i);
        assertEquals(100,room.messages.size());
        assertEquals("msg2",room.messages.getFirst().text());
        assertEquals(stage,room.stage);
        assertThrows(Invalid.class,()->act(1,"chat","text","x".repeat(301)));
        assertThrows(Invalid.class,()->act(1,"chat","text","  "));
    }

    @Test void strictFieldsAndNormalizedLabels() {
        var a=new Input(Map.of("name","  Ａlice　","config",Map.of("on",true),"team",List.of(3,1)));
        assertEquals("Alice",a.label("name",5));
        assertTrue(a.object("config").flag("on"));
        assertEquals(List.of(1,3),a.team(2,3));
        assertThrows(Invalid.class,()->a.team(3,3));
        assertThrows(Invalid.class,()->a.team(2,2));
        assertThrows(Invalid.class,()->a.object("name"));
        assertThrows(Invalid.class,()->a.label("name",4));
        assertThrows(Invalid.class,()->a.flag("name"));
        assertThrows(Invalid.class,()->a.number("name"));
        assertThrows(Invalid.class,()->a.text("config"));
        for(var seats:List.of(List.of(1,1),List.of("1",2),List.of(0,1)))
            assertThrows(Invalid.class,()->new Input(Map.of("team",seats)).team(2,3));
        for(String name:List.of("a\u200Bb","\u200D","a\nb",""))
            assertThrows(Invalid.class,()->new Input(Map.of("name",name)).label("name",12));
        assertEquals("😀",new Input(Map.of("name","😀")).label("name",1));
    }
}
