package io.boardgame.ninja;

import java.util.*;
import static io.boardgame.ninja.NinjaState.*;

final class NinjaScore {
    static final String LOTUS = "莲华", CRANE = "仙鹤", RONIN = "浪人";

    static void fillBag(NinjaState s, Random random) {
        s.bag.addAll(Collections.nCopies(15,2));
        s.bag.addAll(Collections.nCopies(12,3));
        s.bag.addAll(Collections.nCopies(8,4));
        Collections.shuffle(s.bag,random);
    }

    static void reward(NinjaState s, Seat seat, String reason) {
        if (s.bag.isEmpty()) return;
        int value = s.bag.removeLast();
        seat.tokens.add(value);
        seat.rewards.add(value);
        seat.reasons.add(reason);
    }

    private static List<Integer> ranks(NinjaState s, String house) {
        return s.seats.values().stream().filter(p -> p.alive && house.equals(p.identity.house()))
                .map(p -> p.identity.rank()).sorted().toList();
    }

    private record Result(String winner, boolean tie, String explanation) {}

    private static Result compareFamilies(NinjaState s) {
        for (var e : s.seats.entrySet()) {
            var p = e.getValue();
            if (!p.alive || !p.signal || !p.hand.contains(NinjaCards.MASTERMIND)) continue;
            p.hand.remove(Integer.valueOf(NinjaCards.MASTERMIND));
            String reason = e.getKey() + " 号申报首脑";
            if (RONIN.equals(p.identity.house())) return new Result(null,false,reason + "，浪人存活，两家均未获胜");
            return new Result(p.identity.house(),false,reason + "，所属家族直接胜出");
        }
        var lotus = ranks(s,LOTUS);
        var crane = ranks(s,CRANE);
        if (lotus.isEmpty() && crane.isEmpty()) return new Result(null,false,"两家均无人存活");
        for (int i = 0; i < Math.min(lotus.size(), crane.size()); i++) {
            int a = lotus.get(i), b = crane.get(i);
            if (a != b) return new Result(a < b ? LOTUS : CRANE,false,
                    "第 " + (i + 1) + " 对位阶，莲华 " + a + "，仙鹤 " + b + "，较小者胜");
        }
        if (lotus.size() != crane.size()) return new Result(lotus.size() > crane.size() ? LOTUS : CRANE,
                false,"莲华 " + lotus + "，仙鹤 " + crane + "，相同位阶之后仍有存活成员");
        return new Result(null,true,"完全并列 · 两家存活位阶相同，存活者各领一枚");
    }

    static void settle(NinjaState s) {
        var result = compareFamilies(s);
        s.outcome = result.winner == null ? result.explanation : result.winner + "胜 · " + result.explanation;
        for (int id = 1; id <= s.seats.size(); id++) {
            var p = s.seats.get(id);
            if (RONIN.equals(p.identity.house())) {
                if (p.alive) reward(s,p,"浪人存活");
            } else if (p.identity.house().equals(result.winner)) {
                reward(s,p,"家族胜利");
            } else if (result.tie && p.alive) {
                reward(s,p,"并列存活");
            }
        }
        if (s.bag.isEmpty()) s.outcome += " · 荣誉袋已空，按座号发完即止";
        int best = s.seats.values().stream().mapToInt(Seat::score).max().orElse(0);
        if (best >= 10) s.seats.forEach((id, p) -> {
            if (p.score() == best) s.winners.add(id);
        });
    }
}

