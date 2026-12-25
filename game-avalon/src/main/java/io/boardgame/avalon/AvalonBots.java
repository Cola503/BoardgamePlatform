package io.boardgame.avalon;

import io.boardgame.core.Input;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.IntUnaryOperator;

import static io.boardgame.avalon.AvalonRules.*;
import static io.boardgame.avalon.AvalonState.*;

/** The bot receives only public information and its own card and targets. */
record AvalonBots(SecureRandom random) {
    private int pick(List<Integer> list) { return list.get(random.nextInt(list.size())); }

    Input choose(String phase, int size, int me, Card own, int leader, int denied, int quest,
                 List<Integer> team, List<Result> results, List<Ballot> history,
                 List<Integer> choices, List<Integer> targets) {
        boolean red = red(own.role());
        IntUnaryOperator trust = seat -> {
            if (seat == me) return 20;
            if (own.hints().contains(seat)) {
                if (own.role().equals("merlin")) return -15;
                if (red) return 4;
            }
            for (var note : own.notes())
                if (note.seat() == seat) return note.side().equals("红") == red ? 9 : -10;
            return results.stream().filter(t -> t.team().contains(seat)).mapToInt(t -> t.success() ? 1 : -2).sum();
        };
        return switch (phase) {
            case "reveal" -> Input.of("confirm");
            case "propose" -> {
                int selected = pick(choices);
                var seats = new ArrayList<Integer>();
                int[] scores = new int[size + 1];
                for (int seat = 1; seat <= size; seat++) {
                    seats.add(seat);
                    scores[seat] = trust.applyAsInt(seat) + random.nextInt(5);
                }
                Collections.shuffle(seats, random);
                seats.sort(Comparator.comparingInt(n -> -scores[n]));
                yield new Input(Map.of("type", "propose", "quest", selected,
                        "team", seats.subList(0, teamSize(size, selected))));
            }
            case "vote" -> {
                boolean ally = team.contains(me) || team.stream().anyMatch(own.hints()::contains);
                int lowest = team.stream().mapToInt(trust::applyAsInt).min().orElse(0);
                int chance = red ? (ally ? 90 : 26) : denied >= 4 ? 98 : lowest < -4 ? 10
                        : lowest < 0 ? 43 : team.contains(me) ? 91 : 66;
                yield new Input(Map.of("type", "vote", "yes", leader == me || random.nextInt(100) < chance));
            }
            case "mission" -> {
                boolean other = team.stream().anyMatch(n -> n < me && own.hints().contains(n));
                boolean hide = other || random.nextInt(100) < (results.isEmpty() ? 36 : 12);
                yield new Input(Map.of("type", "mission", "success", !red || threshold(size, quest) == 1 && hide));
            }
            case "inspect" -> new Input(Map.of("type", "inspect", "target", pick(targets)));
            case "assassin" -> {
                var ranked = new ArrayList<>(targets);
                Collections.shuffle(ranked, random);
                // History is newest-first, while the public round number starts at one.
                int target = ranked.stream().max(Comparator.comparingLong(n -> results.stream().filter(t ->
                        history.get(history.size() - t.round()).votes().get(n) == t.success()).count())).orElseThrow();
                yield new Input(Map.of("type", "strike", "target", target));
            }
            default -> throw new IllegalStateException(phase);
        };
    }
}
