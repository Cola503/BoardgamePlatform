package io.boardgame.avalon;

import io.boardgame.core.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.Predicate;

import static io.boardgame.avalon.AvalonRules.*;
import static io.boardgame.avalon.AvalonState.*;
import static io.boardgame.core.Invalid.require;

/** Java port of RoundTable/engine.mjs. Time is supplied by the application, including for bots. */
public final class Avalon implements Game<AvalonState> {
    private final SecureRandom random = new SecureRandom();
    private final AvalonBots bots = new AvalonBots(random);

    @Override public Info info() {
        return new Info("avalon", "阿瓦隆 · 圆桌夜议", 5, 10, "身份推理、组队表决与匿名任务", "约 30 分钟", true);
    }
    @Override public Class<AvalonState> stateType() { return AvalonState.class; }
    @Override public boolean dropOfflineOnRematch() { return true; }
    @Override public List<String> botNames() {
        return List.of("白鹿", "黑松", "银鸦", "流萤", "长弓", "灰隼", "晨星", "山雀", "青石", "风笛", "红杉");
    }

    @Override public AvalonState initial(int size, Input create) {
        var s = new AvalonState();
        s.config = create.fields().containsKey("config")
                ? Config.read(size, create.object("config")) : Config.recommended(size);
        return s;
    }

    @Override public AvalonState reset(Room<AvalonState> r) {
        var fresh = new AvalonState();
        fresh.config = r.state.config;
        fresh.seconds = r.state.seconds;
        return fresh;
    }

    @Override public void configure(Room<AvalonState> r, Input a) {
        switch (a.text("type")) {
            case "speech" -> {
                int seconds = a.number("seconds");
                require(seconds >= 30 && seconds <= 300 && seconds % 30 == 0, "发言时长须为 30 至 300 秒，每次调整 30 秒");
                require(!a.fields().containsKey("overrides"), "全员使用统一发言时间");
                r.state.seconds = seconds;
            }
            case "config" -> {
                int size = a.number("size");
                r.state.config = Config.read(size, a.object("config"));
                r.size = size;
            }
            default -> throw new Invalid("等候室不支持此操作");
        }
    }

    @Override public void begin(Room<AvalonState> r, long now) {
        var deck = r.state.config.deck(r.size);
        Collections.shuffle(deck, random);
        deal(r, deck, random.nextInt(1, r.size + 1), now);
    }

    void deal(Room<AvalonState> r, List<String> deck, int firstLeader, long now) {
        var s = r.state;
        for (int seat : r.seats()) {
            String role = deck.get(seat - 1);
            var hints = new ArrayList<Integer>();
            for (int other : r.seats())
                if (seat != other && sees(role, deck.get(other - 1))) hints.add(other);
            Collections.shuffle(hints, random);
            s.cards.put(seat, new Card(role, hints, new ArrayList<>()));
        }
        s.leader = firstLeader;
        if (s.config.lady()) s.holder = (s.leader + r.size - 2) % r.size + 1;
        stage(r, "reveal", now);
    }

    private void stage(Room<AvalonState> r, String phase, long now) {
        r.enter(phase, now);
        var s = r.state;
        s.floor = null;
        s.marks.clear();
        s.failures = 0;
        s.abort = null;
        s.reminded = false;
    }

    private void discuss(Room<AvalonState> r, int index, long now) {
        if (index == r.size) {
            stage(r, "propose", now);
            return;
        }
        if (index == 0) {
            r.state.team = List.of();
            r.state.quest = r.state.available().getFirst();
        }
        stage(r, "discuss", now);
        r.state.floor = Speech.turn(r, index, now);
    }

    private void finish(Room<AvalonState> r, String reason, Integer target, long now) {
        r.state.outcome = new Outcome(reason, target, reason.equals("safe") ? "蓝" : "红");
        stage(r, "end", now);
    }

    private void ballot(Room<AvalonState> r, Player p, boolean yes, long now) {
        var s = r.state;
        s.marks.put(p.seat, yes);
        if (s.marks.size() < r.size) return;
        int count = Collections.frequency(s.marks.values(), true);
        boolean pass = count * 2 > r.size;
        s.history.addFirst(new Ballot("named", s.history.size() + 1, s.results.size() + 1,
                s.quest, s.denied + 1, s.leader, s.team, r.seats(), Map.copyOf(s.marks), count, r.size - count, pass));
        if (pass) {
            s.denied = 0;
            stage(r, "mission", now);
        } else if (++s.denied == 5) {
            finish(r, "denied", null, now);
        } else {
            s.leader = s.leader % r.size + 1;
            discuss(r, 0, now);
        }
    }

