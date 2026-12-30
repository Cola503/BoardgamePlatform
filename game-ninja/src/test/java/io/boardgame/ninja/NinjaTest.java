package io.boardgame.ninja;

import io.boardgame.core.*;
import org.junit.jupiter.api.Test;
import java.util.*;

import static io.boardgame.ninja.NinjaState.*;
import static org.junit.jupiter.api.Assertions.*;

class NinjaTest {
    final Ninja game = new Ninja(new Random(714));
    final RoomEngine<NinjaState> engine = new RoomEngine<>(game);

    private Room<NinjaState> room(int size, boolean practice) {
        var r = engine.create("123456","1",new Input(Map.of("size",size,"name","玩家1","practice",practice)),0);
        if (!practice) {
            for (int i = 2; i <= size; i++)
                engine.join(r,""+i,new Input(Map.of("name","玩家"+i)),0);
            for (int id : r.seats()) act(r,id,"ready","ready",true);
            act(r,1,"start","unused",null);
        }
        return r;
    }

    private void act(Room<NinjaState> r,int id,String type,String key,Object value) {
        var cmd = new HashMap<String,Object>();
        cmd.put("type",type);
        cmd.put("stage",r.stage);
        if (value != null) cmd.put(key,value);
        engine.act(r,r.at(id),new Input(cmd),p -> true,r.since+1);
    }

    @Test void allSizesFollowSeatOrderAndProtectLocks() {
        for (int size = 4; size <= 11; size++) {
            var r = room(size,false);
            var s = r.state;
            assertEquals(size % 2,s.seats.values().stream().filter(p -> p.identity.rank()==0).count());
            assertEquals(size,s.seats.values().stream().map(p -> p.identity).distinct().count());
            var cards = new HashSet<Integer>();
            var passed = new HashMap<Integer,List<Integer>>();
            for (int n : r.seats()) {
                var p = s.seats.get(n);
                assertEquals(3,p.offer.size());
                cards.addAll(p.offer);
                passed.put(n%size+1,List.copyOf(p.offer.subList(1,3)));
                act(r,n,"pick","card",p.offer.getFirst());
                if (n < size) assertThrows(Invalid.class,() -> act(r,n,"pick","card",p.offer.getFirst()));
            }
            assertEquals(size*3,cards.size());
            assertTrue(cards.stream().allMatch(n -> n >= 1 && n <= 33));
            for (int n : r.seats()) {
                var p = s.seats.get(n);
                assertEquals(passed.get(n),p.offer);
                act(r,n,"pick","card",p.offer.getFirst());
            }
            assertEquals("lock",r.phase);
            assertEquals(size,s.discard.size());
            assertFalse(NinjaViews.table(r).containsKey("discard"));
            assertTrue(s.seats.values().stream().allMatch(p -> p.hand.size()==2 && p.offer.isEmpty()));
            assertFalse(engine.project(r,r.at(1),p->true,0).containsKey("self"));
            var before = NinjaViews.table(r);
            var view = NinjaViews.personal(r,2,r.since);
            act(r,1,"lock","cards",List.of());
            assertEquals(before,NinjaViews.table(r));
            assertEquals(view,NinjaViews.personal(r,2,r.since));
            assertThrows(Invalid.class,() -> act(r,1,"lock","cards",List.of()));
            assertThrows(Invalid.class,() -> act(r,2,"lock","cards",List.of(33)));
            act(r,1,"undo","unused",null);
            assertFalse(s.seats.get(1).done);
            assertEquals(before,NinjaViews.table(r));
        }
    }

    @Test void timeoutAtDeadlineReplacesOnlyMissingPicks() {
        var r = room(4,false);
        int first = r.state.seats.get(1).offer.getFirst();
        act(r,1,"pick","card",first);
        long until = r.state.until;
        game.tick(r,until-1);
        assertEquals(1,r.state.draft);
        assertThrows(Invalid.class,() -> game.move(r,r.at(2),Input.of("pick"),p->true,until));
        game.tick(r,until);
        assertEquals(2,r.state.draft);
        assertEquals(List.of(first),r.state.seats.get(1).hand);
        assertTrue(r.state.seats.get(1).intel.isEmpty());
        assertEquals(1,r.state.seats.get(2).intel.size());
        assertEquals(until+30000,r.state.until);
    }

