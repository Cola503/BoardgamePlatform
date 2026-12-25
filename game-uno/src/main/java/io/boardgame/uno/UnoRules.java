package io.boardgame.uno;

import io.boardgame.core.*;
import java.util.*;
import static io.boardgame.core.Invalid.require;
import static io.boardgame.uno.Card.Kind.*;

/** One command or one timer tick on a private draft. All timestamps use the same lock-time sample. */
final class UnoRules {
    private static final int MAX_TURNS = 500;
    private final Room<UnoState> room;
    private final UnoState s;
    private final Random random;
    private final long now;

    UnoRules(Room<UnoState> room, Random random, long now) {
        this.room = room;
        this.s = room.state;
        this.random = random;
        this.now = now;
    }

    void deal(int dealer, List<Card> shuffled) {
        UnoDeck.deal(s, room.size, dealer, shuffled, random);
        s.record(dealer, (s.redeals == 0 ? "发牌" : "换庄重发") + "，首翻" + s.top().label());
        int first = s.next(dealer);
        switch (s.top().kind()) {
            case wild -> enter("openingColor", first);
            case reverse -> {
                s.direction = -1;
                enter("turn", dealer);
            }
            case skip, draw2 -> {
                if (s.top().kind() == draw2 && !penalty(first, 2, "首翻 +2，跳过")) return;
                if (s.top().kind() == skip) s.record(first, "首轮被跳过");
                enter("turn", s.next(first));
            }
            case number -> enter("turn", first);
            case wild4 -> throw new IllegalStateException("Invalid opening card");
        }
    }

    private void enter(String phase, Integer seat) {
        room.enter(phase, now);
        s.decisionSeat = seat;
        s.deadlineAt = switch (phase) {
            case "turn" -> now + 30_000;
            case "unoWindow" -> now + 3_000;
            case "afterDraw", "respond4", "openingColor", "redealPending" -> now + 10_000;
            case "end", "aborted" -> null;
            default -> throw new IllegalStateException("Unknown phase");
        };
        if (!"afterDraw".equals(phase)) s.drawnId = null;
        s.botAt = seat != null && room.at(seat).bot && !"unoWindow".equals(phase)
                ? now + random.nextInt(600, 1201) : null;
    }

    void move(int seat, Input input) {
        require(s.deadlineAt != null && now < s.deadlineAt, "操作已过期，请查看最新牌桌");
        var self = UnoViews.personal(room, seat, now);
        String type = input.text("type");
        require(self.allowed().contains(type), "当前阶段不能执行此操作");
        switch (type) {
            case "chooseColor" -> choose(seat, color(input));
            case "draw" -> draw(seat, false);
            case "pass" -> pass(seat, "保留新牌并过牌");
            case "play" -> play(seat, self, input);
            case "declare", "catch" -> closeWindow(type, seat);
            case "accept4", "challenge4" -> respond(type);
            default -> throw new Invalid("未知操作");
        }
    }

    void tick() {
        if (now < s.deadlineAt) {
            if (s.botAt != null && now >= s.botAt) {
                int seat = s.decisionSeat;
                move(seat, UnoBots.decide(UnoViews.personal(room, seat, now), s.activeColor));
            }
            return;
        }
        switch (room.phase) {
            case "openingColor" -> choose(s.decisionSeat, UnoBots.majority(s.hands.get(s.decisionSeat)));
            case "turn" -> draw(s.decisionSeat, true);
            case "afterDraw" -> pass(s.decisionSeat, "超时保留新牌");
            case "unoWindow" -> closeWindow("timeout", s.decisionSeat);
            case "respond4" -> respond("timeout");
            case "redealPending" -> {
                room.state = new UnoState();
                room.state.redeals = 1;
                var pack = UnoDeck.pack();
                Collections.shuffle(pack, random);
                new UnoRules(room, random, now).deal(s.dealer % room.size + 1, pack);
            }
            default -> throw new IllegalStateException("Unexpected timer");
        }
    }

    private Card.Color color(Input input) {
        try { return Card.Color.valueOf(input.text("color")); }
        catch (IllegalArgumentException error) { throw new Invalid("请选择红、黄、绿、蓝中的一种颜色"); }
    }

    private void choose(int seat, Card.Color color) {
        s.activeColor = color;
        s.record(seat, "首翻选定" + color.label + "色");
        enter("turn", seat);
    }

