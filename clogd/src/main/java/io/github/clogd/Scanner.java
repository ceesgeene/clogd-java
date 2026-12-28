package io.github.clogd;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds separators outside "[ ]", "{ }" and quotes, and strips comment lines.
 *
 * <p>Every separator in the grammar is ASCII, so indices on UTF-16 units find the same places as on code points.
 */
final class Scanner {
    /** What PHP's trim() removes; the spec trims the same set. */
    static final String WHITESPACE = " \t\n\r\0\u000b";

    private Scanner() {}

    static String trim(String s) {
        return trimRight(trimLeft(s));
    }

    static String trimLeft(String s) {
        int i = 0;
        while (i < s.length() && WHITESPACE.indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        return s.substring(i);
    }

    static String trimRight(String s) {
        int i = s.length();
        while (i > 0 && WHITESPACE.indexOf(s.charAt(i - 1)) >= 0) {
            i--;
        }
        return s.substring(0, i);
    }

    /** Whitespace as in a PCRE \s without the Unicode flag. */
    static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r';
    }

    /** Marks, per character, what is outside brackets and quotes. */
    static boolean[] topLevel(String s) {
        boolean[] mask = new boolean[s.length()];
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quoted && c == '\\' && i + 1 < s.length()) {
                i++; // an escape inside quotes: both characters stay masked
            } else if (c == '"') {
                quoted = !quoted;
            } else if (!quoted && (c == '[' || c == '{')) {
                depth++;
            } else if (!quoted && (c == ']' || c == '}') && depth > 0) {
                depth--;
            } else {
                mask[i] = !quoted && depth == 0;
            }
        }
        return mask;
    }

    /** The trimmed parts between top-level separators; empty parts stay. */
    static List<String> split(String s, char separator) {
        List<String> parts = new ArrayList<>();
        boolean[] top = topLevel(s);
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            if (top[i] && s.charAt(i) == separator) {
                parts.add(trim(s.substring(start, i)));
                start = i + 1;
            }
        }
        parts.add(trim(s.substring(start)));
        return parts;
    }

    /** The non-empty trimmed parts. */
    static List<String> items(String s, char separator) {
        List<String> out = new ArrayList<>();
        for (String p : split(s, separator)) {
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }

    /** The index of the first top-level c, or -1. */
    static int first(String s, char c) {
        boolean[] top = topLevel(s);
        for (int i = 0; i < s.length(); i++) {
            if (top[i] && s.charAt(i) == c) {
                return i;
            }
        }
        return -1;
    }

    /** The index of the last top-level c, or -1. */
    static int last(String s, char c) {
        boolean[] top = topLevel(s);
        for (int i = s.length() - 1; i >= 0; i--) {
            if (top[i] && s.charAt(i) == c) {
                return i;
            }
        }
        return -1;
    }

    /** The text outside brackets and quotes. */
    static String outside(String s) {
        boolean[] top = topLevel(s);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (top[i]) {
                b.append(s.charAt(i));
            }
        }
        return b.toString();
    }

    /** The index of the "[" or "{" that matches a final "]" or "}": the start of a target's last block; -1 when none. */
    static int blockStart(String s) {
        if (!s.endsWith("]") && !s.endsWith("}")) {
            return -1;
        }
        int[] stack = new int[s.length()];
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quoted && c == '\\') {
                i++; // skip the escaped character
            } else if (c == '"') {
                quoted = !quoted;
            } else if (!quoted && (c == '[' || c == '{')) {
                stack[depth++] = i;
            } else if (!quoted && (c == ']' || c == '}') && depth > 0) {
                int start = stack[--depth];
                if (i == s.length() - 1) {
                    return (s.charAt(start) == '[') == (c == ']') ? start : -1;
                }
            }
        }
        return -1;
    }

    /** Whether brackets and quotes balance. */
    static boolean balanced(String s) {
        char[] stack = new char[s.length()];
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quoted && c == '\\') {
                i++;
            } else if (c == '"') {
                quoted = !quoted;
            } else if (quoted) {
                continue;
            } else if (c == '[' || c == '{') {
                stack[depth++] = c;
            } else if (c == ']' || c == '}') {
                if (depth == 0 || stack[--depth] != (c == ']' ? '[' : '{')) {
                    return false;
                }
            }
        }
        return !quoted && depth == 0;
    }

    /** The index of the quote that closes the one at start, skipping escapes; -1 when it is unclosed. */
    static int closingQuote(String s, int start) {
        for (int i = start + 1; i < s.length(); i++) {
            if (s.charAt(i) == '\\') {
                i++;
            } else if (s.charAt(i) == '"') {
                return i;
            }
        }
        return -1;
    }

    /** Strips the quotes and turns \" into " and \\ into \; other backslashes stay. Unquoted text comes back trimmed. */
    static String unquote(String s) {
        s = trim(s);
        if (s.length() < 2 || s.charAt(0) != '"' || s.charAt(s.length() - 1) != '"') {
            return s;
        }
        String inner = s.substring(1, s.length() - 1);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < inner.length(); i++) {
            if (inner.charAt(i) == '\\' && i + 1 < inner.length()
                    && (inner.charAt(i + 1) == '"' || inner.charAt(i + 1) == '\\')) {
                i++;
            }
            b.append(inner.charAt(i));
        }
        return b.toString();
    }

    /** Drops lines whose first non-whitespace character is "#". */
    static String stripComments(String s) {
        if (s.indexOf('#') < 0) {
            return s; // the usual case: no comment lines to drop
        }
        List<String> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\r') {
                lines.add(s.substring(start, i));
                if (i + 1 < s.length() && s.charAt(i + 1) == '\n') {
                    i++;
                }
                start = i + 1;
            } else if (c == '\n' || c == '\u000b' || c == '\f') {
                lines.add(s.substring(start, i));
                start = i + 1;
            }
        }
        lines.add(s.substring(start));
        List<String> kept = new ArrayList<>();
        for (String line : lines) {
            if (!trimLeft(line).startsWith("#")) {
                kept.add(line);
            }
        }
        return String.join("\n", kept);
    }

    /** The text with every closed quoted string removed: what "#" and other checks look at. */
    static String withoutQuoted(String s) {
        StringBuilder b = new StringBuilder();
        String rest = s;
        while (true) {
            int start = rest.indexOf('"');
            if (start < 0) {
                break;
            }
            int end = closingQuote(rest, start);
            if (end < 0) {
                break;
            }
            b.append(rest, 0, start);
            rest = rest.substring(end + 1);
        }
        return b.append(rest).toString();
    }
}
