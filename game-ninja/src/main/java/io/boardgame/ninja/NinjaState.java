package io.boardgame.ninja;

import java.util.*;

/** Entire persistent match. Only NinjaViews builds data for the clients. */
public final class NinjaState {
    public record Settings(int sync, int action, int reaction, boolean voice) {}
    public record Identity(String house, int rank) {
        String label() { return rank == 0 ? house + " X" : house + " " + rank; }
    }
    public record Play(int seat, int card) {}
    public record Entry(int round, String phase, String text) {}

    public static final class Seat {
        public Identity identity;
        public boolean known = true;
        public boolean alive = true;
        public boolean revealed;
        public Map<Integer,Identity> seen = new HashMap<>();
        public List<Integer> tokens = new ArrayList<>();
        public List<Integer> rewards = new ArrayList<>();
        public List<String> reasons = new ArrayList<>();
        public List<Integer> offer = new ArrayList<>();
        public List<Integer> hand = new ArrayList<>();
        public List<Integer> locked = new ArrayList<>();
        public boolean done;
        public boolean signal;
        public List<String> intel = new ArrayList<>();

        int score() { return tokens.stream().mapToInt(Integer::intValue).sum(); }
    }

    public Settings settings = new Settings(15, 15, 10, false);
    public int round;
    public int step;
    public int draft;
    public Map<Integer,Seat> seats = new LinkedHashMap<>();
    public List<Play> queue = new ArrayList<>();
    public int cursor;
    public int target;
    public int second;
    public List<Integer> discard = new ArrayList<>();
    public List<Integer> grave = new ArrayList<>();
    public List<Integer> bag = new ArrayList<>();
    public Long until;
    public Long botAt;
    public List<Entry> log = new ArrayList<>();
    public String outcome;
    public List<Integer> winners = new ArrayList<>();
}