    private Room<NinjaState> prepare(int step, int... hand) {
        var r = room(4,false);
        game.tick(r,r.state.until);
        game.tick(r,r.state.until);
        r.state.step = step;
        for (var p:r.state.seats.values()) { p.hand.clear(); p.intel.clear(); }
        for (int card:hand) r.state.seats.get(1).hand.add(card);
        return r;
    }

    private void lockAll(Room<NinjaState> r) {
        for (int n : r.seats()) {
            if (!r.state.seats.get(n).alive) continue;
            List<Integer> action = r.state.seats.get(n).hand.stream()
                    .filter(card -> NinjaCards.step(card) == r.state.step).toList();
            act(r,n,"lock","cards",action);
        }
    }

    private void move(Room<NinjaState> r, int id, String type, Map<String,Object> fields) {
        var cmd = new HashMap<>(fields);
        cmd.put("type",type);
        cmd.put("stage",r.stage);
        engine.act(r,r.at(id),new Input(cmd),p -> true,r.since+1);
    }

    @Test void twoCardsResolveInOrderAndInspectionsRemainPrivate() {
        var r = prepare(1,12,7);
        r.state.seats.get(3).hand.add(33);
        lockAll(r);
        var s = r.state;
        assertEquals(List.of(new Play(1,7),new Play(1,12)),s.queue);
        assertThrows(Invalid.class,() -> act(r,2,"target","target",3));
        assertThrows(Invalid.class,() -> act(r,1,"target","target",0));
        act(r,1,"target","target",2);
        act(r,1,"target","target",3);
        assertEquals(2,s.seats.get(1).intel.size());
        assertTrue(s.seats.get(1).intel.getFirst().contains("没有剩余手牌"));
        assertTrue(s.seats.get(1).intel.getLast().contains("手中有首脑"));
        assertFalse(NinjaViews.table(r).toString().contains("手中有首脑"));
        assertTrue(s.seats.get(2).intel.isEmpty());
    }

    @Test void hiddenSwapInvalidatesKnowledgeAndShinobiCanInspectSelf() {
        var r = prepare(2,13,25);
        var a = r.state.seats.get(1);
        var b = r.state.seats.get(2);
        var identity = b.identity;
        lockAll(r);
        assertThrows(Invalid.class,() -> move(r,1,"target",Map.of("target",1,"second",1)));
        move(r,1,"target",Map.of("target",1,"second",2));
        assertFalse(NinjaViews.table(r).containsKey("recipient"));
        act(r,1,"choose","accept",true);
        assertEquals(identity,a.identity);
        assertFalse(a.known || b.known);
        assertFalse(NinjaViews.personal(r,1,r.since).containsKey("identity"));
        lockAll(r);
        lockAll(r);
        act(r,1,"target","target",1);
        assertTrue(a.known);
        assertThrows(Invalid.class,() -> act(r,1,"choose","accept",true));
        game.tick(r,r.state.until);
        assertEquals("signal",r.phase);
    }

    @Test void attackGuardDeathAndSkippedAction() {
        for (int card : List.of(0,31,32)) {
            var r = prepare(3,19,33);
            var target = r.state.seats.get(2);
            target.hand.addAll(List.of(20,card == 0 ? 31 : card));
            lockAll(r);
            act(r,1,"target","target",2);
            assertEquals("respond",r.phase);
            assertThrows(Invalid.class,() -> act(r,3,"respond","card",31));
            act(r,2,"respond","card",card);
            if (card == 31) {
                assertFalse(r.state.seats.get(1).alive);
                assertTrue(target.hand.isEmpty());
                assertEquals("target",r.phase);
                assertTrue(NinjaViews.canAct(r,2));
            } else {
                if (card == 0) {
                    assertEquals("respond",r.phase);
                    assertThrows(Invalid.class,() -> act(r,2,"respond","card",31));
                    game.tick(r,r.state.until);
                } else assertEquals(List.of("殉道者"),target.reasons);
                assertFalse(target.alive);
                assertEquals("lock",r.phase);
                assertFalse(NinjaViews.canAct(r,2));
                act(r,2,"chat","text","我仍能发言");
                assertEquals(1,r.messages.size());
            }
        }
    }

