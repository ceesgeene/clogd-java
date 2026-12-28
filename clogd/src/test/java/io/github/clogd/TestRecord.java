package io.github.clogd;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** A record with map fields; it counts field lookups so tests can see the fast path. */
class TestRecord implements LogRecord {
    private final String channel;
    private final int level;
    private String template;
    private String message = "";
    final Map<String, Object> fields = new HashMap<>();
    int lookups;

    TestRecord(String channel, int level) {
        this.channel = channel;
        this.level = level;
    }

    static TestRecord rec(String channel, Level level) {
        return new TestRecord(channel, level.severity());
    }

    TestRecord field(String name, Object value) {
        fields.put(name, value);
        return this;
    }

    TestRecord template(String template) {
        this.template = template;
        return this;
    }

    TestRecord message(String message) {
        this.message = message;
        return this;
    }

    @Override
    public String channel() {
        return channel;
    }

    @Override
    public int level() {
        return level;
    }

    @Override
    public String message() {
        return message;
    }

    @Override
    public Optional<String> template() {
        return Optional.ofNullable(template);
    }

    @Override
    public Object field(String path) {
        lookups++;
        return LogRecord.dig(fields, path);
    }

    /** A record with spans. */
    static final class WithSpans extends TestRecord implements HasSpans {
        private final SpanList spans;

        WithSpans(String channel, Level level, Span... spans) {
            super(channel, level.severity());
            this.spans = SpanList.of(spans);
        }

        @Override
        public Spans spans() {
            return spans;
        }
    }

    static Config load(Map<String, String> env) {
        return Config.builder().env(env).build();
    }

    static Filter filter(Config config, String sink) {
        return config.filter(sink).orElseThrow(() -> new AssertionError("no filter for " + sink));
    }

    static boolean allows(Config config, String sink, LogRecord record) {
        return config.filter(sink).map(f -> f.allows(record)).orElse(false);
    }

    static java.util.List<String> codes(Config config) {
        return config.diagnostics().stream().map(d -> d.code().code()).toList();
    }
}
