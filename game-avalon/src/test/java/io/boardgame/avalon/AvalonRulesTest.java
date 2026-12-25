package io.boardgame.avalon;

import io.boardgame.core.Invalid;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.stream.IntStream;

import static io.boardgame.avalon.AvalonRules.*;
import static org.junit.jupiter.api.Assertions.*;

class AvalonRulesTest {
    @ParameterizedTest
    @CsvSource({"5,2,23233", "6,2,23434", "7,3,23344", "8,3,34455", "9,3,34455", "10,4,34455"})
    void teamsAndRoles(int size, int red, String teams) {
        var deck = Config.recommended(size).deck(size);
        assertEquals(size, deck.size());
        assertEquals(red, deck.stream().filter(AvalonRules::red).count());
        assertEquals(1, deck.stream().filter("merlin"::equals).count());
        IntStream.rangeClosed(1, 5).forEach(q -> {
            assertEquals(teams.charAt(q - 1) - '0', teamSize(size, q));
            assertEquals(size >= 7 && q == 4 ? 2 : 1, threshold(size, q));
        });
    }

    @Test void rejectIllegalSettings() {
        assertThrows(Invalid.class, () -> Config.recommended(7).deck(5));
        assertThrows(Invalid.class, () -> new Config(true,false,false,false,false,false).deck(5));
    }
}