    private void draw(int seat, boolean timeout) {
        if (!take(seat, 1)) return;
        s.record(seat, timeout ? "超时摸 1 张并过牌" : "摸 1 张");
        var card = s.hands.get(seat).getLast();
        if (!timeout && card.matches(s.top(), s.activeColor)) {
            s.drawnId = card.id();
            enter("afterDraw", seat);
        } else finishTurn(seat, s.next(seat));
    }

    private void pass(int seat, String text) {
        s.record(seat, text);
        finishTurn(seat, s.next(seat));
    }

    private void play(int seat, UnoViews.Self self, Input input) {
        String id = input.text("cardId");
        require(self.playableIds().contains(id), "请选择本回合可以打出的牌");
        var hand = s.hands.get(seat);
        Card card = hand.stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
        boolean call = input.flag("callUno");
        require(!call || hand.size() == 2, "只有出牌后余一张时才能喊 UNO");
        boolean wildCard = card.color() == null;
        require(wildCard == input.fields().containsKey("color"), wildCard ? "请先选色" : "普通牌不能指定颜色");
        Card.Color chosen = wildCard ? color(input) : card.color();

        // Freeze the original-color test before UNO penalties can change the hand.
        s.effect = new UnoState.Effect(seat, s.next(seat), s.activeColor, card.kind() == wild4 && self.risky4());
        s.activeColor = chosen;
        s.lastPenalty = null;
        hand.remove(card);
        s.discard.add(card);
        s.record(seat, "打出" + card.label() + (wildCard ? "，指定" + chosen.label + "色" : "")
                + (call ? "，喊 UNO" : ""));
        if (hand.size() == 1 && !call) enter("unoWindow", seat);
        else applyEffect();
    }

    private void closeWindow(String action, int seat) {
        int actor = s.effect.actor();
        switch (action) {
            case "declare" -> s.record(actor, "补喊 UNO");
            case "catch" -> {
                if (!penalty(actor, 2, seat + " 号抓到漏喊")) return;
            }
            case "timeout" -> s.record(actor, "漏喊窗口结束，未被抓");
        }
        applyEffect();
    }

    private void applyEffect() {
        var effect = s.effect;
        int next = effect.target();
        switch (s.top().kind()) {
            case wild4 -> {
                enter("respond4", next);
                return;
            }
            case draw2 -> {
                if (!penalty(next, 2, "+2，跳过")) return;
                next = s.next(next);
            }
            case skip -> {
                s.record(next, "被跳过");
                next = s.next(next);
            }
            case reverse -> {
                s.direction *= -1;
                next = room.size == 2 ? effect.actor() : s.next(effect.actor());
            }
            default -> { }
        }
        finishTurn(effect.actor(), next);
    }

    private void respond(String action) {
        var e = s.effect;
        boolean challenged = "challenge4".equals(action);
        if (challenged && e.hadColor()) {
            if (!penalty(e.actor(), 4, e.target() + " 号质疑成功")) return;
            finishTurn(e.actor(), e.target());
        } else {
            String reason = challenged ? "质疑失败" : "timeout".equals(action) ? "超时接受 +4" : "接受 +4";
            if (!penalty(e.target(), challenged ? 6 : 4, reason + "，跳过")) return;
            finishTurn(e.actor(), s.next(e.target()));
        }
    }

    private boolean penalty(int seat, int count, String reason) {
        if (!take(seat, count)) return false;
        s.lastPenalty = new UnoState.Penalty(seat, count);
        s.record(seat, reason + "，摸 " + count + " 张");
        return true;
    }

    private boolean take(int seat, int count) {
        if (UnoDeck.take(s, seat, count, random)) return true;
        stalled("摸牌堆和可重洗的弃牌不足，无法补足 " + count + " 张");
        return false;
    }

    private void finishTurn(int actor, int next) {
        s.effect = null;
        s.completedTurns++;
        if (s.hands.get(actor).isEmpty()) {
            s.winnerSeat = actor;
            s.record(actor, "出完手牌，赢得本局");
            enter("end", null);
        } else if (s.completedTurns >= MAX_TURNS) {
            stalled("已完成 500 回合，仍无人出完手牌");
        } else enter("turn", next);
    }

    private void stalled(String reason) {
        s.reason = reason;
        s.effect = null;
        s.lastPenalty = null;
        s.record(0, reason);
        enter(s.redeals == 0 ? "redealPending" : "aborted", null);
    }
}
