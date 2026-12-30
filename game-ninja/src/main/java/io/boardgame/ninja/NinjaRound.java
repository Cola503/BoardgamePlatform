package io.boardgame.ninja;

import io.boardgame.core.*;
import java.util.*;
import java.util.stream.IntStream;
import static io.boardgame.core.Invalid.require;
import static io.boardgame.ninja.NinjaCards.*;
import static io.boardgame.ninja.NinjaState.*;

/** A single command or timer advances the room draft up to the next decision. */
final class NinjaRound {
    private final Room<NinjaState> room;
    private final NinjaState s;
    private final Random random;
    private final long now;

    NinjaRound(Room<NinjaState> room, Random random, long now) {
        this.room = room;
        this.s = room.state;
        this.random = random;
        this.now = now;
    }

    private void addLog(String text) {
        String phase = switch (room.phase) {
            case "draft" -> "轮抽";
            case "signal" -> "申报";
            case "score", "end" -> "揭示";
            default -> PHASES.get(s.step);
        };
        s.log.add(new Entry(s.round,phase,text));
        if (s.log.size() > 100) s.log.removeFirst();
    }

    private void open(String phase, int seconds) {
        room.enter(phase, now);
        s.until = now + seconds * 1000L;
        s.botAt = room.players.stream().anyMatch(p -> p.bot && NinjaViews.canAct(room,p.seat))
                ? now + 1500 + random.nextInt(1501) : null;
    }

    void deal() {
        if (s.round == 0) NinjaScore.fillBag(s,random);
        s.round++;
        s.discard.clear();
        s.grave.clear();
        s.draft = 1;
        s.step = 0;
        s.cursor = s.target = 0;
        s.queue.clear();
        s.outcome = null;
        var houses = new ArrayList<Identity>();
        for (int rank = 1; rank <= room.size / 2; rank++) {
            houses.add(new Identity(NinjaScore.LOTUS,rank));
            houses.add(new Identity(NinjaScore.CRANE,rank));
        }
        if (room.size % 2 == 1) houses.add(new Identity(NinjaScore.RONIN,0));
        Collections.shuffle(houses,random);
        var deck = new ArrayList<>(IntStream.rangeClosed(1,COUNT).boxed().toList());
        Collections.shuffle(deck,random);
        for (int id : room.seats()) {
            var player = new Seat();
            player.identity = houses.removeLast();
            for (int i = 0; i < 3; i++) player.offer.add(deck.removeLast());
            var prior = s.seats.put(id,player);
            if (prior != null) player.tokens = prior.tokens;
        }
        open("draft",30);
        addLog("每人领到三张牌，选留一张后传给下一座。");
    }

    void move(int id, Input input) {
        require(s.until != null && now < s.until,"操作已过期，请查看当前牌桌");
        String type = input.text("type");
        if ("score".equals(room.phase)) {
            require(room.host == id && type.equals("continue"),"等待下一轮");
            deal();
            return;
        }
        Seat player = s.seats.get(id);
        if (type.equals("undo") && room.phase.equals("lock") && player.alive && player.done) {
            player.locked.clear();
            player.done = false;
            return;
        }
        require(NinjaViews.canAct(room,id),"当前没有可提交的决定");
        require(room.phase.equals(type) || room.phase.equals("draft") && type.equals("pick"),"操作与当前决定不符");
        switch (type) {
            case "pick" -> {
                pick(player,input.number("card"),false);
                finishSimultaneous();
            }
            case "lock" -> {
                require(input.fields().get("cards") instanceof List<?> cards && cards.size() <= 2);
                List<?> cards = (List<?>) input.fields().get("cards");
                require(cards.stream().distinct().count() == cards.size() && cards.stream().allMatch(value ->
                        value instanceof Integer n && player.hand.contains(n) && step(n) == s.step),"请选择本阶段的手牌");
                cards.forEach(value -> player.locked.add((Integer) value));
                player.done = true;
                finishSimultaneous();
            }
            case "target" -> resolve(input);
            case "grave" -> collect(input.number("card"),input.flag("play"));
            case "choose" -> choose(input);
            case "respond" -> respond(input.number("card"));
            case "signal" -> {
                player.signal = input.flag("accept");
                player.done = true;
            }
            default -> throw new Invalid("未知的牌桌操作");
        }
    }

    private void pick(Seat p, int card, boolean auto) {
        require(p.offer.remove(Integer.valueOf(card)), "请从当前候选牌中选择");
        p.hand.add(card);
        p.done = true;
        if (auto) p.intel.add("第 " + s.round + " 轮 · 轮抽超时，已代选 " + name(card));
    }

