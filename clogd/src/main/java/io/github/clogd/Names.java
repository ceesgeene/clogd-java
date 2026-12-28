package io.github.clogd;

import java.util.Locale;

/** Sink, group, context and level names: ASCII, compared case-insensitively, "-" and "_" alike. */
final class Names {
    private Names() {}

    /** The canonical form: trimmed, lowercase, "-" as "_". "My-Sink" and "my_sink" give "my_sink". */
    static String key(String name) {
        return Scanner.trim(name).replace('-', '_').toLowerCase(Locale.ROOT);
    }

    /** Whether a canonical key is a valid name: a letter, then letters and digits, single "_" between them. */
    static boolean valid(String key) {
        if (key.isEmpty() || key.charAt(0) < 'a' || key.charAt(0) > 'z') {
            return false;
        }
        boolean underscore = false;
        for (int i = 1; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == '_') {
                if (underscore) {
                    return false;
                }
                underscore = true;
            } else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                underscore = false;
            } else {
                return false;
            }
        }
        return !underscore;
    }

    /** The name as part of a variable name: uppercase, "-" as "_". */
    static String env(String name) {
        return name.replace('-', '_').toUpperCase(Locale.ROOT);
    }
}
