package io.github.clogd;

import java.util.List;

/** The spans around a record, innermost first (depth 0). Fields are looked up one at a time. */
public interface Spans {
    /** The span names, innermost first; names may repeat. */
    List<String> names();

    /** A field of the span at depth; LogRecord.MISSING (or null) when absent. */
    Object field(int depth, String path);
}