    private void finishSimultaneous() {
        if (s.seats.values().stream().anyMatch(p -> p.alive && !p.done)) return;
        if (room.phase.equals("lock")) {
            revealActions();
            return;
        }
        if (s.draft == 1) {
            List<Integer> previous = s.seats.get(room.size).offer;
            for (int id = 1; id <= room.size; id++) {
                Seat player = s.seats.get(id);
                var passing = player.offer;
                player.offer = previous;
                previous = passing;
                player.done = false;
            }
            s.draft = 2;
            open("draft",30);
            addLog("传牌完成，请从收到的两张牌中再留一张。");
        } else {
            for (Seat p : s.seats.values()) {
                s.discard.addAll(p.offer);
                p.offer.clear();
            }
            startStep();
        }
    }

    private void startStep() {
        s.queue.clear();
        s.cursor = s.target = 0;
        for (var p : s.seats.values()) {
            p.done = false;
            p.locked.clear();
        }
        if (s.step == PHASES.size() || s.seats.values().stream().noneMatch(p -> p.alive)) {
            s.step = PHASES.size();
            open("signal",10);
            addLog("夜间行动结束，等待首脑申报。");
        } else {
            open("lock",s.settings.sync());
            addLog("各自选择行动，锁定后一起亮牌。");
        }
    }

    private void revealActions() {
        for (var entry : s.seats.entrySet()) {
            Seat p = entry.getValue();
            for (int card : p.locked) {
                p.hand.remove(Integer.valueOf(card));
                s.queue.add(new Play(entry.getKey(),card));
            }
            p.locked.clear();
            p.done = false;
        }
        s.queue.sort(Comparator.comparingInt(Play::card));
        if (s.queue.isEmpty()) addLog("本阶段无人出牌。");
        for (var play : s.queue) addLog(play.seat() + " 号亮出 " + name(play.card()) + " · " + order(play.card()));
        nextAction();
    }

    private Play current() { return s.queue.get(s.cursor); }
    private Seat actor() { return s.seats.get(current().seat()); }

    private void reveal(int id) {
        var p = s.seats.get(id);
        p.revealed = p.known = true;
        addLog(id + " 号公开流派 · " + p.identity.label());
    }

    private void nextAction() {
        s.target = s.second = 0;
        s.grave.clear();
        s.seats.values().forEach(p -> p.done = false);
        while (s.cursor < s.queue.size()) {
            var play = current();
            if (actor().alive) {
                if (play.card() == JUDGE || play.card() == THIEF) reveal(play.seat());
                if (play.card() == DIGGER) {
                    s.grave.addAll(s.discard);
                    Collections.shuffle(s.grave,random);
                    while (s.grave.size() > 2) s.grave.removeLast();
                    if (!s.grave.isEmpty()) {
                        open("grave",s.settings.action());
                        return;
                    }
                    addLog("弃牌堆已空。");
                } else if (targets(s).size() >= (play.card() == SHIFTER ? 2 : 1)) {
                    open("target",s.settings.action());
                    return;
                }
            }
            addLog(play.seat() + " 号的" + name(play.card()) + "已略过。");
            s.cursor++;
        }
        s.step++;
        startStep();
    }

    private void complete() {
        s.cursor++;
        nextAction();
    }

    private String sight(int id) {
        return "第 " + s.round + " 轮 · " + label(current().card()) + " · " + id + " 号当时";
    }

    private void inspect(int id, boolean mystic) {
        var p = s.seats.get(id);
        String clue = sight(id) + "是" + p.identity.label();
        if (mystic) clue += p.hand.isEmpty() ? "，没有剩余手牌" :
                "，手中有" + label(p.hand.get(random.nextInt(p.hand.size())));
        actor().intel.add(clue);
        actor().seen.put(id,p.identity);
        if (actor() == p) p.known = true;
    }

    private void resolve(Input input) {
        int id = input.number("target");
        var legal = targets(s);
        require(legal.contains(id),"请选择可行动的座位");
        int card = current().card();
        require(card == SHIFTER || !input.fields().containsKey("second"));
        require(card == MERCHANT || !input.fields().containsKey("peek"));
        var target = s.seats.get(id);
        var actor = actor();
        switch (name(card)) {
            case "密探","隐士" -> inspect(id,step(card) == 1);
            case "变形者" -> {
                int second = input.number("second");
                require(id != second && legal.contains(second),"请选两个不同的座位");
                inspect(id,false);
                inspect(second,false);
                s.second = second;
            }
            case "捣蛋鬼","上忍" -> inspect(id,false);
            case "魂商" -> {
                int index = input.number("peek");
                require(index >= 0 && index <= target.tokens.size(),"请选择流派或有效标记");
                if (index == 0) inspect(id,false);
                else actor.intel.add(sight(id) + "第 " + index + " 枚为 " + target.tokens.get(index-1) + " 分");
            }
            case "窃贼" -> {
                int value = target.tokens.remove(random.nextInt(target.tokens.size()));
                actor.tokens.add(value);
                actor.intel.add(sight(id) + "被取走的标记为 " + value + " 分");
                addLog(current().seat() + " 号从 " + id + " 号暗取一枚荣誉。");
            }
            case "判官" -> eliminate(id);
            case "盲眼刺客" -> {
                attack(id);
                return;
            }
            default -> throw new IllegalStateException("未知行动牌");
        }
        if (card == SHIFTER || card == TROUBLE || card == MERCHANT || step(card) == 4) {
            s.target = id;
            open("choose",s.settings.action());
        } else complete();
    }

