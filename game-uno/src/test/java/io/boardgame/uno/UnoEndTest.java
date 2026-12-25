package io.boardgame.uno;

import io.boardgame.core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.util.*;
import static io.boardgame.uno.Card.Color.*;
import static org.junit.jupiter.api.Assertions.*;

class UnoEndTest extends UnoFixture {
    @Test void practiceRematchReplacesTheMatchAndRejectsTheOldAction() {
        position(2,"w");
        room.practice=true;
        room.at(2).bot=true;
        play(false);
        expect("end",null,blue,1,0,1);
        String oldStage=room.stage;
        String oldGame=room.gameId;
        action(1,"chat","text","本局聊天");
        action(1,"rematch");
        assertNotEquals(oldGame,room.gameId);
        assertTrue(room.messages.isEmpty());
        assertNull(room.state.winnerSeat);
        assertEquals(2,room.size);
        assertTrue(room.at(2).bot);
        assertThrows(Invalid.class,()->engine.act(room,room.at(1),
                new Input(Map.of("type","rematch","stage",oldStage)),p->true,now));
        conserved(room.state);
    }

    @Test void finalDrawTwoSettlesOnceAndHostAloneMayRestart() {
        position(4,"r+");
        for (int i:List.of(2,3,3,3,3,4,4)) hand(i).add(s.draw.removeLast());
        s.completedTurns = 499;
        play(false);
        expect("end",null,red,1,0,4,5,3);
        var stage = room.stage;
        assertEquals(1,s.winnerSeat);
        assertEquals(new UnoState.Penalty(2,2),s.lastPenalty);
        game.tick(room,now+30_000);
        assertEquals(stage,room.stage);
        assertThrows(Invalid.class,()->action(2,"draw"));
        assertThrows(Invalid.class,()->action(2,"rematch"));
        assertNull(game.revealedRole(room,1));
        action(1,"chat","text","再来");
        room.at(4).bot=true;
        engine.act(room,room.at(1),new Input(Map.of("type","rematch","stage",stage)),p->p.seat!=2,now);
        assertEquals(List.of(1,3,4),room.seats());
        assertEquals("lobby",room.phase);
        assertNull(room.gameId);
        assertTrue(room.messages.isEmpty());
        assertTrue(room.state.hands.isEmpty());
        assertTrue(room.at(4).ready);
        assertFalse(room.at(1).ready);
    }

    void leaveOneAvailable(int recyclable) {
        var top = s.discard.removeLast();
        while (s.discard.size()<recyclable) s.discard.add(s.draw.removeLast());
        s.discard.add(top);
        while (s.draw.size()>1) hand(2).add(s.draw.removeFirst());
    }

    @ParameterizedTest @ValueSource(strings={"draw2","catch","challenge4"})
    void otherImpossiblePenaltiesStopBeforeResumingAnyEffect(String effect) {
        position(2,effect.equals("draw2")?"r+":"w4","r3");
        if (effect.equals("draw2")) {
            while (!s.draw.isEmpty()) hand(2).add(s.draw.removeLast());
            play(true);
        } else {
            play(!effect.equals("catch"));
            while (!s.draw.isEmpty()) hand(2).add(s.draw.removeLast());
            action(2,effect);
        }
        assertEquals("redealPending",room.phase);
        assertEquals(0,s.completedTurns);
        assertNull(s.effect);
        assertNull(s.winnerSeat);
        assertEquals(1,hand(1).size());
        conserved(s);
    }

    @ParameterizedTest @CsvSource({"accept4,4","challenge4,6"})
    void lastFourRecyclesAndOnlyThenWins(String response, int count) {
        position(2,"w4");
        play(false);
        expect("respond4",2,blue,1,0,1);
        assertThrows(Invalid.class,()->action(1,"rematch"));
        leaveOneAvailable(count-1);
        int original = hand(2).size();
        var top = s.top();
        var first = s.draw.getFirst();
        action(2,response);
        expect("end",null,blue,1,0,original+count);
        assertEquals(first,hand(2).get(original));
        assertEquals(List.of(top),s.discard);
        assertEquals(1,s.winnerSeat);
        assertEquals(count,s.lastPenalty.count());
    }

    @Test void insufficientCardsRedealThenAbortWithoutWinner() {
        position(2,"w4");
        room.practice=true;
        room.at(2).bot=true;
        play(false);
        leaveOneAvailable(2);
        game.tick(room,s.deadlineAt);
        expect("redealPending",null,blue,1,0,104);
        assertEquals(START+20_000,s.deadlineAt);
        assertThrows(Invalid.class,()->action(1,"draw"));
        action(1,"chat","text","缺牌");
        expired();
        assertEquals("one",room.gameId);
        assertEquals(1,s.dealer);
        assertEquals(1,s.redeals);
        assertEquals(0,s.completedTurns);
        assertEquals(1,room.messages.size());
        // Construct a second stall in this same deal.
        s.completedTurns = 499;
        if ("openingColor".equals(room.phase)) game.tick(room,s.deadlineAt);
        game.tick(room,s.deadlineAt);
        assertEquals("aborted",room.phase);
        assertTrue(s.reason.contains("500"));
        assertNull(s.winnerSeat);
        assertNull(s.deadlineAt);
        assertThrows(Invalid.class,()->action(1,"play"));
        action(1,"rematch");
        assertNotEquals("one",room.gameId);
        assertEquals(0,room.state.redeals);
        assertEquals(0,room.state.completedTurns);
        assertTrue(room.messages.isEmpty());
        assertNull(room.state.reason);
    }

    @Test void stallWithNoRecyclableCardsOrInsufficientFinalSix() {
        position(2,"r5");
        while (!s.draw.isEmpty()) hand(2).add(s.draw.removeLast());
        action(1,"draw");
        expect("redealPending",null,red,1,1,106);
        position(2,"w4");
        play(false);
        leaveOneAvailable(4);
        action(2,"challenge4");
        expect("redealPending",null,blue,1,0,102);
        assertNull(s.winnerSeat);
    }

    @Test void fiveHundredCountsOnlyCompletedTurnsAndWaitsForAllResponses() {
        position(2,"w4","g3");
        s.completedTurns=499;
        play(false);
        action(1,"declare");
        assertEquals(499,s.completedTurns);
        action(2,"accept4");
        expect("redealPending",null,blue,1,1,5);
        assertEquals(500,s.completedTurns);
    }
}
