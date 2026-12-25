package io.boardgame.uno;

import java.util.UUID;

/** The identifier belongs to one physical copy. Only the owner receives it. */
public record Card(String id, Kind kind, Color color, Integer value) {
    public enum Color {
        red("红"), yellow("黄"), green("绿"), blue("蓝");
        final String label;
        Color(String label) { this.label = label; }
    }
    public enum Kind { number, skip, reverse, draw2, wild, wild4 }
    public record Face(Kind kind, Color color, Integer value) {}

    static Card create(Kind kind, Color color, Integer value) {
        return new Card(UUID.randomUUID().toString(), kind, color, value);
    }

    Face face() { return new Face(kind, color, value); }

    boolean matches(Card top, Color active) {
        if (color == null || color == active) return true;
        return kind == top.kind && (kind != Kind.number || value.equals(top.value));
    }

    String label() {
        return switch (kind) {
            case number -> color.label + "色 " + value;
            case skip -> color.label + "色跳过";
            case reverse -> color.label + "色反转";
            case draw2 -> color.label + "色 +2";
            case wild -> "万能变色";
            case wild4 -> "万能 +4";
        };
    }
}
