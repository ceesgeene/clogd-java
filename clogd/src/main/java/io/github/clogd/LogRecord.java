package io.github.clogd;

import java.util.Map;
import java.util.Optional;

/**
 * One log record, as an adapter presents it to a filter. Named so that it never shadows {@code java.lang.Record}.
 */
public interface LogRecord {
    /** What {@link #field} returns for a field that is not there; null counts as missing too. */
    Object MISSING = new Object() {
        @Override
        public String toString() {
            return "MISSING";
        }
    };

    /** The channel as the logger gives it; "" for a record without one. */
    String channel();

    /** The severity on the OpenTelemetry scale, 1-24; above 24 counts as 24, below 1 as 1. */
    int level();

    /** The final message, after placeholders are filled in. */
    String message();

    /** The message before placeholders are filled in; empty when the library keeps none, and patterns then match message(). */
    Optional<String> template();

    /**
     * One of the record's own fields, for field filters such as {user.id=5}; MISSING (or null) when absent. A field is
     * data the record carries, never its message or channel. Dotted paths reach nested values. Strings, booleans and
     * numbers can match; other values count as missing.
     */
    Object field(String path);

    /** Looks a dotted path up in nested maps: the whole key first, then each segment. MISSING when absent. */
    static Object dig(Map<?, ?> fields, String path) {
        Object value = fields.get(path);
        if (value != null) {
            return value;
        }
        int dot = path.indexOf('.');
        if (dot < 0 || !(fields.get(path.substring(0, dot)) instanceof Map<?, ?> inner)) {
            return MISSING;
        }
        return dig(inner, path.substring(dot + 1));
    }
}
