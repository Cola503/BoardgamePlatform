package io.boardgame.ninja;

import io.boardgame.core.*;
import java.util.*;
import static io.boardgame.ninja.NinjaCards.*;
import static io.boardgame.ninja.NinjaState.*;

/** Bots consult the same legal targets, their own hand, inspections and public faces. */
final class NinjaBots {
    static Input decide(Room<NinjaState> room, int id, Random random) {
        var s = room.state;
        var me = s.seats.get(id);
        Map<String,Object> cmd = new HashMap<>();
        cmd.put("type",room.phase.equals("draft") ? "pick" : room.phase);
        switch (room.phase) {
            case "draft" -> cmd.put("card",pick(me.offer,random));
            case "lock" -> cmd.put("cards",me.hand.stream().filter(n -> step(n) == s.step).toList());
            case "respond" -> cmd.put("card",reactions(me).stream().min(Integer::compare).orElseThrow());
            case "signal" -> cmd.put("accept",true);
            case "grave" -> {
                int card = pick(s.grave,random);
                cmd.put("card",card);
                cmd.put("play",card < MONK && step(card) <= s.step);
            }
            case "target" -> {
                int card = s.queue.get(s.cursor).card();
                var options = new ArrayList<>(targets(s));
                Collections.shuffle(options,random);
                int target = options.getFirst();
                if (step(card) == 4 && !me.known) target = id;
                else if (card != SHIFTER) {
                    if (options.size() > 1) options.remove(Integer.valueOf(id));
                    boolean attack = card == JUDGE || step(card) >= 3;
                    target = options.stream().min(Comparator.comparingInt(n ->
                            preference(me,n,s.seats.get(n),attack))).orElseThrow();
                }
                cmd.put("target",target);
                if (card == SHIFTER) cmd.put("second",options.get(1));
                if (card == MERCHANT) cmd.put("peek",s.seats.get(target).tokens.isEmpty() ? 0 : 1);
            }
            case "choose" -> {
                var other = s.seats.get(s.target);
                int card = s.queue.get(s.cursor).card();
                if (card == MERCHANT) {
                    cmd.put("accept",!me.tokens.isEmpty() && !other.tokens.isEmpty());
                    if (!me.tokens.isEmpty()) cmd.put("own",1 + me.tokens.indexOf(Collections.min(me.tokens)));
                    cmd.put("other",1);
                } else if (step(card) == 4) {
                    cmd.put("accept",s.target != id &&
                            (!me.known || !me.identity.house().equals(me.seen.get(s.target).house())));
                } else cmd.put("accept",random.nextBoolean());
            }
            default -> throw new IllegalStateException("未知决定");
        }
        return new Input(cmd);
    }

    private static int preference(Seat me, int seat, Seat candidate, boolean attack) {
        var known = candidate.revealed ? candidate.identity : me.seen.get(seat);
        if (known == null) return attack ? 10 : 0;
        if (!attack) return 1;
        if (me.known && me.identity.house().equals(known.house())) return 20;
        return known.rank() == 0 ? 11 : known.rank();
    }

    private static int pick(List<Integer> cards, Random random) {
        return cards.get(random.nextInt(cards.size()));
    }
}
