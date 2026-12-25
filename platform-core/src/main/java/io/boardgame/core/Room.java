package io.boardgame.core;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Internal snapshot. Only the engine's per-seat projection is a network contract. */
public final class Room<S> {
    public String code;
    public String game;
    public long rev;
    public int size;
    public int host = 1;
    public boolean practice;
    public List<Player> players = new ArrayList<>();
    public String gameId;
    public String phase;
    public String stage;
    public long since;
    public S state;

    // Ephemeral. Keep chat out of game snapshots and drop it on restart.
    public transient List<Message> messages = new ArrayList<>();
    public record Message(String id, int seat, String name, String text, boolean finale) {}

    public void enter(String phase, long now) {
        this.phase = phase;
        this.stage = UUID.randomUUID().toString();
        this.since = now;
    }

    public Player at(int seat) {
        return players.stream().filter(p -> p.seat == seat).findFirst().orElse(null);
    }

    public Player member(String key) {
        return players.stream().filter(p -> !p.bot && p.key.equals(key)).findFirst().orElse(null);
    }

    public List<Integer> seats() {
        return players.stream().map(p -> p.seat).toList();
    }

    public long humans() {
        return players.stream().filter(p -> !p.bot).count();
    }

    public boolean finished() {
        return "end".equals(phase) || "aborted".equals(phase);
    }
}
