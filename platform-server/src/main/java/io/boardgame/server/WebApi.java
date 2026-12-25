package io.boardgame.server;

import io.boardgame.core.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.NullNode;

import java.io.IOException;
import java.net.*;
import java.util.*;

import static io.boardgame.core.Invalid.require;

@RestController
final class WebApi {
    private final RoomService rooms;
    private final GameRegistry games;
    private final ObjectMapper json;
    private final RequestGuard guard;
    private final boolean lan;
    private final String publicOrigin;

    WebApi(RoomService rooms, GameRegistry games, ObjectMapper json, RequestGuard guard,
           @Value("${platform.lan}") boolean lan, @Value("${platform.public-origin:}") String publicOrigin) {
        this.rooms = rooms;
        this.games = games;
        this.json = json;
        this.guard = guard;
        this.lan = lan;
        this.publicOrigin = publicOrigin;
    }

    @GetMapping(value = "/r/{code:[0-9]{6}}", produces = MediaType.TEXT_HTML_VALUE)
    ClassPathResource invitation() { return new ClassPathResource("static/index.html"); }

    @GetMapping("/health")
    Map<String, Object> health() {
        // The existing LAN voice client checks the RoundTable protocol version.
        return Map.of("ok", true, "app", games.get(null).game().info().id(), "lan", lan,
                "version", "1.4.1", "backend", "boardgame-platform-java");
    }

    @GetMapping("/api/games")
    List<Game.Info> games() { return games.catalog(); }

    @GetMapping("/api/session")
    Map<String, Object> session(HttpServletRequest req, HttpServletResponse res) throws SocketException {
        Sessions.open(req, res);
        if (!publicOrigin.isEmpty())
            return Map.of("public", true, "lan", true, "local", List.of(publicOrigin));
        List<String> local = lan ? NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                .filter(a -> a instanceof Inet4Address && a.isSiteLocalAddress())
                .map(a -> req.getScheme() + "://" + a.getHostAddress() + ":" + req.getLocalPort())
                .distinct().toList() : List.of();
        return Map.of("lan", lan, "local", local);
    }

    @GetMapping(value = "/api/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<StreamingResponseBody> events(HttpServletRequest req, HttpServletResponse res, @RequestParam String room,
            @RequestParam String window, @RequestParam(defaultValue = "") String replace) {
        var stream = rooms.subscribe(room, Sessions.key(req), window, replace);
        return ResponseEntity.ok().header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM).body(out -> stream.writeTo(out, res));
    }

    @PostMapping(value = "/api/{route:create|join|recover|identity|act|listen|voice}",
                 consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    Object command(@PathVariable String route, HttpServletRequest req) throws IOException {
        String key = Sessions.key(req);
        byte[] body = req.getInputStream().readNBytes(4097);
        require(body.length <= 4096, "请求内容过长");
        Map<String, Object> fields;
        try {
            fields = json.readValue(body, new TypeReference<>() {});
        } catch (JacksonException ex) {
            throw new Invalid("请求须为 JSON 对象");
        }
        require(fields != null, "请求须为 JSON 对象");
        if (route.equals("voice")) require(guard.allow("mic:" + key, 160), "语音发送过快");
        if (route.equals("act") && "chat".equals(fields.get("type")))
            require(guard.allow("chat:" + key, 8), "发言太快了，稍等一下");
        Object value = rooms.request(route, key, new Input(fields));
        return value == null ? NullNode.getInstance() : value;
    }

    @ExceptionHandler(Invalid.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(Invalid error) { return Map.of("error", error.getMessage()); }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    Map<String, String> unavailable(IllegalStateException error) {
        return Map.of("error", "服务暂时不可用，请稍后核对牌桌状态");
    }
}
