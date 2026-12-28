package io.github.clogd;

import java.util.List;

/**
 * Spans as values, innermost first, for adapters whose spans are not kept elsewhere and for tests.
 *
 * @param spans the spans, innermost first
 */
public record SpanList(List<Span> spans) implements Spans {
    public SpanList {
        spans = List.copyOf(spans);
    }

    /** Spans, innermost first. */
    public static SpanList of(Span... spans) {
        return new SpanList(List.of(spans));
    }

    @Override
    public List<String> names() {
        return spans.stream().map(Span::name).toList();
    }

    /** A field of the span at depth: the whole key first, then a dotted path through nested maps. */
    @Override
    public Object field(int depth, String path) {
        if (depth < 0 || depth >= spans.size()) {
            return LogRecord.MISSING;
        }
        return LogRecord.dig(spans.get(depth).fields(), path);
    }
}
