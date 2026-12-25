package io.boardgame.server;

import jakarta.servlet.http.HttpServletResponse;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** The servlet writes on a virtual thread. A slow browser cannot hold a room lock. */
final class EventStream {
    private record Frame(String body, boolean last) {}
    private final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(32);
    private final Consumer<EventStream> disconnected;
    final String window;
    boolean listening;
    private volatile boolean closed;

    EventStream(String window, Consumer<EventStream> disconnected) {
        this.window = window;
        this.disconnected = disconnected;
    }

    static EventStream notice(String event, String data) {
        var stream = new EventStream("", streamToClose -> {});
        stream.end(event, data);
        return stream;
    }

    void send(String json) {
        if (!closed && !queue.offer(new Frame("data: " + json + "\n\n", false))) {
            // Drop queued snapshots and let EventSource reconnect for a fresh projection.
            end(null, "");
        }
    }

    void voice(String json) {
        if (!closed && queue.size() < 8) queue.offer(new Frame("event: voice\ndata: " + json + "\n\n", false));
    }

    void end(String event, String data) {
        closed = true;
        queue.clear();
        queue.offer(new Frame(event == null ? "" : "event: " + event + "\ndata: " + data + "\n\n", true));
    }

    boolean active() { return !closed; }

    void writeTo(OutputStream out, HttpServletResponse response) {
        try {
            out.write("retry: 1500\n\n".getBytes(StandardCharsets.UTF_8));
            while (true) {
                var frame = queue.poll(10, TimeUnit.SECONDS);
                String data = frame == null ? ": keep-alive\n\n" : frame.body;
                out.write(data.getBytes(StandardCharsets.UTF_8));
                // Spring MVC wraps this OutputStream to suppress flush(). SSE needs every frame immediately.
                response.flushBuffer();
                if (frame != null && frame.last) return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // Browser tab closed or the network dropped.
        } finally {
            closed = true;
            disconnected.accept(this);
        }
    }
}