    private void mission(Room<AvalonState> r, Player p, boolean success, long now) {
        var s = r.state;
        require(success || red(s.role(p.seat)), "你不能提交此任务牌");
        s.marks.put(p.seat, true);
        if (!success) s.failures++;
        if (s.marks.size() < s.team.size()) return;
        boolean ok = s.failures < threshold(r.size, s.quest);
        s.results.add(new Result(s.quest, s.leader, s.team, ok, s.history.getFirst().round()));
        long good = s.results.stream().filter(Result::success).count();
        if (s.results.size() - good == 3) {
            finish(r, "fail", null, now);
        } else if (good == 3) {
            stage(r, "assassin", now);
        } else {
            s.team = List.of();
            s.leader = s.leader % r.size + 1;
            if (s.config.lady() && s.results.size() >= 2) stage(r, "inspect", now);
            else discuss(r, 0, now);
        }
    }

    private boolean canAct(Room<AvalonState> r, Player p) {
        var s = r.state;
        return switch (r.phase) {
            case "reveal", "vote" -> !s.submitted(p.seat);
            case "mission" -> s.team.contains(p.seat) && !s.submitted(p.seat);
            case "discuss" -> s.floor.seat() == p.seat;
            case "propose" -> s.leader == p.seat;
            case "inspect" -> s.holder == p.seat;
            case "assassin" -> s.role(p.seat).equals("assassin");
            default -> false;
        };
    }

    private List<Integer> targets(Room<AvalonState> r, Player p) {
        if (!canAct(r, p)) return List.of();
        var s = r.state;
        return switch (r.phase) {
            case "assassin" -> r.seats().stream().filter(n -> !red(s.role(n))).toList();
            case "inspect" -> r.seats().stream().filter(n -> n != p.seat &&
                    s.inspections.stream().noneMatch(i -> i.from() == n)).toList();
            default -> List.of();
        };
    }

    @Override public void move(Room<AvalonState> r, Player p, Input a, Predicate<Player> online, long now) {
        var s = r.state;
        String type = a.text("type");
        if (type.equals("remind")) {
            require(!s.reminded && now - r.since >= 60_000, "该阶段未满一分钟或已提醒");
            s.reminded = true;
            return;
        }
        if (type.equals("abort")) {
            abort(r, p, a, now);
            return;
        }
        require(canAct(r, p), "你已提交，或当前无需你操作");
        switch (r.phase) {
            case "reveal" -> {
                require(type.equals("confirm"));
                s.marks.put(p.seat, true);
                if (s.marks.size() == r.size) discuss(r, 0, now);
            }
            case "discuss" -> {
                require(type.equals("passMic") && now < s.floor.until(), "本次发言已结束或操作无效");
                discuss(r, s.floor.index() + 1, now);
            }
            case "propose" -> {
                require(type.equals("propose"));
                int quest = a.number("quest");
                require(s.available().contains(quest), "该任务当前不可选");
                s.team = a.team(teamSize(r.size, quest), r.size);
                s.quest = quest;
                stage(r, "vote", now);
            }
            case "vote" -> {
                require(type.equals("vote"));
                ballot(r, p, a.flag("yes"), now);
            }
            case "mission" -> {
                require(type.equals("mission"));
                mission(r, p, a.flag("success"), now);
            }
            case "inspect" -> {
                int target = a.number("target");
                require(type.equals("inspect") && targets(r, p).contains(target), "不能查验自己或已持有过标记的玩家");
                s.inspections.add(new Inspection(s.results.size(), p.seat, target));
                s.cards.get(p.seat).notes().add(new Note(target, red(s.role(target)) ? "红" : "蓝"));
                s.holder = target;
                discuss(r, 0, now);
            }
            case "assassin" -> {
                int target = a.number("target");
                require(type.equals("strike") && targets(r, p).contains(target), "仅能选择蓝方玩家");
                finish(r, s.role(target).equals("merlin") ? "hit" : "safe", target, now);
            }
            default -> throw new Invalid("当前阶段无法操作");
        }
    }

