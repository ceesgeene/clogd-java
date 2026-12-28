package io.github.clogd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LevelsTest {
    @Test
    void names() {
        assertEquals("my_sink", Names.key(" My-Sink "));
        assertEquals("MY_SINK", Names.env("my-sink"));
        assertTrue(Names.valid("my_sink2"));
        for (String bad : List.of("my__sink", "_sink", "sink_", "2sink")) {
            assertFalse(Names.valid(bad), bad);
        }
    }

    @Test
    void levels() {
        Levels levels = new Levels(Map.of("verbose", 7));
        Map.of("Warn", 13, "FATAL", 21, "verbose", 7, "all", 1, "none", 25)
                .forEach((name, want) -> assertEquals(want.intValue(), levels.severity(name).getAsInt(), name));
        assertTrue(levels.severity("loud").isEmpty());
        assertEquals("warning", levels.name(14));
        assertEquals(17, Level.ceiling(13));
        assertEquals(5, new Levels().severity("debug").getAsInt());
    }

    @Test
    void invalidCustomLevels() {
        for (Map<String, Integer> bad : List.of(Map.of("info", 9), Map.of("2x", 5), Map.of("loud", 30))) {
            assertThrows(IllegalArgumentException.class, () -> new Levels(bad));
        }
    }

    @Test
    void level() {
        assertEquals(Optional.of(Level.WARNING), Level.fromName("WARN"));
        assertTrue(Level.fromName("loud").isEmpty());
        assertEquals(Level.WARNING, Level.band(14));
        assertEquals(Level.OFF, Level.band(99));
        assertEquals(Level.TRACE, Level.band(-3));
        assertEquals("emergency", Level.EMERGENCY.toString());
    }
}
