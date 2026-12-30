package io.boardgame.ninja;

import io.boardgame.core.Room;
import java.util.*;

import static io.boardgame.ninja.NinjaCards.*;

final class NinjaViews {
    static boolean canAct(Room<NinjaState> room, int id) {
        var s = room.state;
        var p = s.seats.get(id);
        if (p == null || !p.alive || p.done) return false;
        return switch (room.phase) {
            case "draft","lock" -> true;
            case "target","choose","grave" -> s.queue.get(s.cursor).seat() == id;
            case "respond" -> s.target == id && !reactions(p).isEmpty();
            case "signal" -> p.hand.contains(MASTERMIND);
            default -> false;
        };
    }

    static Map<String,Object> table(Room<NinjaState> room) {
        var s = room.state;
        var view = new LinkedHashMap<String,Object>();
        view.put("settings",s.settings);
        if (room.gameId == null) return view;
        view.put("round",s.round);
        view.put("step",s.step);
        view.put("draft",s.draft);
        view.put("until",s.until);
        view.put("queue",s.queue);
        view.put("cursor",s.cursor);
        view.put("discards",s.discard.size());
        view.put("log",s.log);
        if ("respond".equals(room.phase)) view.put("attacked",s.target);
        if (s.outcome != null) view.put("outcome",s.outcome);
        if (room.finished()) view.put("winners",s.winners);
        var seats = new LinkedHashMap<Integer,Object>();
        s.seats.forEach((id,p) -> {
            var seat = new LinkedHashMap<String,Object>();
            seat.put("alive",p.alive);
            seat.put("count",p.tokens.size());
            if (p.revealed || s.outcome != null && p.alive) seat.put("identity",p.identity.label());
            if (s.outcome != null) seat.put("reasons",p.reasons);
            if (room.finished()) {
                seat.put("score",p.score());
                seat.put("tokens",p.tokens);
            }
            seats.put(id,seat);
        });
        view.put("seats",seats);
        return view;
    }

    static Map<String,Object> personal(Room<NinjaState> room, int id, long now) {
        var s = room.state;
        var p = s.seats.get(id);
        var self = new LinkedHashMap<String,Object>();
        if (p.known || s.outcome != null && p.alive) self.put("identity",p.identity.label());
        self.put("hand",p.hand);
        self.put("tokens",p.tokens);
        self.put("score",p.score());
        self.put("intel",p.intel);
        self.put("rewards",p.rewards);
        self.put("done",p.done);
        if (room.phase.equals("lock")) {
            self.put("locked",p.locked);
            if (p.done && now < s.until) self.put("undo",true);
        }
        if (room.phase.equals("signal") && p.done) self.put("signal",p.signal);
        if (s.until == null || now >= s.until || !canAct(room,id)) return self;
        self.put("action",room.phase.equals("draft") ? "pick" : room.phase);
        switch (room.phase) {
            case "draft" -> self.put("offer",p.offer);
            case "target" -> self.put("targets",targets(s));
            case "grave" -> self.put("grave",s.grave);
            case "respond" -> self.put("reactions",reactions(p));
            case "choose" -> {
                self.put("recipient",s.target);
                if (s.second > 0) self.put("second",s.second);
            }
        }
        return self;
    }
}

