package io.boardgame.core;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * A stateless rules module. Mutable game-specific data belongs in S.
 * No HTTP, database, threads or callbacks into the server are needed here.
 */
public interface Game<S> {
    record Info(String id, String title, int minPlayers, int maxPlayers, String summary,
                String duration, boolean voice) {}

    Info info();
    Class<S> stateType();
    List<String> botNames();
    S initial(int size, Input create);
    void begin(Room<S> room, long now);
    void move(Room<S> room, Player actor, Input command, Predicate<Player> online, long now);
    Object identity(Room<S> room, Player player);
    String revealedRole(Room<S> room, int seat);
    Map<String, Object> view(Room<S> room, Player player, Predicate<Player> online, long now);

    /** Only after LiveRoom has verified the active stream, never on a handshake. */
    default Object privateView(Room<S> room, Player player, long now) { return null; }
    default void validateCommand(Input command) {}

    default int snapshotVersion() { return 1; }
    default int nameLimit() { return 12; }
    default int chatLength() { return 300; }
    default int chatHistory() { return 100; }
    default Duration idleLimit() { return Duration.ofMinutes(30); }
    default boolean dropOfflineOnRematch() { return false; }
    /** Opt in to resolving a stale decision before the first reconnect frame. */
    default boolean settleOnResume() { return false; }
    default boolean canChat(Room<S> room, Player player) { return true; }
    default boolean finalChat(Room<S> room) { return false; }
    default boolean roomVoice(Room<S> room) { return info().voice() && !room.practice; }
    default boolean canTransmit(Room<S> room, Player player, long now) { return false; }

    /** Return a clean state, preserving any lobby settings. */
    default S reset(Room<S> room) { return initial(room.size, new Input(Map.of())); }

    default void configure(Room<S> room, Input command) {
        throw new Invalid("当前游戏不支持此设置");
    }

    /** Epoch milliseconds, or Long.MAX_VALUE if awaiting human input. */
    default long deadline(Room<S> room) { return Long.MAX_VALUE; }
    default void tick(Room<S> room, long now) {}
}
