package io.github.clogd;

/** What a LogRecord implements to give its spans, for the Spans profile. Without it, span blocks never match. */
public interface HasSpans {
    /** The spans around the record; null for none. */
    Spans spans();
}
