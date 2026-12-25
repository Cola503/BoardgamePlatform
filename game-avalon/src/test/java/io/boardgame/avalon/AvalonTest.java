package io.boardgame.avalon;

import io.boardgame.core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

import java.util.*;
import java.util.stream.IntStream;

import static io.boardgame.avalon.AvalonRules.*;
import static org.junit.jupiter.api.Assertions.*;

class AvalonTest {
    private final Avalon game = new Avalon();
    private final RoomEngine<AvalonState> engine = new RoomEngine<>(game);
    private Room<AvalonState> r;
    private long now = 1_000_000;

    private void lobby(int n) {
        r = engine.create("012345", "h", new Input(Map.of("name","房主","size",n)), now);
        for (int seat = 2; seat <= n; seat++)
            engine.join(r, "k" + seat, new Input(Map.of("name","骑士" + seat)), now);
    }

    private void act(int seat, String type, Object... data) {
        Map<String, Object> fields = new HashMap<>(Map.of("stage",r.stage,"type",type));
        for (int i = 0; i < data.length; i += 2) fields.put((String) data[i], data[i + 1]);
        engine.act(r, r.at(seat), new Input(fields), x -> true, now);
    }

    private void start() {
        r.players.forEach(p -> act(p.seat, "ready", "ready", true));
        act(1, "start");
        r.players.forEach(p -> act(p.seat, "confirm"));
    }

    private void table(int n) {
        lobby(n);
        start();
        turns();
    }

    private void turns() {
        while (r.state.floor != null) act(r.state.floor.seat(), "passMic");
    }

    private int seat(String role) {
        return r.seats().stream().filter(n -> r.state.role(n).equals(role)).findFirst().orElseThrow();
    }

    private Map<String, Object> view(int seat) {
        return engine.project(r, r.at(seat), x -> true, now);
    }

    private void propose(List<Integer> team, int quest) {
        act(r.state.leader, "propose", "team", team, "quest", quest);
        assertEquals("vote", r.phase);
    }

    private void vote(int yes) {
        r.players.forEach(p -> act(p.seat, "vote", "yes", p.seat <= yes));
        turns();
    }

    private void quest(int fails) { quest(fails, r.state.quest); }
    private void quest(int fails, int quest) {
        var team = new ArrayList<>(r.seats().stream().filter(n -> red(r.state.role(n))).limit(fails).toList());
        r.seats().stream().filter(n -> !team.contains(n)).forEach(team::add);
        var selected = team.subList(0, teamSize(r.size, quest));
        propose(selected, quest);
        vote(r.size);
        for (int i = 0; i < selected.size(); i++) act(selected.get(i), "mission", "success", i >= fails);
        turns();
    }

    @Test void privateHintsAreFilteredAndNeverInPublicSeatList() {
        table(10);
        assertEquals(List.of("assassin","morgana"), sees("merlin"));
        assertEquals(List.of("merlin","morgana"), sees("percival"));
        assertEquals(List.of("mordred","morgana"), sees("assassin"));
        assertEquals(List.of("assassin","morgana"), sees("mordred"));
        assertTrue(sees("oberon").isEmpty());
        assertTrue(sees("loyal").isEmpty());
        for (int i : r.seats()) {
            var v = view(i);
            assertTrue(Collections.disjoint(v.keySet(), Set.of("cards","role","marks","failures","notes","hints")));
            assertFalse(v.get("players").toString().contains("role="));
            assertFalse(v.get("players").toString().contains("key="));
        }
    }

    private List<String> sees(String role) {
        return game.identity(r, r.at(seat(role))).hints().stream().map(r.state::role).sorted().toList();
    }

    @Test void staleStageDuplicateVotesAndWrongActorAreRejected() {
        table(5);
        int leader = r.state.leader;
        int other = leader % 5 + 1;
        String stale = r.stage;
        for (var team : List.of(List.of(1), List.of(1,1), List.of(1,6), List.of(1,2.5)))
            assertThrows(Invalid.class, () -> act(leader,"propose","team",team,"quest",1));
        assertThrows(Invalid.class, () -> act(other,"propose","team",List.of(1,2),"quest",1));
        propose(List.of(1,2), 1);
        assertThrows(Invalid.class, () -> act(other, "vote","yes",true,"stage",stale));
        assertThrows(Invalid.class, () -> act(other, "vote","yes","true"));
        act(leader, "vote","yes",false);
        assertThrows(Invalid.class, () -> act(leader,"vote","yes",true));
        assertEquals(1, view(other).get("count"));
        assertTrue(r.state.history.isEmpty());
    }

    @Test void fiveTiesEndTheGame() {
        table(6);
        for (int i = 1; i <= 5; i++) {
            int old = r.state.leader;
            propose(List.of(1,2),1);
            vote(3);
            assertEquals(i, r.state.denied);
            if (i != 5) assertEquals(old % 6 + 1, r.state.leader);
        }
        assertEquals("denied", r.state.outcome.reason());
        assertEquals("红", r.state.outcome.winner());
    }

