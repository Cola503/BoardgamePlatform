package io.boardgame.server;

import io.boardgame.core.Game;
import io.boardgame.core.Invalid;
import io.boardgame.core.RoomEngine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
final class GameRegistry {
    private final Map<String, RoomEngine<?>> entries = new TreeMap<>();
    private final String defaultGame;
    private final boolean unoCreateEnabled;
    @Value("${platform.ninja-create-enabled:true}")
    private boolean ninjaCreateEnabled = true;

    GameRegistry(List<Game<?>> games, @Value("${platform.default-game}") String defaultGame,
                 @Value("${platform.uno-create-enabled:true}") boolean unoCreateEnabled) {
        this.defaultGame = defaultGame;
        this.unoCreateEnabled = unoCreateEnabled;
        for (Game<?> game : games) {
            String id = game.info().id();
            if (entries.putIfAbsent(id, new RoomEngine<>(game)) != null)
                throw new IllegalStateException("Duplicate game: " + id);
        }
        get(defaultGame);
    }

    RoomEngine<?> get(String id) {
        RoomEngine<?> engine = entries.get(id == null ? defaultGame : id);
        if (engine == null) throw new Invalid("未注册的游戏");
        return engine;
    }

    private boolean enabled(Game.Info info) {
        return switch (info.id()) {
            case "uno" -> unoCreateEnabled;
            case "ninja" -> ninjaCreateEnabled;
            default -> true;
        };
    }

    RoomEngine<?> forCreation(String id) {
        var engine = get(id);
        var info = engine.game().info();
        if (!enabled(info)) throw new Invalid(info.title() + " 暂停新建，请通过原房间码加入");
        return engine;
    }

    List<Game.Info> catalog() {
        return entries.values().stream().map(e -> e.game().info()).filter(this::enabled).toList();
    }
}
