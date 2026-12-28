package io.github.clogd;

/** What build() does with a configuration that has errors (E_ diagnostics). */
public enum OnError {
    /** Refuse the configuration: build() throws ConfigException with every diagnostic. The default. */
    THROW,
    /**
     * Drop what is invalid, but build no sink that would lose a filter that keeps records out: a veto, a pattern item,
     * the /regex suffix, an include or exclude variable.
     */
    BLOCK,
    /** Drop what is invalid and build every sink; diagnostics are the only trace. */
    DROP
}
