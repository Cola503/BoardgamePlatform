package io.boardgame.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(3)
class EventStreamTest {
    @Test void voiceBacklogLeavesRoomForTheNextTableUpdate() {
        var disconnected = new ArrayList<EventStream>();
        var stream = new EventStream("active", disconnected::add);
        for (int i = 0; i < 20; i++) stream.voice(Integer.toString(i));
        stream.send("latest");
        var out = new ByteArrayOutputStream();
        stream.writeTo(out, new MockHttpServletResponse() {
            @Override public void flushBuffer() {
                if (stream.active() && out.toString(StandardCharsets.UTF_8).contains("data: latest"))
                    stream.end("gone", "{}");
            }
        });
        String events = out.toString(StandardCharsets.UTF_8);
        assertEquals(8, events.lines().filter("event: voice"::equals).count());
        assertTrue(events.endsWith("data: latest\n\nevent: gone\ndata: {}\n\n"));
        assertEquals(java.util.List.of(stream), disconnected);
    }

    @Test void aFullQueueDiscardsStaleViewsBeforeReconnect() {
        var stream = new EventStream("slow", ignored -> {});
        for (int i = 0; i < 32; i++) stream.send("private");
        assertTrue(stream.active());
        stream.send("overflow");
        assertFalse(stream.active());
        stream.send("late");
        var out = new ByteArrayOutputStream();
        stream.writeTo(out, new MockHttpServletResponse());
        assertEquals("retry: 1500\n\n", out.toString(StandardCharsets.UTF_8));
    }

    @Test void aBrokenSocketReleasesTheExactConnection() {
        var disconnected = new ArrayList<EventStream>();
        var stream = new EventStream("tab", disconnected::add);
        stream.writeTo(new OutputStream() {
            @Override public void write(int value) throws IOException { throw new IOException("closed"); }
        }, new MockHttpServletResponse());
        assertFalse(stream.active());
        assertEquals(java.util.List.of(stream), disconnected);
    }
}
