package io.boardgame.uno;

import io.boardgame.core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static io.boardgame.uno.Card.Color.*;
import static org.junit.jupiter.api.Assertions.*;

class UnoBotsTest extends UnoFixture {
    @Test void seesOnlyOwnCardsAndBreaksColorTiesInOrder() {
        position(4,"w4","b7","w","r2");
        var before = UnoBots.decide(UnoViews.personal(room,1,now),red);
        assertEquals(hand(1).getLast().id(),before.text("cardId"));
        var other = hand(2).set(0,s.draw.removeLast());
        s.draw.add(other);
        assertEquals(before,UnoBots.decide(UnoViews.personal(room,1,now),red));
        assertEquals(red,UnoBots.majority(hand(1)));
        position(2,"w","w4");
        assertEquals(red,UnoBots.majority(hand(1)));
        position(2,"w","w4","b8","g1","y1","y2","b7");
        assertEquals(yellow,UnoBots.majority(hand(1)));
        assertEquals(hand(1).getLast().id(),UnoBots.decide(UnoViews.personal(room,1,now),red).text("cardId"));
    }

    @ParameterizedTest @ValueSource(ints={2,3,4,5,6,7,8,9,10})
    void simulateOneHundredDealsPerSize(int size) {
        int peak=0, stalls=0;
        for (int i=0; i<100; i++) {
            int seed=size*1000+i;
            var module=new Uno(new Random(seed));
            lobby(size);
            room.players.forEach(p->p.bot=true);
            module.begin(room,START);
            conserved(room.state);
            for (int step=0; !room.finished(); step++) {
                assertTrue(step<3100,"No progress at seed "+seed);
                var state=room.state;
                assertNotEquals("unoWindow",room.phase);
                long time=module.deadline(room);
                if ("redealPending".equals(room.phase)) stalls++;
                else {
                    assertTrue(room.at(state.decisionSeat).bot);
                    assertTrue(time-room.since>=600 && time-room.since<=1200);
                    assertTrue(time<state.deadlineAt);
                }
                String stage=room.stage;
                module.tick(room,time-1);
                assertEquals(stage,room.stage);
                module.tick(room,time);
                assertNotEquals(stage,room.stage);
                peak=Math.max(peak,state.completedTurns);
                conserved(room.state);
            }
            assertEquals("end",room.phase,"seed "+seed);
            assertTrue(room.state.hands.get(room.state.winnerSeat).isEmpty());
            assertEquals(1,room.state.hands.values().stream().filter(List::isEmpty).count());
        }
        System.out.printf("SIMULATION seats=%d games=100 maxTurns=%d stalls=%d%n",size,peak,stalls);
        assertEquals(0,stalls);
    }
}
