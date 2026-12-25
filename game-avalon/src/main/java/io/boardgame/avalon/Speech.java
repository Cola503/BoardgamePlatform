package io.boardgame.avalon;

import io.boardgame.core.Room;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.IntStream;

import static io.boardgame.avalon.AvalonState.*;

final class Speech {
    private static final Map<String, List<Clip>> CLIPS = load();

    // Offsets and subtitles extracted from the supplied RoundTable/public/remarks.js.
    private static Map<String, List<Clip>> load() {
        var clips = new HashMap<String, List<Clip>>();
        var input = Objects.requireNonNull(Speech.class.getResourceAsStream("/avalon-remarks.tsv"));
        try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            reader.lines().forEach(line -> {
                String[] parts = line.split("\\t", 4);
                clips.computeIfAbsent(parts[0], k -> new ArrayList<>())
                        .add(new Clip(parts[3], Double.parseDouble(parts[1]), Double.parseDouble(parts[2])));
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return clips;
    }

    static Floor turn(Room<AvalonState> room, int index, long now) {
        var s = room.state;
        var queue = IntStream.range(0, room.size).map(i -> (s.leader - 1 + i) % room.size + 1).boxed().toList();
        int seat = queue.get(index);
        long until = now + s.seconds * 1000L;
        if (!room.at(seat).bot) return new Floor(seat, queue, index, s.seconds, until, null, null);
        String group = s.denied != 0 ? "denied" : s.results.isEmpty() ? "first"
                : s.results.getLast().success() ? "success" : "failure";
        var lines = CLIPS.get(group);
        var clip = lines.get((index + s.history.size() * 3) % lines.size());
        long passAt = Math.min(until, now + (long) Math.ceil(clip.seconds() * 1000) + 650);
        return new Floor(seat, queue, index, s.seconds, until, clip, passAt);
    }
}
