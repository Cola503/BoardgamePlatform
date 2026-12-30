package io.boardgame.server;

import io.boardgame.core.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.*;
import java.util.regex.Pattern;

import static io.boardgame.core.Invalid.require;

/**
 * Commands, timers and connection changes serialize on this object, one per room.
 * All mutations use an independent draft. The database commit precedes publication.
 */
final class LiveRoom<S> {
    private static final Logger LOG = LoggerFactory.getLogger(LiveRoom.class);
    // Ephemeral correlation only. A log must never double as an invitation or seat credential.
    private final String trace = UUID.randomUUID().toString().substring(0, 12);
    private long retryLogAfter;
    private static final Pattern FRAME = Pattern.compile("[A-Za-z0-9+/]{3414}==");
    private final RoomEngine<S> engine;
    private final Game<S> game;
    private final SqliteRooms store;
    private final ObjectMapper json;
    private final Clock clock;
    private final JavaType type;
    private final Map<String, EventStream> streams = new HashMap<>();
    private Room<S> room;
    private byte[] committed;
    private Long expiresAt;
    private boolean expiryPending;
    private Long hostAway;
    private long deadline = Long.MAX_VALUE;
    private boolean deleted;

    LiveRoom(RoomEngine<S> engine, SqliteRooms store, ObjectMapper json, Clock clock) {
        this.engine = engine;
        this.game = engine.game();
        this.store = store;
        this.json = json;
        this.clock = clock;
        this.type = json.getTypeFactory().constructParametricType(Room.class, game.stateType());
    }

    void restore(SqliteRooms.Row row) {
        if (row.version() != game.snapshotVersion())
            throw new IllegalStateException("Unsupported snapshot version " + row.version() + " for " + game.info().id());
        committed = row.snapshot();
        try {
            room = json.readValue(committed, type);
        } catch (tools.jackson.core.JacksonException error) {
            // A decoder exception may quote raw snapshot fields.
            throw new IllegalStateException("Unreadable " + game.info().id() + " snapshot, version " + row.version());
        }
        if (!room.game.equals(row.game()) || !room.code.equals(row.code()) || room.rev != row.rev())
            throw new IllegalStateException("Room snapshot metadata mismatch");
        expiresAt = row.expiresAt();
        if (expiresAt == null) setExpiry(clock.millis() + game.idleLimit().toMillis());
        deadline = game.deadline(room);
        LOG.debug("room.restored trace={} game={} phase={} rev={}", trace, room.game, room.phase, room.rev);
    }

    Map<String, Object> create(String code, String key, Input input) {
        var created = engine.create(code, key, input, clock.millis());
        commit(created, "create");
        return project(room.member(key), false);
    }

    private Room<S> draft() {
        Room<S> draft = json.readValue(committed, type);
        draft.messages = new ArrayList<>(room.messages);
        return draft;
    }

    private void commit(Room<S> next, String trigger) {
        long started = System.nanoTime();
        if (next.host == 0) {
            remove("empty");
            return;
        }
        next.rev++;
        byte[] bytes = json.writeValueAsBytes(next);
        Long expiry = streams.isEmpty() ? clock.millis() + game.idleLimit().toMillis() : null;
        try {
            store.save(next, game.snapshotVersion(), expiry, bytes);
        } catch (IllegalStateException failure) {
            logFailure("snapshot.save", next, failure);
            throw failure;
        }
        Room<S> prior = room;
        room = next;
        if (prior != null && game.roomVoice(prior) && !game.roomVoice(next))
            streams.values().forEach(stream -> stream.listening = false);
        committed = bytes;
        expiresAt = expiry;
        expiryPending = false;
        deadline = game.deadline(room);
        if (prior == null || !prior.stage.equals(room.stage) || prior.host != room.host) {
            boolean milestone = prior == null || prior.host != room.host || !Objects.equals(prior.gameId, room.gameId)
                    || room.finished();
            (milestone ? LOG.atInfo() : LOG.atDebug()).log(
                    "room.committed trace={} game={} phase={} -> {} rev={} host={} seats={} trigger={} writeMs={}",
                    trace, room.game, prior == null ? "new" : prior.phase, room.phase, room.rev, room.host,
                    room.players.size(), trigger, (System.nanoTime() - started) / 1_000_000);
        }
        broadcast();
    }

