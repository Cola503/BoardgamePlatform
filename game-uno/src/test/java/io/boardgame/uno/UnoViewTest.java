package io.boardgame.uno;

import io.boardgame.core.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static io.boardgame.uno.Card.Color.*;
import static org.junit.jupiter.api.Assertions.*;

class UnoViewTest extends UnoFixture {
    @Test void lobbyAndPracticeUseTheSameAdapter() {
        var adapter = new Uno();
        assertEquals(UnoState.class,adapter.stateType());
        assertTrue(adapter.settleOnResume());
        assertFalse(adapter.info().voice());
        assertTrue(adapter.dropOfflineOnRematch());
        var r=engine.create("000001","one",new Input(Map.of("size",2,"practice",false,"name","白露")),now);
        assertFalse(engine.projectActive(r,r.at(1),p->true,now).containsKey("self"));
        assertTrue(game.view(r,r.at(1),p->true,now).isEmpty());
        assertThrows(Invalid.class,()->engine.act(r,r.at(1),new Input(Map.of("stage",r.stage,"type","speech")),p->true,now));
        engine.act(r,r.at(1),new Input(Map.of("stage",r.stage,"type","config","size",10)),p->true,now);
        engine.act(r,r.at(1),new Input(Map.of("stage",r.stage,"type","fill")),p->true,now);
        assertEquals(10,r.players.stream().map(p->p.name).distinct().count());
        engine.act(r,r.at(1),new Input(Map.of("stage",r.stage,"type","ready","ready",true)),p->true,now);
        engine.act(r,r.at(1),new Input(Map.of("stage",r.stage,"type","kick","seat",10)),p->true,now);
        assertFalse(r.at(1).ready);
        assertThrows(Invalid.class,()->engine.create("012345","two",
                new Input(Map.of("name","二","size",2,"config",Map.of(),"practice",false)),now));
        var practice=engine.create("012345","two",new Input(Map.of("name","二","size",10,"practice",true)),now);
        assertNotNull(practice.gameId);
        assertThrows(Invalid.class,()->engine.identity(practice,practice.at(1),
                new Input(Map.of("gameId",practice.gameId))));
        conserved(practice.state);
    }

    @Test void publicAndActiveViewsHaveDistinctFieldsAndDoNotAliasTheHand() {
        position(4,"w4","r3","g6");
        var guest=room.at(2);
        var handshake=engine.project(room,room.at(1),p->true,now);
        assertFalse(handshake.containsKey("self"));
        assertEquals(1,handshake.get("turn"));
        assertEquals(s.draw.size(),handshake.get("drawCount"));
        assertEquals(s.top().face(),handshake.get("top"));
        var self=(UnoViews.Self)engine.projectActive(room,room.at(1),p->true,now).get("self");
        assertTrue(self.risky4());
        assertEquals(3,self.hand().size());
        assertThrows(UnsupportedOperationException.class,()->self.hand().clear());
        play(false);
        assertEquals(3,self.hand().size());
        var publicView=engine.project(room,guest,p->true,now);
        assertNull(publicView.get("turn"));
        assertEquals(new UnoViews.Pending(1,2,red,blue),publicView.get("pending"));
        assertEquals(Map.of(1,2,2,1,3,1,4,1),publicView.get("handCounts"));
        var target=(UnoViews.Self)game.privateView(room,guest,now);
        assertEquals(List.of("accept4","challenge4"),target.allowed());
        assertFalse(target.risky4());
        assertEquals(hand(2),target.hand());
        assertTrue(UnoViews.personal(room,3,now).allowed().isEmpty());
        assertNull(publicView.get("winnerSeat"));
        action(2,"accept4");
        assertNull(UnoViews.table(room).get("pending"));
        assertEquals(3,UnoViews.table(room).get("turn"));
    }

    @Test void activeAndPublicResultsShowOnlyFinalCountsAndPenalty() {
        position(2,"r+");
        play(false);
        var result=UnoViews.table(room);
        assertEquals(1,result.get("winnerSeat"));
        assertEquals(new UnoState.Penalty(2,2),result.get("lastPenalty"));
        assertEquals(Map.of(1,0,2,3),result.get("handCounts"));
        assertNull(result.get("turn"));
        assertNull(result.get("decisionSeat"));
        assertTrue(UnoViews.personal(room,1,now).allowed().isEmpty());
        assertThrows(Invalid.class,()->game.move(room,room.at(1),Input.of("draw"),p->true,now));
        game.tick(room,Long.MAX_VALUE);
        assertEquals(result,UnoViews.table(room));
    }

    @Test void afterDrawShowsTurnAndOnlyOnePlayableId() {
        position(2,"r3","b7");
        onTop("r4");
        action(1,"draw");
        assertEquals(1,UnoViews.table(room).get("turn"));
        var self=UnoViews.personal(room,1,now);
        assertEquals(List.of(self.drawnId()),self.playableIds());
        assertTrue(UnoViews.personal(room,1,s.deadlineAt).allowed().isEmpty());
        assertNull(UnoViews.personal(room,2,now).drawnId());
    }
}
