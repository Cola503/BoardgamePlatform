package io.boardgame.server;

import io.boardgame.core.*;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import static io.boardgame.core.Invalid.require;

@Service
final class RoomService {
    private static final Logger LOG = LoggerFactory.getLogger(RoomService.class);
    private static final Pattern CODE = Pattern.compile("[0-9]{6}");
    private static final Pattern WINDOW = Pattern.compile("[a-f0-9]{32}");
    private final SecureRandom random = new SecureRandom();
    private final Map<String, LiveRoom<?>> rooms = new ConcurrentHashMap<>();
    private final GameRegistry games;
    private final SqliteRooms store;
    private final ObjectMapper json;
    private final Clock clock;

    RoomService(GameRegistry games, SqliteRooms store, ObjectMapper json, Clock clock) {
        this.games = games;
        this.store = store;
        this.json = json;
        this.clock = clock;
        for (var row : store.load()) {
            var table = new LiveRoom<>(games.get(row.game()), store, json, clock);
            try {
                table.restore(row);
            } catch (IllegalStateException failure) {
                LOG.error("snapshot.restore.failed game={} version={} rev={} error={}",
                        row.game(), row.version(), row.rev(), failure.getClass().getSimpleName());
                throw failure;
            }
            if (!table.tick()) rooms.put(row.code(), table);
        }
        LOG.info("rooms.loaded count={} enabled={}", rooms.size(), games.catalog().stream().map(Game.Info::id).toList());
    }

    private synchronized Object create(String key, Input a) {
        var engine = games.forCreation(a.fields().containsKey("game") ? a.text("game") : null);
        for (int i = 0; i < 100; i++) {
            String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
            if (rooms.containsKey(code)) continue;
            var table = new LiveRoom<>(engine, store, json, clock);
            var view = table.create(code, key, a);
            rooms.put(code, table);
            return view;
        }
        throw new Invalid("暂无可用房间码，请稍后再试");
    }

    Object request(String route, String key, Input a) {
        if (route.equals("create")) return create(key, a);
        String code = a.text("code");
        require(CODE.matcher(code).matches(), "请输入 6 位房间码");
        var table = rooms.get(code);
        if (route.equals("recover") && table == null) return null;
        require(table != null, "找不到这个房间，请核对房间码");
        var result = table.request(route, key, a);
        if (table.deleted()) rooms.remove(code, table);
        return result;
    }

    EventStream subscribe(String code, String key, String window, String replace) {
        require(CODE.matcher(code).matches(), "请输入 6 位房间码");
        require(WINDOW.matcher(window).matches(), "无效的窗口标识");
        var table = rooms.get(code);
        return table == null ? EventStream.notice("gone", "{}") : table.subscribe(key, window, replace);
    }

    @Scheduled(fixedDelay = 150)
    void tick() {
        rooms.forEach((code, table) -> {
            try {
                if (table.tick()) rooms.remove(code, table);
            } catch (RuntimeException e) {
                table.timerFailed(e);
            }
        });
    }

    @PreDestroy void stop() { rooms.values().forEach(LiveRoom::stop); }
}
