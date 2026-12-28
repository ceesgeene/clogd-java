package io.github.clogd;

import java.util.Set;

/** The profiles of one load: the implemented ones, narrowed to the requested ones. */
record ProfileSet(boolean fields, boolean patterns, boolean spans, Dialect regex) {
    static ProfileSet select(Set<Profile> requested, Dialect regex) {
        return new ProfileSet(on(Profile.FIELDS, requested), on(Profile.PATTERNS, requested),
                on(Profile.SPANS, requested), regex);
    }

    private static boolean on(Profile p, Set<Profile> requested) {
        return p.implemented() && (requested == null || requested.contains(p));
    }

    boolean has(Profile p) {
        return switch (p) {
            case FIELDS -> fields;
            case PATTERNS -> patterns;
            case SPANS -> spans;
            case CORE -> true;
        };
    }
}
