package io.boardgame.core;

import java.util.*;
import java.util.function.Predicate;

import static io.boardgame.core.Invalid.require;

/** Common lobby, seat and match lifecycle. All methods run on a single room's command path. */
public record RoomEngine<S>(Game<S> game) {
    public Room<S> create(String code, String key, Input input, long now) {
        var room = new Room<S>();
        room.code = code;
        room.game = game.info().id();
        room.size = input.number("size");
        checkSize(room.size);
        room.practice = input.fields().containsKey("practice") && input.flag("practice");
        room.state = game.initial(room.size, input);
        room.enter("lobby", now);
        join(room, key, input, now);
        if (room.practice) {
            fill(room, now);
            begin(room, now);
        }
        return room;
    }

    private void checkSize(int size) {
        var info = game.info();
        require(size >= info.minPlayers() && size <= info.maxPlayers(),
                "人数应在 " + info.minPlayers() + "–" + info.maxPlayers() + " 之间");
    }

    public Player join(Room<S> r, String key, Input input, long now) {
        var old = r.member(key);
        if (old != null) return old;
        require("lobby".equals(r.phase), "此房间已经开局");
        require(r.players.size() < r.size, "房间已满");
        String name = input.label("name", game.nameLimit());
        require(r.players.stream().noneMatch(p -> p.name.equalsIgnoreCase(name)), "已有同名玩家");
        var p = add(r, key, name, false);
        lobby(r, now);
        return p;
    }

    private Player add(Room<S> r, String key, String name, boolean bot) {
        int seat = 1;
        while (r.at(seat) != null) seat++;
        var p = new Player(seat, name, key, bot);
        r.players.add(p);
        r.players.sort(Comparator.comparingInt(x -> x.seat));
        return p;
    }

    private void fill(Room<S> r, long now) {
        if (r.players.size() == r.size) return;
        for (String name : game.botNames()) {
            if (r.players.size() == r.size) break;
            if (r.players.stream().noneMatch(p -> p.name.equalsIgnoreCase(name)))
                add(r, null, name, true);
        }
        require(r.players.size() == r.size, "电脑玩家不足");
        lobby(r, now);
    }

    private void lobby(Room<S> r, long now) {
        r.enter("lobby", now);
        r.gameId = null;
        r.players.forEach(p -> p.ready = p.bot);
    }

    private void begin(Room<S> r, long now) {
        r.gameId = UUID.randomUUID().toString();
        if (r.practice) r.at(1).ready = true;
        game.begin(r, now);
    }

    private boolean ready(Room<S> r, Predicate<Player> online) {
        return "lobby".equals(r.phase) && r.players.size() == r.size
                && r.players.stream().allMatch(p -> p.ready && (p.bot || online.test(p)));
    }

    public void act(Room<S> r, Player p, Input a, Predicate<Player> online, long now) {
        require(r.players.contains(p) && !p.bot, "你已不在这个房间");
        require(r.stage.equals(a.text("stage")), "操作已过期，请查看最新牌桌");
        game.validateCommand(a);
        String type = a.text("type");
        if ("chat".equals(type)) {
            require(game.canChat(r, p), "当前阶段不能发送文字");
            String text = a.label("text", game.chatLength());
            r.messages.add(new Room.Message(UUID.randomUUID().toString(), p.seat, p.name, text, game.finalChat(r)));
            if (r.messages.size() > game.chatHistory()) r.messages.removeFirst();
        } else if ("lobby".equals(r.phase)) {
            lobbyMove(r, p, type, a, online, now);
        } else if (r.finished()) {
            require(p.seat == r.host && "rematch".equals(type), "请等待房主再开");
            if (game.dropOfflineOnRematch()) r.players.removeIf(x -> !x.bot && !online.test(x));
            r.messages.clear();
            r.state = game.reset(r);
            lobby(r, now);
            if (r.practice) begin(r, now);
        } else {
            game.move(r, p, a, online, now);
        }
    }

    private void lobbyMove(Room<S> r, Player p, String type, Input a, Predicate<Player> online, long now) {
        if ("ready".equals(type)) {
            p.ready = a.flag("ready");
            return;
        }
        require(p.seat == r.host || "leave".equals(type), "仅房主可操作");
        switch (type) {
            case "leave", "kick" -> {
                Player target = "leave".equals(type) ? p : r.at(a.number("seat"));
                require(target != null && (target != p || "leave".equals(type)), "无法移除此座位");
                r.players.remove(target);
                if (target.seat == r.host) {
                    r.host = r.players.stream().filter(x -> !x.bot)
                            .min(Comparator.comparing(online.negate()::test)).map(x -> x.seat).orElse(0);
                }
                lobby(r, now);
            }
            case "fill" -> fill(r, now);
            case "start" -> {
                require(ready(r, online), "请等待全员到齐并准备");
                begin(r, now);
            }
            default -> {
                if (a.fields().containsKey("size")) {
                    int size = a.number("size");
                    checkSize(size);
                    require(r.players.stream().allMatch(x -> x.seat <= size), "请先移除超出人数的座位");
                }
                game.configure(r, a);
                lobby(r, now);
            }
        }
    }

    public Object identity(Room<S> r, Player p, Input a) {
        require(r.players.contains(p) && r.gameId != null, "当前没有可查看的身份");
        require(a.fields().containsKey("gameId") ? r.gameId.equals(a.text("gameId"))
                : r.stage.equals(a.text("stage")), "对局已更新，请重新翻牌");
        return game.identity(r, p);
    }

    public Map<String, Object> project(Room<S> r, Player p, Predicate<Player> online, long now) {
        require(r.players.contains(p));
        var v = new LinkedHashMap<>(game.view(r, p, online, now));
        v.put("game", r.game);
        v.put("gameId", r.gameId);
        v.put("code", r.code);
        v.put("size", r.size);
        v.put("practice", r.practice);
        v.put("host", r.host);
        v.put("me", p.seat);
        v.put("rev", r.rev);
        v.put("phase", r.phase);
        v.put("stage", r.stage);
        v.put("since", r.since);
        v.put("now", now);
        v.put("canStart", ready(r, online));
        v.put("canSpeak", game.canChat(r, p));
        v.put("canTransmit", game.canTransmit(r, p, now));
        v.put("messages", r.messages.stream().map(m -> Map.of("id", m.id(), "seat", m.seat(),
                "name", m.name(), "text", m.text(), "final", m.finale())).toList());
        v.put("players", r.players.stream().map(x -> {
            var seat = new LinkedHashMap<String, Object>();
            seat.put("seat", x.seat);
            seat.put("name", x.name);
            seat.put("bot", x.bot);
            seat.put("ready", x.ready);
            seat.put("online", x.bot || online.test(x));
            if ("end".equals(r.phase)) seat.put("role", game.revealedRole(r, x.seat));
            return seat;
        }).toList());
        return v;
    }

    public Map<String, Object> projectActive(Room<S> r, Player p, Predicate<Player> online, long now) {
        var view = project(r, p, online, now);
        Object self = game.privateView(r, p, now);
        if (self != null) view.put("self", self);
        return view;
    }
}