    @Test void graveDiggerCanPlayNowOrSaveAndJudgeBypassesBothReactions() {
        for (boolean now:List.of(true,false)) {
            var r = prepare(2,14);
            var s = r.state;
            s.discard = new ArrayList<>(List.of(18,31));
            s.seats.get(2).hand.add(32);
            lockAll(r);
            assertEquals("grave",r.phase);
            assertFalse(NinjaViews.personal(r,2,r.since).containsKey("grave"));
            assertThrows(Invalid.class,() -> move(r,1,"grave",Map.of("card",31,"play",true)));
            assertThrows(Invalid.class,() -> move(r,1,"grave",Map.of("card",20,"play",false)));
            move(r,1,"grave",Map.of("card",now ? 18 : 31,"play",now));
            assertEquals(1,s.discard.size());
            if (now) {
                assertTrue(s.seats.get(1).revealed);
                act(r,1,"target","target",2);
                assertFalse(s.seats.get(2).alive);
                assertTrue(s.seats.get(2).rewards.isEmpty());
            } else assertTrue(s.seats.get(1).hand.contains(31));
            assertEquals(3,s.step);
        }
        var empty = prepare(2,14);
        empty.state.discard.clear();
        lockAll(empty);
        assertEquals(3,empty.state.step);
    }

    @Test void merchantExchangesAnyTokenAndThiefWaitsUntilRoundEnd() {
        var r = prepare(2,16,17);
        var s = r.state;
        var a = s.seats.get(1);
        var b = s.seats.get(2);
        a.tokens.addAll(List.of(2,4));
        b.tokens.addAll(List.of(2,4,3));
        lockAll(r);
        move(r,1,"target",Map.of("target",2,"peek",1));
        assertTrue(a.intel.getLast().contains("第 1 枚为 2 分"));
        assertFalse(NinjaViews.table(r).toString().contains("第 1 枚为"));
        assertThrows(Invalid.class,() -> move(r,1,"choose",Map.of("accept",true,"own",0,"other",1)));
        move(r,1,"choose",Map.of("accept",true,"own",1,"other",2));
        assertEquals(List.of(4,4),a.tokens);
        assertEquals(List.of(2,2,3),b.tokens);
        assertEquals(List.of(2),NinjaCards.targets(s));
        assertTrue(a.revealed);
        act(r,1,"target","target",2);
        assertTrue(a.score()>=10);
        assertEquals("lock",r.phase);
        lockAll(r);
        lockAll(r);
        game.tick(r,s.until);
        assertEquals("end",r.phase);
        assertEquals(List.of(1),s.winners);
        int score = a.score();
        game.tick(r,Long.MAX_VALUE);
        assertEquals(score,a.score());
        act(r,1,"rematch","unused",null);
        assertEquals("lobby",r.phase);
        assertTrue(r.state.seats.isEmpty());
    }

    @Test void mastermindOverridesRankOnlyWhenDeclaredAndAlive() {
        for (String mode : List.of("family","ronin","pass","dead","timeout")) {
            var r = prepare(4,33);
            var s = r.state;
            var holder = s.seats.get(1);
            holder.identity = mode.equals("ronin") ? new Identity("浪人",0) : new Identity("莲华",2);
            s.seats.get(2).identity = new Identity("仙鹤",1);
            s.seats.get(3).identity = new Identity("莲华",1);
            s.seats.get(3).alive = false;
            s.seats.get(4).identity = new Identity("仙鹤",2);
            holder.alive = !mode.equals("dead");
            lockAll(r);
            assertEquals("signal",r.phase);
            if (mode.equals("dead")) assertThrows(Invalid.class,()->act(r,1,"signal","accept",true));
            else if (!mode.equals("timeout")) act(r,1,"signal","accept",!mode.equals("pass"));
            assertFalse(NinjaViews.table(r).containsKey("signal"));
            assertEquals(10000,s.until-r.since);
            game.tick(r,s.until);
            if (mode.equals("ronin")) {
                assertEquals(34,s.bag.size());
                assertEquals(List.of("浪人存活"),holder.reasons);
            } else if (mode.equals("family")) {
                assertTrue(s.outcome.startsWith("莲华胜"));
                assertEquals(List.of("家族胜利"),s.seats.get(3).reasons);
            } else assertTrue(s.outcome.startsWith("仙鹤胜"));
        }
    }

