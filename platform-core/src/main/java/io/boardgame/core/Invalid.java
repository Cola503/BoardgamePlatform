package io.boardgame.core;

/** A rule violation with a message safe to display to the player. */
public final class Invalid extends RuntimeException {
    public Invalid(String message) {
        super(message);
    }

    public static void require(boolean condition, String message) {
        if (!condition) throw new Invalid(message);
    }

    public static void require(boolean condition) {
        require(condition, "操作无效，请核对当前阶段");
    }
}
