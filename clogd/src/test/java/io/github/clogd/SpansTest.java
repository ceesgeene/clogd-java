package io.github.clogd;

import static io.github.clogd.TestRecord.allows;
import static io.github.clogd.TestRecord.load;
import static io.github.clogd.TestRecord.rec;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SpansTest {
    @Test
    void fieldAndSpanBlocksAreAnded() {
        Config config = load(Map.of("LOG_STDERR", "warning, app[request{user=5}]{action=save}=debug"));
        TestRecord both = new TestRecord.WithSpans("app", Level.DEBUG, new Span("request", Map.of("user", 5)))
                .field("action", "save");
        TestRecord noSpan = rec("app", Level.DEBUG).field("action", "save");
        TestRecord otherUser = new TestRecord.WithSpans("app", Level.DEBUG, new Span("request", Map.of("user", "6")))
                .field("action", "save");
        assertTrue(allows(config, "stderr", both));
        assertFalse(allows(config, "stderr", noSpan));
        assertFalse(allows(config, "stderr", otherUser));
    }

    @Test
    void repeatedSpanNamesKeepTheirOwnFields() {
        Config config = load(Map.of("LOG_STDERR", "warning, [request{user=5}]=debug"));
        TestRecord record = new TestRecord.WithSpans("app", Level.DEBUG,
                new Span("request", Map.of("user", "6")), new Span("request", Map.of("user", "5")));
        assertTrue(allows(config, "stderr", record));
    }

    @Test
    void aSpanList() {
        SpanList spans = SpanList.of(new Span("outer", Map.of("http", Map.of("status", 500))), new Span("inner", Map.of()));
        assertEquals(List.of("outer", "inner"), spans.names());
        assertEquals(500, spans.field(0, "http.status"));
        assertSame(LogRecord.MISSING, spans.field(1, "x"));
        assertSame(LogRecord.MISSING, spans.field(2, "x"));
    }
}
