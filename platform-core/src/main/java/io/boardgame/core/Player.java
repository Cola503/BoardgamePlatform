package io.boardgame.core;

/** Only the server-side seat owns the session digest. */
public final class Player {
    public int seat;
    public String name;
    public String key;
    public boolean bot;
    public boolean ready;

    public Player() {}

    public Player(int seat, String name, String key, boolean bot) {
        this.seat = seat;
        this.name = name;
        this.key = key;
        this.bot = bot;
        this.ready = bot;
    }
}
