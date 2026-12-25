package io.boardgame.uno;

import io.boardgame.core.Input;
import java.util.*;
import static io.boardgame.uno.Card.Kind.*;

/** Strategies have no access to Room, evidence, other hands or either pile. */
final class UnoBots {
    private UnoBots() {}

    static Card.Color majority(List<Card> hand) {
        var counts = new EnumMap<Card.Color, Integer>(Card.Color.class);
        for (var card : hand) if (card.color() != null) counts.merge(card.color(), 1, Integer::sum);
        Card.Color best = Card.Color.red;
        for (var color : Card.Color.values()) {
            if (counts.getOrDefault(color, 0) > counts.getOrDefault(best, 0)) best = color;
        }
        return best;
    }

    static Input decide(UnoViews.Self self, Card.Color active) {
        var allowed = self.allowed();
        if (allowed.contains("chooseColor"))
            return new Input(Map.of("type", "chooseColor", "color", majority(self.hand()).name()));
        if (allowed.contains("accept4")) return Input.of("accept4");
        var chosen = self.hand().stream()
                .filter(c -> self.playableIds().contains(c.id()))
                .filter(c -> c.kind() != wild4 || !self.risky4())
                .min(Comparator.comparingInt(c -> priority(c, active)));
        if (chosen.isEmpty()) return Input.of(allowed.contains("pass") ? "pass" : "draw");
        var card = chosen.get();
        var fields = new HashMap<String, Object>();
        fields.put("type", "play");
        fields.put("cardId", card.id());
        fields.put("callUno", self.hand().size() == 2);
        // A wild card contributes no color to the count.
        if (card.color() == null) fields.put("color", majority(self.hand()).name());
        return new Input(fields);
    }

    private static int priority(Card card, Card.Color active) {
        if (card.kind() == wild4) return 3;
        if (card.kind() == wild) return 2;
        return card.color() == active ? 0 : 1;
    }
}
