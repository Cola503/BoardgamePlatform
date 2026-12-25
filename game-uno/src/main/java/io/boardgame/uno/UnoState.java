package io.boardgame.uno;

import java.util.*;

/** Version 1 persistent state. Never return this object from a view or a logger. */
public final class UnoState {
    public int dealer;
    public int direction = 1;
    public int completedTurns;
    public int redeals;
    public Integer decisionSeat;
    public Integer winnerSeat;
    public Long deadlineAt;
    public Long botAt;
    public String drawnId;
    public String reason;
    public Card.Color activeColor;
    public Map<Integer, List<Card>> hands = new TreeMap<>();
    public List<Card> draw = new ArrayList<>();
    public List<Card> discard = new ArrayList<>();
    public List<Entry> history = new ArrayList<>();
    public Effect effect;
    public Penalty lastPenalty;

    // The actual card stays in discard. The actor's empty hand is only a provisional win.
    public record Effect(int actor, int target, Card.Color before, boolean hadColor) {}
    public record Penalty(int seat, int count) {}
    public record Entry(int seat, String text) {}

    Card top() { return discard.getLast(); }

    int next(int seat) {
        return Math.floorMod(seat - 1 + direction, hands.size()) + 1;
    }

    void record(int seat, String text) {
        history.add(new Entry(seat, text));
        if (history.size() > 50) history.removeFirst();
    }
}
