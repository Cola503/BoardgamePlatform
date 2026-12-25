package io.boardgame.uno;

import io.boardgame.core.*;
import java.util.*;
import static io.boardgame.uno.Card.Color.*;
import static io.boardgame.uno.Card.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Tests build legal positions from a real pack. Tokens: r7, ys, gr, b+, w, w4. */
abstract class UnoFixture {
    static final long START = 1_000_000;
    long now = START;
    final Random random = new Random(41);
    final Uno game = new Uno(random);
    final RoomEngine<UnoState> engine = new RoomEngine<>(game);
    Room<UnoState> room;
    UnoState s;

    void lobby(int size) {
        now = START;
        room = engine.create("012345", "P1", new Input(Map.of("name","玩家1","size",size,"practice",false)), START);
        for (int seat = 2; seat <= size; seat++)
            engine.join(room, "P" + seat, new Input(Map.of("name","玩家" + seat)), START);
        room.gameId = "one";
        s = room.state;
    }

    void position(int size, String... cards) {
        lobby(size);
        s.dealer = size;
        s.draw = UnoDeck.pack();
        for (int n = 1; n <= size; n++) s.hands.put(n, new ArrayList<>());
        s.discard.add(find(s.draw, "r7"));
        for (String token : cards) hand(1).add(find(s.draw, token));
        for (int n = 2; n <= size; n++) hand(n).add(s.draw.removeFirst());
        s.activeColor = red;
        s.decisionSeat = 1;
        s.deadlineAt = START + 30_000;
        room.enter("turn", START);
        conserved(s);
    }

    static Card find(List<Card> cards, String token) {
        var kind = switch (token.charAt(token.length()-1)) {
            case 's' -> skip;
            case 'r' -> reverse;
            case '+' -> draw2;
            case 'w' -> wild;
            default -> token.equals("w4") ? wild4 : number;
        };
        var color = switch (token.charAt(0)) {
            case 'r' -> red;
            case 'g' -> green;
            case 'y' -> yellow;
            case 'b' -> blue;
            default -> null;
        };
        var card = cards.stream().filter(c -> c.kind()==kind && c.color()==color &&
                (kind!=number || c.value()==Character.digit(token.charAt(1),10))).findFirst().orElseThrow();
        cards.remove(card);
        return card;
    }

    List<Card> hand(int seat) { return s.hands.get(seat); }

    void onTop(String token) { s.draw.add(find(s.draw,token)); }

    void action(int seat, String type, Object... args) {
        var fields = new HashMap<String,Object>();
        fields.put("stage",room.stage);
        fields.put("type",type);
        for (int i=0; i<args.length; i+=2) fields.put((String)args[i],args[i+1]);
        String previous = room.stage;
        engine.act(room,room.at(seat),new Input(fields), p->true,now);
        if (!type.equals("chat")) assertNotEquals(previous,room.stage);
        conserved(room.state);
    }

    void play(boolean call) {
        var card = hand(1).getFirst();
        if (card.color()==null) action(1,"play","cardId",card.id(),"callUno",call,"color","blue");
        else action(1,"play","cardId",card.id(),"callUno",call);
    }

    void expired() {
        now = game.deadline(room);
        String stage = room.stage;
        game.tick(room,now);
        s = room.state;
        assertNotEquals(stage,room.stage);
        conserved(s);
    }

    void expect(String phase, Integer seat, Card.Color color, int direction, Integer... counts) {
        assertEquals(phase,room.phase);
        assertEquals(seat,s.decisionSeat);
        assertEquals(color,s.activeColor);
        assertEquals(direction,s.direction);
        assertEquals(List.of(counts),s.hands.values().stream().map(List::size).toList());
        if (!room.finished()) assertNull(s.winnerSeat);
        if (room.finished()) {
            assertNull(s.deadlineAt);
            assertNull(s.effect);
            assertEquals(Long.MAX_VALUE,game.deadline(room));
        }
        conserved(s);
    }

    static void conserved(UnoState state) {
        Set<String> ids = new HashSet<>();
        var groups = new ArrayList<>(state.hands.values());
        groups.add(state.draw);
        groups.add(state.discard);
        for (var group : groups) for (Card c : group) assertTrue(ids.add(c.id()),"duplicate card");
        assertEquals(108,ids.size());
        assertTrue(state.history.size()<=50);
    }
}
