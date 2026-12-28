package io.github.clogd;

/** Which regular expressions field filters and patterns accept. Set in code, never by a variable. */
public enum Dialect {
    /**
     * The RE2-compatible subset, what RE2 and PCRE read the same way, translated to java.util.regex so it reads as in
     * the other implementations. A pattern outside it is E_INVALID_REGEX. The default.
     */
    PORTABLE,
    /**
     * java.util.regex as is, with no subset check or translation: only a pattern it cannot compile is
     * E_INVALID_REGEX. Config.lint() reports a pattern outside the subset as W_NONPORTABLE_REGEX.
     */
    NATIVE
}