    private void setExpiry(Long expiry) {
        try {
            store.expiry(room, expiry);
        } catch (IllegalStateException failure) {
            logFailure("snapshot.expiry", room, failure);
            throw failure;
        }
        expiresAt = expiry;
        expiryPending = false;
    }

    private boolean online(Player player) {
        if (player.bot) return true;
        var stream = streams.get(player.key);
        return stream != null && stream.active();
    }

    private Map<String, Object> project(Player player, boolean active) {
        long now = clock.millis();
        var v = active ? engine.projectActive(room, player, this::online, now)
                : engine.project(room, player, this::online, now);
        if (game.info().voice()) {
            v.put("listeners", room.players.stream().filter(p -> !p.bot && online(p) && streams.get(p.key).listening)
                    .map(p -> p.seat).toList());
        }
        return v;
    }

    private void broadcast() {
        streams.entrySet().removeIf(entry -> {
            if (room.member(entry.getKey()) != null) return false;
            entry.getValue().end("gone", "{}");
            return true;
        });
        if (streams.isEmpty() || online(room.at(room.host))) hostAway = null;
        else if (hostAway == null) hostAway = clock.millis();
        for (var entry : streams.entrySet()) {
            if (entry.getValue().active())
                entry.getValue().send(json.writeValueAsString(project(room.member(entry.getKey()), true)));
        }
    }

    synchronized EventStream subscribe(String key, String window, String replace) {
        long now = clock.millis();
        if (expired(now) || room.member(key) == null) return EventStream.notice("gone", "{}");
        var old = streams.get(key);
        if (old != null && old.active() && !old.window.equals(window) && !old.window.equals(replace))
            return EventStream.notice("occupied", old.window);
        // On resume, settle just one overdue decision before emitting the first frame.
        if (game.settleOnResume() && streams.isEmpty() && now >= deadline) {
            LOG.debug("room.resuming trace={} phase={} overdueMs={}", trace, room.phase, now - deadline);
            advance(now, "resume");
        }
        if (expiresAt != null) setExpiry(null);
        var current = new EventStream(window, stream -> disconnect(key, stream));
        streams.put(key, current);
        if (old != null) {
            old.end("replaced", "{}");
            LOG.debug("stream.replaced trace={} rev={}", trace, room.rev);
        }
        broadcast();
        return current;
    }

    private synchronized void disconnect(String key, EventStream stream) {
        if (!streams.remove(key, stream)) return;
        if (streams.isEmpty()) {
            long cutoff = clock.millis() + game.idleLimit().toMillis();
            try {
                setExpiry(cutoff);
            } catch (IllegalStateException logged) {
                // The socket is already gone. Enforce the original cutoff while the timer retries the write.
                expiresAt = cutoff;
                expiryPending = true;
            }
        }
        broadcast();
    }

