package io.boardgame.uno;

import io.boardgame.core.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.Predicate;

import static io.boardgame.core.Invalid.require;

/** Platform adapter. One instance can serve many rooms. */
public final class Uno implements Game<UnoState> {
    private static final Info INFO = new Info("uno", "UNO", 2, 10,
            "按颜色、数字或符号出牌，抢先清空手牌。", "单局约 15 分钟", false);
    private static final Set<String> CREATE = Set.of("name", "size", "game", "practice", "window");
    private static final Set<String> COMMON = Set.of("code", "stage", "window", "game", "type");
    private final Random random;

    public Uno() { this(new SecureRandom()); }
    Uno(Random random) { this.random = random; }

    @Override public Info info() { return INFO; }
    @Override public Class<UnoState> stateType() { return UnoState.class; }
    @Override public boolean dropOfflineOnRematch() { return true; }
    @Override public boolean settleOnResume() { return true; }
    @Override public List<String> botNames() {
        return List.of("白露", "小满", "松风", "青山", "明月", "清河", "秋桐", "夏至", "冬青", "暖阳", "朝雨");
    }

    @Override public UnoState initial(int size, Input create) {
        require(CREATE.containsAll(create.fields().keySet()), "UNO 不支持额外配置");
        create.flag("practice");
        return new UnoState();
    }

    @Override public UnoState reset(Room<UnoState> room) { return new UnoState(); }

    @Override public void validateCommand(Input input) {
        Set<String> extra = switch (input.text("type")) {
            case "config" -> Set.of("size");
            case "ready" -> Set.of("ready");
            case "kick" -> Set.of("seat");
            case "chat" -> Set.of("text");
            case "play" -> Set.of("cardId", "callUno", "color");
            case "chooseColor" -> Set.of("color");
            default -> Set.of();
        };
        require(input.fields().keySet().stream().allMatch(k -> COMMON.contains(k) || extra.contains(k)),
                "此操作包含不支持的字段");
    }

    @Override public void configure(Room<UnoState> room, Input command) {
        require("config".equals(command.text("type")), "UNO 等候室仅支持调整人数");
        room.size = command.number("size");
    }

    @Override public void begin(Room<UnoState> room, long now) {
        var pack = UnoDeck.pack();
        int dealer = UnoDeck.dealer(room.seats(), pack, random);
        Collections.shuffle(pack, random);
        new UnoRules(room, random, now).deal(dealer, pack);
    }

    @Override public void move(Room<UnoState> room, Player actor, Input command, Predicate<Player> online, long now) {
        new UnoRules(room, random, now).move(actor.seat, command);
    }

    @Override public Object identity(Room<UnoState> room, Player player) {
        throw new Invalid("UNO 没有身份牌");
    }

    @Override public String revealedRole(Room<UnoState> room, int seat) { return null; }

    @Override public Map<String, Object> view(Room<UnoState> room, Player player, Predicate<Player> online, long now) {
        return UnoViews.table(room);
    }

    @Override public Object privateView(Room<UnoState> room, Player player, long now) {
        return room.gameId == null ? null : UnoViews.personal(room, player.seat, now);
    }

    @Override public long deadline(Room<UnoState> room) {
        var s = room.state;
        if (s.deadlineAt == null) return Long.MAX_VALUE;
        return s.botAt == null ? s.deadlineAt : Math.min(s.deadlineAt, s.botAt);
    }

    @Override public void tick(Room<UnoState> room, long now) {
        if (now >= deadline(room) && room.state.deadlineAt != null) new UnoRules(room, random, now).tick();
    }
}
