package io.boardgame.uno;

import io.boardgame.core.Room;
import java.util.*;
import static io.boardgame.uno.Card.Kind.wild4;

/** Explicit allow lists for the wire format. No reflection over the private snapshot. */
final class UnoViews {
    private UnoViews() {}

    public record Self(List<Card> hand, String drawnId, List<String> allowed,
                       List<String> playableIds, boolean risky4) {}
    public record Pending(int actor, int target, Card.Color before, Card.Color chosen) {}

    static Map<String, Object> table(Room<UnoState> room) {
        var s = room.state;
        var out = new LinkedHashMap<String, Object>();
        if (s.hands.isEmpty()) return out;
        var counts = new TreeMap<Integer, Integer>();
        s.hands.forEach((seat, hand) -> counts.put(seat, hand.size()));
        out.put("dealer", s.dealer);
        out.put("direction", s.direction);
        out.put("turn", switch (room.phase) {
            case "turn", "afterDraw" -> s.decisionSeat;
            default -> null;
        });
        out.put("activeColor", s.activeColor);
        out.put("top", s.top().face());
        out.put("drawCount", s.draw.size());
        out.put("handCounts", counts);
        out.put("winnerSeat", s.winnerSeat);
        out.put("decisionSeat", s.decisionSeat);
        out.put("deadlineAt", s.deadlineAt);
        out.put("history", List.copyOf(s.history));
        out.put("reason", s.reason);
        var e = s.effect;
        out.put("pending", e == null ? null : new Pending(e.actor(), e.target(), e.before(), s.activeColor));
        out.put("lastPenalty", room.finished() ? s.lastPenalty : null);
        return out;
    }

    static Self personal(Room<UnoState> room, int seat, long now) {
        var s = room.state;
        var hand = List.copyOf(s.hands.get(seat));
        boolean mine = Objects.equals(s.decisionSeat, seat);
        boolean active = s.deadlineAt != null && now < s.deadlineAt;
        String drawn = mine ? s.drawnId : null;
        var playable = new ArrayList<String>();
        if (active && mine && ("turn".equals(room.phase) || "afterDraw".equals(room.phase))) {
            for (Card card : hand) {
                if ((drawn == null || drawn.equals(card.id())) && card.matches(s.top(), s.activeColor))
                    playable.add(card.id());
            }
        }
        List<String> actions = List.of();
        if (active && "unoWindow".equals(room.phase)) actions = List.of(mine ? "declare" : "catch");
        else if (active && mine) actions = switch (room.phase) {
            case "turn" -> playable.isEmpty() ? List.of("draw") : List.of("play", "draw");
            case "afterDraw" -> List.of("play", "pass");
            case "openingColor" -> List.of("chooseColor");
            case "respond4" -> List.of("accept4", "challenge4");
            default -> List.of();
        };
        boolean risk = hand.stream().anyMatch(c -> c.kind() == wild4 && playable.contains(c.id()))
                && hand.stream().anyMatch(c -> c.color() == s.activeColor);
        return new Self(hand, drawn, actions, List.copyOf(playable), risk);
    }
}
