package io.github.clogd;

import java.util.List;

/**
 * What the extended profiles add. Each profile's class registers its part when it loads; without it, the profile's
 * syntax gives E_UNSUPPORTED.
 */
final class Extensions {
    /** Parses the filters of one field block {…} (text, block, variable); null after a reported error. */
    interface FieldFilters {
        List<Condition> parse(String text, String block, String variable, ProfileSet ps, Diagnostics d);
    }

    /** Parses the text of one span block […]; null after a reported error. */
    interface SpanBlock {
        Condition parse(String text, String variable, ProfileSet ps, Diagnostics d);
    }

    /**
     * A condition on the record's template: it matches regex, or with negate it does not. Null after E_INVALID_REGEX.
     */
    interface Template {
        Condition create(String regex, boolean negate, String variable, ProfileSet ps, Diagnostics d);
    }

    /** Reads one or more "~P" or "!~P"; null after a reported error. */
    interface Patterns {
        List<Parser.Pattern> read(String text, String variable, Diagnostics d);
    }

    // No initializers: the profile classes set them while this class initializes.
    static volatile FieldFilters fieldFilters;
    static volatile SpanBlock span;
    static volatile Template template;
    static volatile Patterns patterns;

    static {
        for (String profile : List.of("FieldProfile", "PatternProfile", "SpanProfile")) {
            try {
                Class.forName(Extensions.class.getPackageName() + "." + profile, true, Extensions.class.getClassLoader());
            } catch (ClassNotFoundException e) {
                // this build does not have the profile
            }
        }
    }

    private Extensions() {}
}
