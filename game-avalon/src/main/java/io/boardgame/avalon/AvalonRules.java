package io.boardgame.avalon;

import io.boardgame.core.Input;
import java.util.*;

import static io.boardgame.core.Invalid.require;

/** RoundTable/public/rules.js, including the house rules used by the current client. */
public final class AvalonRules {
    private AvalonRules() {}

    private static final int[][] SIZES = {
            {2,3,2,3,3}, {2,3,4,3,4}, {2,3,3,4,4},
            {3,4,4,5,5}, {3,4,4,5,5}, {3,4,4,5,5}
    };

    public static int teamSize(int size, int quest) { return SIZES[size - 5][quest - 1]; }
    public static int threshold(int size, int quest) { return size >= 7 && quest == 4 ? 2 : 1; }
    public static int redCount(int size) { return size <= 6 ? 2 : size <= 9 ? 3 : 4; }

    public static boolean red(String role) {
        return switch (role) {
            case "assassin", "morgana", "mordred", "oberon", "minion" -> true;
            default -> false;
        };
    }

    public record Config(boolean percival, boolean morgana, boolean mordred,
                         boolean oberon, boolean lady, boolean free) {
        public static Config recommended(int size) {
            return new Config(true, true, size >= 7, size == 10, false, false);
        }

        static Config read(int size, Input a) {
            var config = new Config(a.flag("percival"), a.flag("morgana"), a.flag("mordred"),
                    a.flag("oberon"), a.flag("lady"), a.flag("free"));
            config.deck(size);
            return config;
        }

        public List<String> deck(int size) {
            var red = new ArrayList<>(List.of("assassin"));
            if (morgana) red.add("morgana");
            if (mordred) red.add("mordred");
            if (oberon) red.add("oberon");
            require(red.size() <= redCount(size), "红方席位不足，请减少特殊角色");
            require(size != 5 || !percival || morgana || mordred, "5 人局启用派西维尔时须包含莫甘娜或莫德雷德");
            while (red.size() < redCount(size)) red.add("minion");
            var deck = new ArrayList<>(red);
            deck.add("merlin");
            if (percival) deck.add("percival");
            while (deck.size() < size) deck.add("loyal");
            return deck;
        }
    }

    static boolean sees(String observer, String other) {
        return switch (observer) {
            case "merlin" -> red(other) && !other.equals("mordred") && !other.equals("oberon");
            case "percival" -> other.equals("merlin") || other.equals("morgana");
            case "oberon" -> false;
            default -> red(observer) && red(other) && !other.equals("oberon");
        };
    }
}
