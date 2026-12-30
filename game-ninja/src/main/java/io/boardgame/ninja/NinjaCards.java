package io.boardgame.ninja;

import java.util.*;
import static io.boardgame.core.Invalid.require;

final class NinjaCards {
    static final List<String> PHASES = List.of("密探","隐士","骗徒","盲眼刺客","上忍");
    static final List<String> TRICKS = List.of("变形者","盗墓者","捣蛋鬼","魂商","窃贼","判官");
    static final List<String> SPECIAL = List.of("镜僧","殉道者","首脑");
    static final int SHIFTER = 13, DIGGER = 14, TROUBLE = 15, MERCHANT = 16, THIEF = 17, JUDGE = 18;
    static final int MONK = 31, MARTYR = 32, MASTERMIND = 33, COUNT = MASTERMIND;

    static int step(int card) { return (card - 1) / 6; }
    static int order(int card) { return (card - 1) % 6 + 1; }

    static String name(int card) {
        require(card >= 1 && card <= COUNT);
        return switch (step(card)) {
            case 2 -> TRICKS.get(order(card)-1);
            case 5 -> SPECIAL.get(card-MONK);
            default -> PHASES.get(step(card));
        };
    }

    static String label(int card) { return card >= MONK ? name(card) : name(card) + " " + order(card); }

    static List<Integer> targets(NinjaState s) {
        var play = s.queue.get(s.cursor);
        var actor = s.seats.get(play.seat());
        var legal = new ArrayList<Integer>();
        for (var e : s.seats.entrySet()) {
            var p = e.getValue();
            if (!p.alive) continue;
            if (play.card() == THIEF && p.tokens.size() <= actor.tokens.size()) continue;
            if (p == actor && (step(play.card()) == 3 || play.card() == JUDGE || play.card() == MERCHANT)) continue;
            legal.add(e.getKey());
        }
        return legal;
    }

    static List<Integer> reactions(NinjaState.Seat p) {
        return p.hand.stream().filter(id -> id == MONK || id == MARTYR).toList();
    }
}

