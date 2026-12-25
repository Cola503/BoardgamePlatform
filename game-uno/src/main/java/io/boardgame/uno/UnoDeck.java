package io.boardgame.uno;

import java.util.*;
import static io.boardgame.uno.Card.Kind.*;

/** Both piles use the end of the list as their top. */
final class UnoDeck {
    private UnoDeck() {}

    static List<Card> pack() {
        var cards = new ArrayList<Card>(108);
        for (var color : Card.Color.values()) {
            cards.add(Card.create(number, color, 0));
            for (int copy = 0; copy < 2; copy++) {
                for (int i = 1; i <= 9; i++) cards.add(Card.create(number, color, i));
                for (var kind : List.of(skip, reverse, draw2)) cards.add(Card.create(kind, color, null));
            }
            cards.add(Card.create(wild, null, null));
            cards.add(Card.create(wild4, null, null));
        }
        return cards;
    }

    static int dealer(List<Integer> candidates, List<Card> pack, Random random) {
        while (candidates.size() > 1) {
            Collections.shuffle(pack, random);
            int high = -1;
            var tied = new ArrayList<Integer>();
            for (int i = 0; i < candidates.size(); i++) {
                Integer value = pack.get(i).value();
                int points = value == null ? 0 : value;
                if (points > high) {
                    high = points;
                    tied.clear();
                }
                if (points == high) tied.add(candidates.get(i));
            }
            candidates = tied;
        }
        return candidates.getFirst();
    }

    static void deal(UnoState s, int players, int dealer, List<Card> shuffled, Random random) {
        s.dealer = dealer;
        s.draw = new ArrayList<>(shuffled);
        for (int seat = 1; seat <= players; seat++) s.hands.put(seat, new ArrayList<>());
        int seat = dealer;
        for (int i = 0; i < players * 7; i++) {
            seat = s.next(seat);
            s.hands.get(seat).add(s.draw.removeLast());
        }
        while (s.draw.getLast().kind() == wild4) Collections.shuffle(s.draw, random);
        s.discard.add(s.draw.removeLast());
        s.activeColor = s.top().color();
    }

    /** Check availability before drawing, so an impossible penalty never draws partially. */
    static boolean take(UnoState s, int seat, int count, Random random) {
        if (s.draw.size() + s.discard.size() - 1 < count) return false;
        var hand = s.hands.get(seat);
        for (int i = 0; i < count; i++) {
            if (s.draw.isEmpty()) {
                Card top = s.discard.removeLast();
                s.draw.addAll(s.discard);
                s.discard.clear();
                s.discard.add(top);
                Collections.shuffle(s.draw, random);
            }
            hand.add(s.draw.removeLast());
        }
        return true;
    }
}