    private void abort(Room<AvalonState> r, Player p, Input a, long now) {
        require(now - r.since >= 180_000, "当前阶段等待三分钟后可以发起中止");
        var s = r.state;
        Object pollId = a.fields().get("pollId");
        if (s.abort == null || s.abort.until() <= now) {
            require(pollId == null, "中止表决已过期");
            s.abort = new Poll(UUID.randomUUID().toString(), now + 60_000, new HashSet<>());
        } else require(s.abort.id().equals(pollId), "请查看最新中止表决");
        require(s.abort.votes().add(p.seat), "已同意中止");
        if (s.abort.votes().size() * 2 > r.humans()) {
            r.state = reset(r);
            r.gameId = null;
            r.messages.clear();
            r.players.forEach(x -> x.ready = x.bot);
            stage(r, "aborted", now);
        }
    }

    @Override public Card identity(Room<AvalonState> r, Player player) {
        Card card = r.state.cards.get(player.seat);
        require(card != null, "当前没有可查看的身份");
        return new Card(card.role(), List.copyOf(card.hints()), List.copyOf(card.notes()));
    }

    @Override public String revealedRole(Room<AvalonState> r, int seat) { return r.state.role(seat); }
    @Override public boolean finalChat(Room<AvalonState> r) { return r.phase.equals("assassin"); }

    @Override public boolean canChat(Room<AvalonState> r, Player p) {
        return r.state.floor == null && (!finalChat(r) || red(r.state.role(p.seat)));
    }

    @Override public boolean canTransmit(Room<AvalonState> r, Player p, long now) {
        if (p.bot) return false;
        var floor = r.state.floor;
        if (floor != null) return floor.seat() == p.seat && now < floor.until();
        return !r.practice && canChat(r, p) && Set.of("lobby", "assassin", "end").contains(r.phase);
    }

    @Override public Map<String, Object> view(Room<AvalonState> r, Player p, Predicate<Player> online, long now) {
        var s = r.state;
        var v = new LinkedHashMap<String, Object>();
        v.put("history", s.history);
        v.put("leader", s.leader);
        v.put("results", s.results);
        v.put("denied", s.denied);
        v.put("quest", s.quest);
        v.put("config", s.config);
        v.put("team", s.team);
        v.put("outcome", s.outcome);
        v.put("holder", s.holder);
        v.put("inspections", s.inspections);
        v.put("reminded", s.reminded);
        v.put("canAct", canAct(r, p));
        v.put("speech", Map.of("seconds", s.seconds));
        v.put("floor", s.floor);
        v.put("choices", r.phase.equals("propose") ? s.available() : List.of());
        v.put("targets", targets(r, p));
        v.put("count", s.marks.size());
        v.put("submitted", s.submitted(p.seat));
        var poll = s.abort;
        v.put("abort", poll == null || poll.until() <= now ? null : Map.of("id", poll.id(),
                "count", poll.votes().size(), "agreed", poll.votes().contains(p.seat), "until", poll.until()));
        if (r.phase.equals("assassin") && deadline(r) != Long.MAX_VALUE) v.put("botDeadline", deadline(r));
        return v;
    }

    @Override public long deadline(Room<AvalonState> r) {
        if (r.state.floor != null) return r.state.floor.deadline();
        if (r.players.stream().noneMatch(p -> p.bot && canAct(r, p))) return Long.MAX_VALUE;
        return r.since + switch (r.phase) {
            case "assassin" -> r.humans() == 1 ? 5000 : 45000;
            case "propose" -> 1500;
            default -> 800;
        };
    }

    @Override public void tick(Room<AvalonState> r, long now) {
        if (now < deadline(r)) return;
        if (r.state.floor != null) {
            discuss(r, r.state.floor.index() + 1, now);
            return;
        }
        String stage = r.stage;
        for (Player p : r.players) {
            if (!stage.equals(r.stage)) break;
            if (!p.bot || !canAct(r, p)) continue;
            var s = r.state;
            Input action = bots.choose(r.phase, r.size, p.seat, identity(r, p), s.leader, s.denied, s.quest,
                    s.team, s.results, s.history, r.phase.equals("propose") ? s.available() : List.of(), targets(r, p));
            move(r, p, action, x -> true, now);
        }
    }
}
