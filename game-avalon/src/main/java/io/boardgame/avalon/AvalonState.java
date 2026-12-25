package io.boardgame.avalon;

import java.util.*;

/** Secret game data and public results are separate. Never serialize this whole object to players. */
public final class AvalonState {
    public AvalonRules.Config config;
    public int seconds = 60;
    public Map<Integer, Card> cards = new HashMap<>();
    public Integer leader;
    public Integer holder;
    public int quest = 1;
    public int denied;
    public List<Integer> team = List.of();
    public List<Result> results = new ArrayList<>();
    public List<Ballot> history = new ArrayList<>();
    public List<Inspection> inspections = new ArrayList<>();
    public Outcome outcome;

    // Only for the current stage. In mission, marks contain true for every submitted card.
    public Map<Integer, Boolean> marks = new HashMap<>();
    public int failures;
    public Floor floor;
    public Poll abort;
    public boolean reminded;

    public record Note(int seat, String side) {}
    public record Card(String role, List<Integer> hints, List<Note> notes) {}
    public record Poll(String id, long until, Set<Integer> votes) {}
    public record Clip(String text, double offset, double seconds) {}
    public record Floor(int seat, List<Integer> queue, int index, int duration, long until,
                        Clip clip, Long passAt) {
        public long deadline() { return passAt == null ? until : passAt; }
    }
    public record Inspection(int after, int from, int to) {}
    public record Result(int quest, int leader, List<Integer> team, boolean success, int round) {}
    public record Ballot(String mode, int round, int step, int quest, int attempt, int leader,
                         List<Integer> team, List<Integer> seats, Map<Integer, Boolean> votes,
                         int yes, int no, boolean pass) {}
    public record Outcome(String reason, Integer target, String winner) {}

    public String role(int seat) { return cards.get(seat).role(); }
    public boolean submitted(int seat) { return marks.containsKey(seat); }

    public List<Integer> available() {
        var left = new ArrayList<>(List.of(1, 2, 3, 4, 5));
        results.forEach(t -> left.remove(Integer.valueOf(t.quest())));
        if (!config.free()) return List.of(left.getFirst());
        // A 2:2 tie must leave a playable deciding quest.
        if (left.size() > 1 && results.stream().filter(t -> t.quest() <= 2 && t.success()).count() != 2)
            left.remove(Integer.valueOf(5));
        return left;
    }
}
