package io.boardgame.ninja;

import io.boardgame.core.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.Predicate;

import static io.boardgame.core.Invalid.require;

public final class Ninja implements Game<NinjaState> {
    private static final Info INFO = new Info("ninja", "忍者之夜", 4, 11,
            "暗中查探流派，交换身份，抢先出手。家族争胜，个人荣誉定输赢。", "每轮约 5 分钟", true);
    private static final Set<String> COMMON = Set.of("code", "stage", "window", "game", "type");
    private final Random random;

    public Ninja() { this(new SecureRandom()); }
    Ninja(Random random) { this.random = random; }

    @Override public Info info() { return INFO; }
    @Override public Class<NinjaState> stateType() { return NinjaState.class; }
    @Override public List<String> botNames() {
        return List.of("风铃", "桔梗", "流萤", "雪桥", "青苔", "晚棠", "疏星", "云鹭", "白榆", "千帆", "折竹", "晴岚");
    }
    @Override public NinjaState initial(int size, Input create) {
        require(Set.of("name","game","size","practice","window").containsAll(create.fields().keySet()));
        return new NinjaState();
    }
    @Override public NinjaState reset(Room<NinjaState> room) {
        var state = new NinjaState();
        state.settings = room.state.settings;
        return state;
    }
    @Override public void validateCommand(Input command) {
        Set<String> extra = switch (command.text("type")) {
            case "config" -> Set.of("size","sync","action","reaction","voice");
            case "ready" -> Set.of("ready");
            case "kick" -> Set.of("seat");
            case "chat" -> Set.of("text");
            case "pick" -> Set.of("card");
            case "lock" -> Set.of("cards");
            case "target" -> Set.of("target","second","peek");
            case "grave" -> Set.of("card","play");
            case "choose" -> Set.of("accept","own","other");
            case "respond" -> Set.of("card");
            case "signal" -> Set.of("accept");
            default -> Set.of();
        };
        require(command.fields().keySet().stream().allMatch(k -> COMMON.contains(k) || extra.contains(k)),
                "操作包含未知参数");
    }
    private int seconds(Input input, String key, int fallback) {
        int value = input.fields().containsKey(key) ? input.number(key) : fallback;
        require(value >= 8 && value <= 30, "行动时限应在 8 到 30 秒之间");
        return value;
    }
    @Override public void configure(Room<NinjaState> room, Input input) {
        require(input.text("type").equals("config"));
        var old = room.state.settings;
        boolean voice = input.fields().containsKey("voice") ? input.flag("voice") : old.voice();
        room.state.settings = new NinjaState.Settings(seconds(input,"sync",old.sync()),
                seconds(input,"action",old.action()), seconds(input,"reaction",old.reaction()),voice);
        if (input.fields().containsKey("size")) room.size = input.number("size");
    }
    @Override public void begin(Room<NinjaState> room, long now) {
        new NinjaRound(room,random,now).deal();
    }
    @Override public void move(Room<NinjaState> room, Player actor, Input command, Predicate<Player> online, long now) {
        new NinjaRound(room,random,now).move(actor.seat,command);
    }
    @Override public boolean roomVoice(Room<NinjaState> room) {
        return !room.practice && room.state.settings.voice();
    }
    @Override public boolean canTransmit(Room<NinjaState> room, Player player, long now) { return roomVoice(room); }
    @Override public Object identity(Room<NinjaState> room, Player player) {
        throw new Invalid("在自己的牌桌查看本轮身份");
    }
    @Override public String revealedRole(Room<NinjaState> room, int seat) {
        var p = room.state.seats.get(seat);
        return p.alive ? p.identity.label() : null;
    }
    @Override public Map<String,Object> view(Room<NinjaState> room, Player player, Predicate<Player> online, long now) {
        return NinjaViews.table(room);
    }
    @Override public Object privateView(Room<NinjaState> room, Player player, long now) {
        return room.gameId == null ? null : NinjaViews.personal(room,player.seat,now);
    }
    @Override public boolean settleOnResume() { return true; }
    @Override public long deadline(Room<NinjaState> room) {
        var s = room.state;
        if (s.until == null) return Long.MAX_VALUE;
        return s.botAt == null ? s.until : Math.min(s.until,s.botAt);
    }
    @Override public void tick(Room<NinjaState> room, long now) {
        if (room.state.until != null && now >= deadline(room)) new NinjaRound(room,random,now).tick();
    }
}

