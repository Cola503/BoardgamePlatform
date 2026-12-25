package io.boardgame.uno;

import io.boardgame.core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static io.boardgame.uno.Card.Color.*;
import static org.junit.jupiter.api.Assertions.*;

class UnoDecisionTest extends UnoFixture {
    @Test void drawnFourWithColorIsRiskyAndCanBeChallenged() {
        position(4,"r3","g7");
        onTop("w4");
        action(1,"draw");
        var self = UnoViews.personal(room,1,now);
        assertTrue(self.risky4());
        assertEquals(List.of(s.drawnId),self.playableIds());
        assertEquals("pass",UnoBots.decide(self,red).text("type"));
        action(1,"play","cardId",s.drawnId,"callUno",false,"color","blue");
        expect("respond4",2,blue,1,2,1,1,1);
        action(2,"challenge4");
        expect("turn",2,blue,1,6,1,1,1);
    }

    @Test void wildTopUsesChosenColorAndCanKeepIt() {
        position(2,"w4","gs");
        s.discard.add(find(s.draw,"w"));
        s.activeColor = green;
        play(true);
        assertEquals(green,s.effect.before());
        action(2,"challenge4");
        expect("turn",2,blue,1,5,1);
        position(2,"w","r3");
        action(1,"play","cardId",hand(1).getFirst().id(),"color","red","callUno",true);
        expect("turn",2,red,1,1,1);
    }

    @ParameterizedTest @ValueSource(strings={"accept4","timeout"})
    void noDisclosureOnAccept(String response) {
        position(4,"w4","rr","b7");
        play(false);
        expect("respond4",2,blue,1,2,1,1,1);
        assertThrows(Invalid.class,()->action(3,"challenge4"));
        assertThrows(Invalid.class,()->action(1,"accept4"));
        assertThrows(Invalid.class,()->action(2,"draw"));
        assertThrows(Invalid.class,()->action(2,"challenge4","target",1));
        if (response.equals("timeout")) expired();
        else action(2,response);
        expect("turn",3,blue,1,2,5,1,1);
        assertTrue(s.history.stream().noneMatch(e->e.text().contains("质疑")||e.text().contains("反转")));
        assertNull(s.effect);
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void onlyOriginalColorDecidesChallenge(boolean guilty) {
        position(4,"w4",guilty?"rr":"b7","w");
        play(false);
        action(2,"challenge4");
        expect("turn",guilty?2:3,blue,1,guilty?6:2,guilty?1:7,1,1);
        assertThrows(Invalid.class,()->action(2,"accept4"));
    }

    @ParameterizedTest @CsvSource({"false,2","true,2","false,3","true,3"})
    void caughtBeforeChallengeFreezesEvidenceAndStartsNewClock(boolean guilty, int catcher) {
        position(4,"w4",guilty?"r3":"y7");
        onTop("r9");
        play(false);
        expect("unoWindow",1,blue,1,1,1,1,1);
        assertThrows(Invalid.class,()->action(2,"accept4"));
        assertThrows(Invalid.class,()->action(2,"declare"));
        assertThrows(Invalid.class,()->action(1,"catch"));
        assertThrows(Invalid.class,()->action(2,"catch","target",1));
        now += 2999;
        action(catcher,"catch");
        expect("respond4",2,blue,1,3,1,1,1);
        assertEquals(now+10_000,s.deadlineAt);
        assertEquals(0,s.completedTurns);
        assertTrue(hand(1).stream().anyMatch(c->c.color()==red));
        action(2,"challenge4");
        expect("turn",guilty?2:3,blue,1,guilty?7:3,guilty?1:7,1,1);
        assertEquals(2,s.history.stream().filter(e->e.text().contains("摸")).count());
        assertEquals(1,s.completedTurns);
    }

    @ParameterizedTest @ValueSource(strings={"declare","catch","timeout","call"})
    void twoPlayerMissedCallResolvedBeforeReverse(String choice) {
        position(2,"rr","r5");
        play(choice.equals("call"));
        if (!choice.equals("call")) {
            expect("unoWindow",1,red,1,1,1);
            assertEquals(now+3000,s.deadlineAt);
            var prior = room.stage;
            action(1,"chat","text","UNO");
            assertEquals(prior,room.stage);
            if (choice.equals("timeout")) expired();
            else action(choice.equals("declare")?1:2,choice);
            assertThrows(Invalid.class,()->engine.act(room,room.at(2),new Input(Map.of("type","catch",
                    "stage",prior)),p->true,now));
        }
        expect("turn",1,red,-1,choice.equals("catch")?3:1,1);
    }

    @ParameterizedTest @ValueSource(ints={-1,0,1})
    void deadlineIsExclusiveAndOnlyOneSideAdvances(int delta) {
        position(2,"w4","r3");
        play(true);
        var stage = room.stage;
        long deadline = s.deadlineAt;
        now = deadline+delta;
        if (delta<0) action(2,"challenge4");
        else {
            assertThrows(Invalid.class,()->action(2,"challenge4"));
            assertEquals(stage,room.stage);
            assertTrue(UnoViews.personal(room,2,now).allowed().isEmpty());
        }
        game.tick(room,now);
        game.tick(room,deadline+1);
        expect("turn",delta<0?2:1,blue,1,delta<0?5:1,delta<0?1:5);
        assertEquals(1,s.completedTurns);
        assertEquals(now+30_000,s.deadlineAt);
    }
}