    synchronized Object request(String route, String key, Input a) {
        long now = clock.millis();
        if (expired(now)) {
            if (route.equals("recover")) return null;
            throw new Invalid("房间已关闭，请重新开房");
        }
        if (a.fields().containsKey("game")) require(room.game.equals(a.text("game")), "房间与游戏不匹配");
        Player player = room.member(key);
        if (route.equals("recover")) return player == null ? null : project(player, false);
        if (route.equals("join")) {
            if (player == null) {
                var next = draft();
                player = engine.join(next, key, a, now);
                commit(next, "join");
            }
            return project(player, false);
        }
        require(player != null, "你已不在这个房间");
        var source = streams.get(key);
        require(source != null && source.active() && source.window.equals(a.fields().get("window")),
                "此页面未连接或座位已被其他窗口接管");
        return switch (route) {
            case "identity" -> engine.identity(room, player, a);
            case "act" -> {
                var next = draft();
                engine.act(next, next.member(key), a, this::online, now);
                commit(next, "act");
                yield deleted || room.member(key) == null ? null : project(room.member(key), source.active());
            }
            case "listen" -> {
                require(game.roomVoice(room));
                source.listening = a.flag("enabled");
                broadcast();
                yield Map.of("ok", true);
            }
            case "voice" -> {
                relay(source, player, a);
                yield Map.of("ok", true);
            }
            default -> throw new Invalid("未知操作");
        };
    }

    private void relay(EventStream source, Player player, Input a) {
        require(source.listening && room.stage.equals(a.text("stage")) &&
                game.canTransmit(room, player, clock.millis()), "当前不能开麦");
        String pcm = a.text("pcm");
        require(FRAME.matcher(pcm).matches(), "语音帧无效");
        Object seq = a.fields().get("seq");
        require((seq instanceof Integer || seq instanceof Long) && ((Number) seq).longValue() >= 0 &&
                ((Number) seq).longValue() <= 9_007_199_254_740_991L, "语音序号无效");
        String event = json.writeValueAsString(Map.of("seat", player.seat, "stage", room.stage, "seq", seq, "pcm", pcm));
        for (var other : streams.values())
            if (other != source && other.listening) other.voice(event);
    }

    private boolean expired(long now) {
        if (!deleted && streams.isEmpty() && expiresAt != null && expiresAt <= now) remove("expired");
        return deleted;
    }

    private void advance(long now, String trigger) {
        var next = draft();
        game.tick(next, now);
        commit(next, trigger);
    }

    synchronized boolean tick() {
        long now = clock.millis();
        if (expired(now)) return true;
        if (streams.isEmpty()) {
            if (expiryPending) setExpiry(expiresAt);
            return false;
        }
        if (streams.values().stream().noneMatch(EventStream::active)) return false;
        if (hostAway != null && now - hostAway >= 60_000) {
            room.players.stream().filter(p -> !p.bot && online(p)).findFirst().ifPresent(newHost -> {
                var next = draft();
                next.host = newHost.seat;
                commit(next, "host-transfer");
            });
        }
        if (now >= deadline) advance(now, "timer");
        return false;
    }

    synchronized void timerFailed(RuntimeException error) {
        logFailure("timer", room, error);
    }

    /** The same failed write may be retried by the 150 ms scheduler. Log once per interval. */
    private void logFailure(String operation, Room<S> state, RuntimeException error) {
        long now = clock.millis();
        if (now < retryLogAfter) return;
        retryLogAfter = now + 30_000;
        Throwable cause = error.getCause() == null ? error : error.getCause();
        LOG.error("room.failed operation={} trace={} game={} phase={} rev={} error={}",
                operation, trace, game.info().id(), state.phase, state.rev, cause.getClass().getSimpleName());
    }

    private void remove(String reason) {
        try {
            store.delete(room);
        } catch (IllegalStateException failure) {
            logFailure("snapshot.delete", room, failure);
            throw failure;
        }
        deleted = true;
        LOG.info("room.closed trace={} game={} phase={} rev={} reason={}", trace, room.game, room.phase, room.rev, reason);
        streams.values().forEach(s -> s.end("gone", "{}"));
        streams.clear();
    }

    synchronized boolean deleted() { return deleted; }

    synchronized void stop() {
        if (deleted) return;
        if (expiryPending) setExpiry(expiresAt);
        if (streams.isEmpty()) return;
        setExpiry(clock.millis() + game.idleLimit().toMillis());
        streams.values().forEach(s -> s.end(null, ""));
        streams.clear();
    }
}
