package io.boardgame.uno;

import io.boardgame.core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.util.*;
import static io.boardgame.uno.Card.Color.*;
import static io.boardgame.uno.Card.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class UnoRulesTest extends UnoFixture {
    @Test void packHasExactMultiplicities() {
        var pack = UnoDeck.pack();
        assertEquals(108,pack.stream().map(Card::id).distinct().count());
        for (var color : Card.Color.values()) {
            for (int i=0;i<10;i++) assertEquals(i==0 ? 1 : 2, count(pack,new Card.Face(number,color,i)));
            for (var kind : List.of(skip,reverse,draw2)) assertEquals(2,count(pack,new Card.Face(kind,color,null)));
        }
        for (var kind : List.of(wild,wild4)) assertEquals(4,count(pack,new Card.Face(kind,null,null)));
    }

    private long count(List<Card> cards, Card.Face face) {
        return cards.stream().filter(c->c.face().equals(face)).count();
    }

    @Test void dealerRedrawsOnlyTiedSeatsAndActionsCountAsZero() {
        // Collections.shuffle consumes nextInt from the last position downwards.
        var cards = new ArrayList<>(List.of(Card.create(number,red,7),Card.create(wild4,null,null),
                Card.create(number,blue,7),Card.create(reverse,green,null)));
        var rng = new Random() {
            int calls;
            @Override public int nextInt(int bound) {
                calls++;
                if (calls>6) fail("Unexpected extra draw");
                return calls==6 ? 0 : bound-1;
            }
        };
        assertEquals(3,UnoDeck.dealer(List.of(1,2,3,4),cards,rng));
        assertEquals(6,rng.calls);
    }

    void open(int players, String token) {
        lobby(players);
        var pack = UnoDeck.pack();
        var top = find(pack,token);
        pack.add(107-7*players,top);
        var first = pack.getLast();
        new UnoRules(room,random,now).deal(1,pack);
        assertEquals(first,hand(2).getFirst());
        assertEquals(1,s.dealer);
        conserved(s);
    }

    @ParameterizedTest @ValueSource(ints={2,4,10})
    void dealStartsOnLeftAndPreservesAllInstances(int size) {
        open(size,"r7");
        assertEquals(107-7*size,s.draw.size());
        assertTrue(s.hands.values().stream().allMatch(h->h.size()==7));
        assertEquals(2,s.decisionSeat);
        assertEquals(30_000,s.deadlineAt-now);
    }

    @ParameterizedTest
    @CsvSource({"rs,3,1,7","rr,1,-1,7","r+,3,1,9","r7,2,1,7"})
    void openingEffects(String top, int first, int direction, int count) {
        open(4,top);
        expect("turn",first,red,direction,7,count,7,7);
        open(2,top);
        expect("turn",top.equals("r7")?2:1,red,direction,7,count);
    }

    @Test void openingWildAndRedrawFour() {
        open(4,"w4");
        assertNotEquals(wild4,s.top().kind());
        open(4,"w");
        expect("openingColor",2,null,1,7,7,7,7);
        assertEquals(now+10_000,s.deadlineAt);
        assertThrows(Invalid.class,()->action(1,"chooseColor","color","red"));
        assertThrows(Invalid.class,()->action(2,"chooseColor","color","RED"));
        action(2,"chooseColor","color","blue");
        expect("turn",2,blue,1,7,7,7,7);
        open(2,"w");
        var color = UnoBots.majority(hand(2));
        expired();
        expect("turn",2,color,1,7,7);
    }

    @Test void openingRedrawContinuesUntilTheTopIsNotFour() {
        lobby(2);
        var pack = UnoDeck.pack();
        // Reserve the last 14 cards for the deal, then force three successive +4 flips.
        for (int i=0;i<3;i++) {
            var four = pack.stream().limit(91).filter(c->c.kind()==wild4).findFirst().orElseThrow();
            Collections.swap(pack,pack.indexOf(four),93-i);
        }
        var rng = new Random() {
            int shuffles;
            @Override public int nextInt(int bound) {
                if(bound==94) return 93-(++shuffles);
                return bound-1;
            }
        };
        new UnoRules(room,rng,now).deal(1,pack);
        assertEquals(3,rng.shuffles);
        assertNotEquals(wild4,s.top().kind());
        conserved(s);
    }

    @Test void allowedMatchesColorNumberOrSymbolButNotMismatchedKind() {
        position(4,"r3","b7","y6","gs","w","w4");
        var ids = UnoViews.personal(room,1,now).playableIds();
        assertEquals(List.of(0,1,4,5).stream().map(i->hand(1).get(i).id()).toList(),ids);
        for (var token : List.of("g+","gs","gr")) {
            var card = find(s.draw,token);
            assertTrue(card.matches(find(s.draw,"b"+token.charAt(1)),red));
            assertFalse(card.matches(s.top(),red));
        }
    }

    @Test void sameFaceDrawOnlyNewInstanceCanPlayOrPass() {
        position(4,"b7","y5");
        onTop("b7");
        String old = hand(1).getFirst().id();
        action(1,"draw");
        expect("afterDraw",1,red,1,3,1,1,1);
        assertEquals(10_000,s.deadlineAt-now);
        assertEquals(List.of(s.drawnId),UnoViews.personal(room,1,now).playableIds());
        assertNull(UnoViews.personal(room,2,now).drawnId());
        assertThrows(Invalid.class,()->action(1,"play","cardId",old,"callUno",false));
        assertThrows(Invalid.class,()->action(1,"draw"));
        action(1,"play","cardId",s.drawnId,"callUno",false);
        expect("turn",2,blue,1,2,1,1,1);
        assertEquals(old,hand(1).getFirst().id());
        assertNull(s.drawnId);
        assertEquals(1,s.completedTurns);
    }

    @Test void drawBranchesAndTimeouts() {
        for (String branch : List.of("pass","expire","turn","unplayable")) {
            position(2,"b7");
            onTop(branch.equals("unplayable")?"y6":"r3");
            if (branch.equals("turn")) expired();
            else {
                action(1,"draw");
                if (branch.equals("pass")) action(1,"pass");
                if (branch.equals("expire")) expired();
            }
            expect("turn",2,red,1,2,1);
            assertEquals(1,s.completedTurns);
        }
    }

    @ParameterizedTest @CsvSource({"rs,3,1,1","rr,4,-1,1","r+,3,1,3","r3,2,1,1","w,2,1,1"})
    void fourPlayersApplyEffectOnce(String card, int next, int direction, int second) {
        position(4,card,"y3","y4");
        play(false);
        expect("turn",next,card.equals("w")?blue:red,direction,2,second,1,1);
        if (second==3) assertThrows(Invalid.class,()->action(2,"draw"));
    }

    @ParameterizedTest @ValueSource(strings={"rs","rr","r+","w4"})
    void twoPlayersGetANewDecision(String card) {
        position(2,card,"r3");
        play(true);
        if (card.equals("w4")) action(2,"accept4");
        expect("turn",1,card.equals("w4")?blue:red,card.equals("rr")?-1:1,1,
                card.equals("r+")?3:card.equals("w4")?5:1);
    }

    @Test void invalidInputCannotMutateTable() {
        position(2,"r3","g1","w");
        var stage = room.stage;
        String color = hand(1).getFirst().id(), wildId = hand(1).getLast().id();
        assertThrows(Invalid.class,()->action(1,"play","cardId",color));
        assertThrows(Invalid.class,()->action(1,"play","cardId",color,"callUno","false"));
        assertThrows(Invalid.class,()->action(1,"play","cardId",color,"callUno",false,"color","red"));
        assertThrows(Invalid.class,()->play(true));
        assertThrows(Invalid.class,()->action(1,"play","cardId",wildId,"callUno",false));
        assertThrows(Invalid.class,()->action(1,"play","cardId",wildId,"callUno",false,"color","purple"));
        assertThrows(Invalid.class,()->action(1,"play","cardId",hand(2).getFirst().id(),"callUno",false));
        assertThrows(Invalid.class,()->action(1,"play","cardId",hand(1).get(1).id(),"callUno",false));
        assertThrows(Invalid.class,()->action(1,"draw","actor",2));
        assertThrows(Invalid.class,()->action(2,"draw"));
        assertThrows(Invalid.class,()->action(1,"pass"));
        assertEquals(stage,room.stage);
        expect("turn",1,red,1,3,1);
    }
}
