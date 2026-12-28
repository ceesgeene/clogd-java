package io.github.clogd;

/** One of the spec's conformance profiles. */
public enum Profile {
    /** Levels, channels, globs, groups, sections, sinks, context. */
    CORE,
    /** Field blocks {…}, comparisons, vetoes with blocks. */
    FIELDS,
    /** Pattern items, directive patterns, /regex, include and exclude. */
    PATTERNS,
    /** Span blocks […]. */
    SPANS;

    /** Whether this build of the library has the profile. */
    public boolean implemented() {
        return switch (this) {
            case CORE -> true;
            case FIELDS -> Extensions.fieldFilters != null;
            case PATTERNS -> Extensions.template != null;
            case SPANS -> Extensions.span != null;
        };
    }
}