    private void collect(int card, boolean immediate) {
        require(s.grave.contains(card) && (!immediate || card < MONK),"请从弃牌中选择合法的牌和时机");
        s.discard.remove(Integer.valueOf(card));
        if (immediate) {
            s.queue.add(s.cursor+1,new Play(current().seat(),card));
            addLog(current().seat() + " 号立即打出 " + label(card));
        } else {
            actor().hand.add(card);
            actor().intel.add("第 " + s.round + " 轮 · 盗墓者保留了" + label(card));
        }
        complete();
    }

    private void choose(Input input) {
        boolean accept = input.flag("accept");
        var target = s.seats.get(s.target);
        var actor = actor();
        if (current().card() == SHIFTER) {
            // Expire *all* public faces on either decision. A selective clear would reveal the secret targets.
            for (var p : s.seats.values()) {
                p.revealed = false;
                p.seen.clear();
            }
            if (accept) {
                var second = s.seats.get(s.second);
                var old = target.identity;
                target.identity = second.identity;
                second.identity = old;
                target.known = second.known = false;
                for (var p : List.of(target,second))
                    p.intel.add("第 " + s.round + " 轮 · 流派已交换，当前身份待确认。");
            }
        } else if (accept) switch (name(current().card())) {
            case "捣蛋鬼" -> reveal(s.target);
            case "魂商" -> {
                int own = input.number("own")-1, other = input.number("other")-1;
                require(own >= 0 && own < actor.tokens.size() && other >= 0 && other < target.tokens.size(),
                        "请各选一枚有效标记");
                int old = actor.tokens.set(own,target.tokens.get(other));
                target.tokens.set(other,old);
                actor.intel.add(sight(s.target) + "交给你一枚 " + actor.tokens.get(own) + " 分的标记");
                target.intel.add("第 " + s.round + " 轮 · 魂商给你换来一枚 " + old + " 分的标记");
            }
            case "上忍" -> {
                require(actor != target,"自查后只能放过自己");
                attack(s.target);
                return;
            }
            default -> throw new Invalid("本次不能追加操作");
        }
        complete();
    }

    private void attack(int id) {
        s.target = id;
        addLog(id + " 号受到攻击。");
        open("respond",s.settings.reaction());
    }

    private void eliminate(int id) {
        s.seats.get(id).alive = false;
        addLog(id + " 号本轮出局。");
    }

    private void respond(int card) {
        var target = s.seats.get(s.target);
        if (card == 0) {
            target.done = true;
            return;
        }
        require(reactions(target).contains(card),"请选择持有的回应牌");
        target.hand.remove(Integer.valueOf(card));
        addLog(s.target + " 号亮出" + name(card) + "。");
        if (card == MONK) eliminate(current().seat());
        else {
            eliminate(s.target);
            NinjaScore.reward(s,target,"殉道者");
        }
        complete();
    }

    private void finishRound() {
        NinjaScore.settle(s);
        if (s.winners.isEmpty()) open("score",8);
        else {
            room.enter("end",now);
            s.botAt = s.until = null;
        }
        addLog(s.outcome);
        for (var e : s.seats.entrySet()) {
            if (!e.getValue().rewards.isEmpty())
                addLog(e.getKey() + " 号领到 " + e.getValue().rewards.size() + " 枚荣誉。");
        }
    }

    void tick() {
        s.botAt = null;
        if (now < s.until) {
            runBots();
            return;
        }
        switch (room.phase) {
            case "draft","lock" -> {
                for (var p : s.seats.values()) {
                    if (p.done || !p.alive) continue;
                    if (room.phase.equals("draft")) pick(p,p.offer.get(random.nextInt(p.offer.size())),true);
                    else p.done = true;
                }
                finishSimultaneous();
            }
            case "target" -> {
                addLog("选择目标超时，略过本次行动。");
                complete();
            }
            case "choose" -> choose(new Input(Map.of("accept",false)));
            case "grave" -> complete();
            case "respond" -> {
                eliminate(s.target);
                complete();
            }
            case "signal" -> finishRound();
            case "score" -> deal();
            default -> throw new IllegalStateException("未知阶段");
        }
    }

    private void runBots() {
        String stage = room.stage;
        for (var p : room.players) {
            if (!stage.equals(room.stage)) break;
            if (!p.bot || !NinjaViews.canAct(room,p.seat)) continue;
            move(p.seat,NinjaBots.decide(room,p.seat,random));
        }
    }
}