    @Test void missionCardsAreAnonymousAndRestrictedToTeamAndSide() {
        table(5);
        int blue = seat("merlin"), red = seat("assassin");
        propose(List.of(blue, red), 1);
        vote(5);
        assertThrows(Invalid.class, () -> act(blue, "mission","success",false));
        assertThrows(Invalid.class, () -> act(seat("loyal"), "mission","success",true));
        act(red, "mission","success",false);
        assertEquals(Map.of(red,true), r.state.marks);
        assertFalse(view(blue).containsKey("failures"));
        assertThrows(Invalid.class, () -> act(red, "mission", "success",true));
        act(blue, "mission","success",true);
        assertFalse(r.state.results.getFirst().success());
        assertTrue(r.state.marks.isEmpty());
        assertEquals(0,r.state.failures);
    }

    @ParameterizedTest @ValueSource(ints = {6,7,8,9,10})
    void fourthQuestThreshold(int n) {
        for (int failed : List.of(1,2)) {
            table(n);
            quest(0); quest(1); quest(0); quest(failed);
            boolean success = n >= 7 && failed == 1;
            assertEquals(success, r.state.results.get(3).success());
            assertEquals(success ? "assassin" : "propose", r.phase);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void assassinationAndRematch(boolean hit) {
        table(7);
        quest(0); quest(0); quest(0);
        int killer = seat("assassin"), merlin = seat("merlin");
        String old = r.gameId;
        assertEquals("assassin", r.phase);
        assertFalse(view(1).get("players").toString().contains("role="));
        for (int seat : r.seats()) assertEquals(red(r.state.role(seat)), view(seat).get("canTransmit"));
        assertThrows(Invalid.class, () -> act(merlin,"chat","text","禁言"));
        act(killer,"chat","text","讨论");
        assertTrue(r.messages.getFirst().finale());
        assertThrows(Invalid.class, () -> act(seat("morgana"),"strike","target",merlin));
        assertThrows(Invalid.class, () -> act(killer,"strike","target",killer));
        act(killer,"strike","target",hit ? merlin : seat("loyal"));
        assertEquals(hit ? "红" : "蓝", r.state.outcome.winner());
        assertTrue(view(1).get("players").toString().contains("role=merlin"));
        act(1,"rematch");
        assertEquals("lobby", r.phase);
        assertTrue(r.state.cards.isEmpty() && r.messages.isEmpty() && r.state.history.isEmpty());
        start();
        assertNotEquals(old, r.gameId);
        assertThrows(Invalid.class, () -> engine.identity(r, r.at(1), new Input(Map.of("gameId",old))));
    }

    // The seven-seat fixture in section 8 of the supplied technical design. Never expose fixed cards via HTTP.
    @ParameterizedTest @ValueSource(ints = {1,3})
    void sevenSeatAcceptanceScenario(int target) {
        lobby(7);
        r.state.config = new Config(true,true,false,false,false,false);
        r.gameId = UUID.randomUUID().toString();
        game.deal(r, List.of("merlin","morgana","loyal","percival","assassin","minion","loyal"), 7, now);
        assertEquals(Set.of(2,5,6), Set.copyOf(game.identity(r, r.at(1)).hints()));
        assertTrue(game.identity(r,r.at(3)).hints().isEmpty());
        assertEquals(Set.of(1,2), Set.copyOf(game.identity(r,r.at(4)).hints()));
        r.players.forEach(p -> act(p.seat,"confirm"));
        turns();
        quest(0); quest(1); quest(0);
        assertEquals(3, r.state.leader);
        propose(List.of(1,2,4,5),4);
        String rejectedStage = r.stage;
        for (int n : r.seats()) act(n, "vote","yes",Set.of(1,2,4).contains(n));
        turns();
        assertEquals(4, r.state.leader);
        assertEquals(1, r.state.denied);
        propose(List.of(1,2,4,7),4);
        assertThrows(Invalid.class, () -> act(6,"vote","yes",false,"stage",rejectedStage));
        for (int n : r.seats()) act(n,"vote","yes",Set.of(1,2,4,6).contains(n));
        var accepted = r.state.history.get(0);
        var rejected = r.state.history.get(1);
        assertEquals(3, rejected.yes());
        assertEquals(4, accepted.yes());
        assertEquals(List.of(6),r.seats().stream()
                .filter(n -> !accepted.votes().get(n).equals(rejected.votes().get(n))).toList());
        assertEquals(0, r.state.denied);
        assertThrows(Invalid.class, () -> act(6,"mission","success",true));
        assertThrows(Invalid.class, () -> act(1,"mission","success",false));
        String missionStage = r.stage;
        for (int n : List.of(1,2,4,7)) act(n,"mission","success",n != 2);
        assertThrows(Invalid.class, () -> act(7,"mission","success",true,"stage",missionStage));
        assertEquals(4, r.state.results.size());
        assertTrue(r.state.results.getLast().success());
        assertEquals("assassin",r.phase);
        act(5,"strike","target",target);
        assertEquals(target == 1 ? "红" : "蓝", r.state.outcome.winner());
    }

    @Test void ladyPassesWithoutRevealingInspectionResults() {
        lobby(7);
        r.state.config = new Config(true,true,true,false,true,false);
        start();
        turns();
        assertEquals((r.state.leader + 5) % 7 + 1, r.state.holder);
        quest(1);
        for (int failed : List.of(0,1,0)) {
            quest(failed);
            assertEquals("inspect", r.phase);
            int owner = r.state.holder;
            var targets = (List<?>) view(owner).get("targets");
            assertFalse(targets.contains(owner));
            for (var past : r.state.inspections) assertFalse(targets.contains(past.from()));
            assertThrows(Invalid.class, () -> act(owner,"inspect","target",owner));
            int next = (int) targets.getFirst();
            act(owner, "inspect", "target", next);
            assertEquals(next, r.state.holder);
            assertEquals(r.state.leader, r.state.floor.seat());
            assertEquals(1, game.identity(r, r.at(owner)).notes().size());
            assertTrue(game.identity(r, r.at(next)).notes().isEmpty());
            assertFalse(view(next).get("inspections").toString().contains("side="));
            turns();
        }
        quest(0);
        assertEquals("assassin", r.phase);
    }

    @Test void freeOrderAllowsDeciderAtTwoAll() {
        lobby(7);
        r.state.config = new Config(true,true,true,false,false,true);
        start(); turns();
        assertEquals(List.of(1,2,3,4), r.state.available());
        quest(1,1); quest(0,4); quest(0,3); quest(1,2);
        assertEquals(List.of(5), r.state.available());
        quest(1);
        assertEquals("fail", r.state.outcome.reason());
    }

    @Test void abortRequiresMajorityAndNeverRevealsCards() {
        table(5);
        assertThrows(Invalid.class, () -> act(1,"abort"));
        now += 60_000;
        act(1,"remind");
        assertThrows(Invalid.class, () -> act(2,"remind"));
        now += 120_000;
        act(1,"abort");
        String id = r.state.abort.id();
        assertThrows(Invalid.class, () -> act(1,"abort","pollId",id));
        act(2,"abort","pollId",id);
        assertEquals("propose",r.phase);
        act(3,"abort","pollId",id);
        assertEquals("aborted",r.phase);
        assertNull(r.gameId);
        assertTrue(r.state.cards.isEmpty());
        assertFalse(view(1).get("players").toString().contains("role="));
    }

    @Test void speechQueueHasStrictDeadlineAndSingleSpeaker() {
        lobby(5);
        act(2, "ready", "ready", true);
        assertThrows(Invalid.class, () -> act(2, "speech","seconds",60));
        for (Object invalid : List.of(0, 29, 31, 75, 301, 7.5, "60"))
            assertThrows(Invalid.class, () -> act(1,"speech","seconds",invalid));
        act(1,"speech","seconds",90);
        assertFalse(r.at(2).ready);
        start();
        int leader = r.state.leader;
        assertEquals(IntStream.range(0,5).map(i -> (leader - 1 + i) % 5 + 1).boxed().toList(), r.state.floor.queue());
        assertThrows(Invalid.class, () -> act(leader, "propose","team",List.of(1,2),"quest",1));
        assertThrows(Invalid.class, () -> act(leader, "chat","text","发言"));
        assertThrows(Invalid.class, () -> act(leader % 5 + 1, "passMic"));
        for (int i = 0; i < 5; i++) {
            var floor = r.state.floor;
            assertTrue(game.canTransmit(r,r.at(floor.seat()),now));
            assertEquals(90_000, floor.until() - now);
            String old = r.stage;
            game.tick(r, floor.until() - 1);
            assertEquals(old, r.stage);
            now = floor.until();
            assertFalse(game.canTransmit(r,r.at(floor.seat()),now));
            game.tick(r, now);
            assertNotEquals(old, r.stage);
        }
        assertEquals("propose",r.phase);
        assertNull(r.state.floor);
    }

    @ParameterizedTest @ValueSource(ints = {5,6,7,8,9,10})
    void botSimulationsFinishAcrossAllSettings(int size) {
        for (int i = 0; i < 100; i++) {
            var config = Map.of("percival",true,"morgana",true,"mordred",size >= 7,
                    "oberon",size == 10,"lady",(i & 1) != 0,"free",(i & 2) != 0);
            r = engine.create("123456","h",new Input(Map.of("name","房主","size",size,
                    "practice",true,"config",config)),now);
            r.at(1).bot = true;
            for (int j = 0; j < 350 && !r.finished(); j++) {
                long deadline = game.deadline(r);
                assertNotEquals(Long.MAX_VALUE, deadline);
                if (r.state.floor != null) {
                    assertNotNull(r.state.floor.clip());
                    assertTrue(deadline < r.state.floor.until());
                }
                game.tick(r, deadline);
            }
            assertEquals("end", r.phase);
            assertNotNull(r.state.outcome);
        }
    }
}