    @Test void rankComparisonTiesAndFiniteBag() {
        var s = room(5,false).state;
        assertEquals(15,Collections.frequency(s.bag,2));
        assertEquals(12,Collections.frequency(s.bag,3));
        assertEquals(8,Collections.frequency(s.bag,4));
        int seat = 0;
        for (var identity : List.of(new Identity("莲华",1),new Identity("仙鹤",1),new Identity("莲华",2),
                new Identity("仙鹤",2),new Identity("浪人",0))) s.seats.get(++seat).identity = identity;
        s.seats.get(3).alive = false;
        s.seats.get(4).alive = false;
        s.seats.get(1).tokens.addAll(List.of(4,4));
        s.seats.get(2).tokens.addAll(List.of(4,4));
        s.bag = new ArrayList<>(List.of(3,3));
        NinjaScore.settle(s);
        assertTrue(s.outcome.contains("完全并列"));
        assertEquals(List.of(1,2),s.winners);
        assertEquals(11,s.seats.get(2).score());
        assertTrue(s.seats.get(5).rewards.isEmpty());
        var other = room(5,false).state;
        other.seats.values().stream().filter(p->p.identity.equals(new Identity("莲华",2))).findFirst().orElseThrow().alive=false;
        NinjaScore.settle(other);
        assertTrue(other.outcome.startsWith("仙鹤胜"));
        var none = room(5,false).state;
        none.seats.values().forEach(p->p.alive=p.identity.rank()==0);
        NinjaScore.settle(none);
        assertEquals(34,none.bag.size());
    }

    @Test void sevenSeatExampleExactlyAsInDesignPageEleven() {
        var r = room(7,false);
        var s = r.state;
        game.tick(r,s.until);
        game.tick(r,s.until);
        int[][] cards = {{8,28},{2,20},{6,15},{7,22},{5,25},{13,3},{23,30}};
        int[] ranks = {1,-2,0,3,-1,2,-3};
        for (int i=0;i<7;i++) {
            var p = s.seats.get(i+1);
            p.identity = new Identity(ranks[i]==0?"浪人":ranks[i]>0?"莲华":"仙鹤",Math.abs(ranks[i]));
            p.hand = new ArrayList<>(List.of(cards[i][0],cards[i][1]));
            p.intel.clear();
        }
        lockAll(r);
        act(r,2,"target","target",5);
        act(r,6,"target","target",7);
        act(r,5,"target","target",6);
        act(r,3,"target","target",2);
        lockAll(r);
        act(r,4,"target","target",1);
        act(r,1,"target","target",4);
        lockAll(r);
        move(r,6,"target",Map.of("target",1,"second",7));
        act(r,6,"choose","accept",true);
        assertTrue(s.seats.get(4).intel.getFirst().contains("莲华 1"));
        assertEquals("仙鹤 3",s.seats.get(1).identity.label());
        act(r,3,"target","target",4);
        act(r,3,"choose","accept",true);
        assertTrue(s.seats.get(4).revealed);
        for (int n:r.seats()) act(r,n,"lock","cards",n==2 ? List.of(20) : n==4 ? List.of(22) : List.of());
        act(r,2,"target","target",6);
        game.tick(r,s.until);
        act(r,4,"target","target",1);
        game.tick(r,s.until);
        lockAll(r);
        act(r,5,"target","target",7);
        act(r,5,"choose","accept",true);
        game.tick(r,s.until);
        assertEquals("signal",r.phase);
        game.tick(r,s.until);
        assertTrue(s.outcome.startsWith("仙鹤胜"));
        for (int id:r.seats()) {
            assertEquals(Set.of(2,3,4,5).contains(id),s.seats.get(id).alive);
            assertEquals(Set.of(1,2,3,5).contains(id),s.seats.get(id).rewards.size()==1);
        }
    }

    @Test void wholePracticeMatchesReachEndAndResetForEverySize() {
        for (int size=4; size<=11; size++) {
            var r = room(size,true);
            String gameId = r.gameId;
            for (int tick=0; tick<1600 && !r.finished(); tick++) {
                long now = game.deadline(r);
                game.tick(r,now);
                if (!r.finished()) assertTrue(game.deadline(r)>now);
                assertEquals(35,r.state.bag.size()+r.state.seats.values().stream().mapToInt(p->p.tokens.size()).sum());
            }
            assertEquals("end",r.phase);
            assertFalse(r.state.winners.isEmpty());
            act(r,1,"rematch","unused",null);
            assertNotEquals(gameId,r.gameId);
            assertEquals(1,r.state.round);
            assertTrue(r.state.seats.values().stream().allMatch(p -> p.score()==0));
        }
    }
}

