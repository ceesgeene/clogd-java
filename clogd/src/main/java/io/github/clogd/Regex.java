package io.github.clogd;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Bare patterns, as field filters and patterns write them, compiled to java.util.regex. Unanchored, tested with find(). */
final class Regex {
    private Regex() {}

    /** Only \n ends a line, as in RE2, and (?i) folds Unicode case, as in RE2. */
    private static final int PORTABLE_FLAGS = Pattern.UNIX_LINES | Pattern.UNICODE_CASE;

    /** A compiled pattern, or the reason it failed. */
    record Compiled(Pattern pattern, String why) {}

    static Compiled compile(String pattern, Dialect dialect) {
        String source = pattern;
        int flags = 0;
        if (dialect == Dialect.PORTABLE) {
            String why = portableViolation(pattern);
            if (why != null) {
                return new Compiled(null, why);
            }
            try {
                source = translate(pattern);
            } catch (Untranslatable e) {
                return new Compiled(null, e.getMessage());
            }
            flags = PORTABLE_FLAGS;
        }
        try {
            return new Compiled(Pattern.compile(source, flags), null);
        } catch (PatternSyntaxException | StackOverflowError e) {
            return new Compiled(null, "does not compile");
        }
    }

    /**
     * compile() for a configuration: E_INVALID_REGEX when it fails, and in NATIVE a lint-only W_NONPORTABLE_REGEX when
     * the pattern is outside the subset. Null after E_INVALID_REGEX.
     */
    static Pattern load(String pattern, Dialect dialect, String variable, Diagnostics d) {
        Compiled c = compile(pattern, dialect);
        if (c.pattern() == null) {
            d.add(DiagnosticCode.INVALID_REGEX, variable, pattern, "The pattern " + c.why() + ".");
            return null;
        }
        if (dialect == Dialect.NATIVE) {
            String why = portableViolation(pattern);
            if (why != null) {
                d.addLint(DiagnosticCode.NONPORTABLE_REGEX, variable, pattern,
                        "The pattern " + why + "; other implementations may refuse it or read it differently.");
            }
        }
        return c.pattern();
    }

    /**
     * Why a pattern is outside the portable subset; null when it is inside.
     *
     * <p>Besides what RE2 lacks (lookaround, backreferences, atomic groups, possessive quantifiers, recursion,
     * conditionals), the subset leaves out syntax that engines accept with different meanings: the class operators &amp;&amp;,
     * -- and ~~, and the \&lt; and \&gt; escapes. A scan of the text, not a parse: it does not check that the pattern
     * compiles.
     */
    static String portableViolation(String p) {
        boolean inClass = false;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            char next = i + 1 < p.length() ? p.charAt(i + 1) : 0;
            if (c == '\\') {
                if (!inClass && ((next >= '1' && next <= '9') || next == 'k' || next == 'g')) {
                    return "uses a backreference, which the RE2 subset does not allow";
                }
                if (!inClass && (next == '<' || next == '>')) {
                    return "uses \\< or \\>, which engines read differently (word boundary or a literal)";
                }
                if ((next == 'p' || next == 'P' || next == 'x') && i + 2 < p.length() && p.charAt(i + 2) == '{') {
                    // \p{L}, \x{263A}: their closing brace does not end a quantifier.
                    int close = p.indexOf('}', i + 3);
                    i = close < 0 ? p.length() : close;
                    continue;
                }
                i++;
            } else if (inClass) {
                if (c == ']') {
                    inClass = false;
                } else if ((c == '&' || c == '-' || c == '~') && next == c) {
                    return "uses " + c + c + " in a class, which engines read differently (a set operator or literal characters)";
                }
            } else if (c == '[') {
                inClass = true;
                if (next == '^') {
                    i++;
                }
                if (i + 1 < p.length() && p.charAt(i + 1) == ']') {
                    i++;
                }
            } else if (c == '(' && next == '?') {
                String rest = p.substring(Math.min(i + 2, p.length()), Math.min(i + 4, p.length()));
                if (!rest.isEmpty() && ("=!>(|R&#+0123456789".indexOf(rest.charAt(0)) >= 0
                        || rest.equals("<=") || rest.equals("<!") || rest.equals("P>"))) {
                    return "uses lookaround, an atomic group, recursion, a conditional or a comment, which the RE2 "
                            + "subset does not allow";
                }
                i++;
            } else if ("*+?}".indexOf(c) >= 0 && next == '+') {
                return "uses a possessive quantifier, which the RE2 subset does not allow";
            }
        }
        return null;
    }

    /** A pattern of the subset that has no java.util.regex equivalent; the message is the reason. */
    static final class Untranslatable extends Exception {
        private static final long serialVersionUID = 1L;

        Untranslatable(String message) {
            super(message, null, false, false);
        }
    }

    /** POSIX classes, which RE2 and PCRE accept inside […], as ranges. */
    private static final Map<String, String> POSIX = Map.ofEntries(
            Map.entry("alnum", "0-9A-Za-z"), Map.entry("alpha", "A-Za-z"), Map.entry("ascii", "\\x00-\\x7f"),
            Map.entry("blank", "\\t "), Map.entry("cntrl", "\\x00-\\x1f\\x7f"), Map.entry("digit", "0-9"),
            Map.entry("graph", "!-~"), Map.entry("lower", "a-z"), Map.entry("print", " -~"),
            Map.entry("punct", "!-/:-@\\[-`{-~"), Map.entry("space", "\\t\\n\\x0b\\f\\r "), Map.entry("upper", "A-Z"),
            Map.entry("word", "0-9A-Za-z_"), Map.entry("xdigit", "0-9A-Fa-f"));

    /** The ASCII meaning RE2 gives \d, \w and \s, as ranges. */
    private static final Map<Character, String> SHORTHAND = Map.of('d', "0-9", 'w', "0-9A-Za-z_", 's', "\\t\\n\\f\\r ");

    private static final String WORD = "[0-9A-Za-z_]";

    /** General categories RE2 names, with their one-letter groups. */
    private static final Set<String> CATEGORIES = Set.of("C", "Cc", "Cf", "Co", "Cs", "L", "Ll", "Lm", "Lo", "Lt", "Lu",
            "M", "Mc", "Me", "Mn", "N", "Nd", "Nl", "No", "P", "Pc", "Pd", "Pe", "Pf", "Pi", "Po", "Ps", "S", "Sc", "Sk",
            "Sm", "So", "Z", "Zl", "Zp", "Zs");

    private static final Pattern INLINE_FLAGS = Pattern.compile("\\(\\?([a-zA-Z]*)(?:-([a-zA-Z]*))?([:)])");
    private static final Pattern QUANTIFIER = Pattern.compile("\\{\\d+(?:,\\d*)?\\}");
    private static final Pattern HEX = Pattern.compile("\\\\x\\{([0-9A-Fa-f]+)\\}");
    private static final Pattern NAMED_GROUP = Pattern.compile("\\(\\?P?<[A-Za-z_][A-Za-z0-9_]*>");
    private static final Pattern POSIX_CLASS = Pattern.compile("\\[:(\\^?)([a-z]+):\\]");

    /**
     * Writes a pattern of the RE2-compatible subset as a java.util.regex pattern that reads the same, compiled with
     * UNIX_LINES and UNICODE_CASE.
     *
     * <p>java.util.regex reads some of the subset differently or not at all, so it is rewritten. $ outside (?m) becomes
     * \z, because Java's $ also matches before a final newline. Named groups become plain groups, because Java's group
     * names take no "_". \d, \w, \s and \b get RE2's ASCII meaning, \v is the vertical tab, and [:alpha:] and the other
     * POSIX classes inside […] become ranges. A Unicode script such as \p{Greek} becomes \p{IsGreek}. A literal {, } or
     * [ that Java would read differently is escaped. The (?U) flag, \C and \Z have no equivalent and are refused.
     */
    static String translate(String p) throws Untranslatable {
        StringBuilder out = new StringBuilder();
        // Per open group: how many scoped flag groups a (?flags) opened in it, and whether (?m) is on.
        Deque<int[]> groups = new ArrayDeque<>();
        groups.push(new int[] {0, 0});
        int i = 0;
        while (i < p.length()) {
            char c = p.charAt(i);
            char next = i + 1 < p.length() ? p.charAt(i + 1) : 0;
            if (c == '\\') {
                i = escape(p, i, false, out);
            } else if (c == '[') {
                i = characterClass(p, i, out);
            } else if (c == '(') {
                Matcher flags = next == '?' ? INLINE_FLAGS.matcher(p).region(i, p.length()) : null;
                Matcher named = next == '?' ? NAMED_GROUP.matcher(p).region(i, p.length()) : null;
                if (flags != null && flags.lookingAt()) {
                    String on = flags.group(1);
                    String off = flags.group(2) == null ? "" : flags.group(2);
                    for (char f : (on + off).toCharArray()) {
                        if ("ims".indexOf(f) < 0) {
                            throw new Untranslatable("uses the (?" + f + ") flag, which Java reads differently or not at all");
                        }
                    }
                    int multiline = groups.peek()[1];
                    if (on.indexOf('m') >= 0) {
                        multiline = 1;
                    }
                    if (off.indexOf('m') >= 0) {
                        multiline = 0;
                    }
                    out.append("(?").append(on).append(off.isEmpty() ? "" : "-" + off).append(':');
                    if (flags.group(3).equals(")")) { // (?flags): to the end of the enclosing group
                        groups.peek()[0]++;
                        groups.peek()[1] = multiline;
                    } else { // (?flags:…)
                        groups.push(new int[] {0, multiline});
                    }
                    i = flags.end();
                    continue;
                }
                if (named != null && named.lookingAt()) {
                    out.append('('); // the names are never used: no backreferences
                    i = named.end();
                } else {
                    out.append('(');
                    i++;
                }
                groups.push(new int[] {0, groups.peek()[1]});
            } else if (c == ')') {
                int[] closed = groups.pop();
                out.append(")".repeat(closed[0]));
                if (groups.isEmpty()) { // an unbalanced ")": Java refuses it
                    groups.push(new int[] {0, 0});
                }
                out.append(')');
                i++;
            } else if (c == '{') {
                Matcher q = QUANTIFIER.matcher(p).region(i, p.length());
                if (q.lookingAt() && out.length() > 0) {
                    out.append(q.group());
                    i = q.end();
                } else {
                    out.append("\\{"); // a literal, as in RE2
                    i++;
                }
            } else if (c == '}') {
                out.append("\\}");
                i++;
            } else if (c == '$') {
                out.append(groups.peek()[1] == 1 ? "$" : "\\z");
                i++;
            } else {
                out.append(c);
                i++;
            }
        }
        out.append(")".repeat(groups.pop()[0]));
        return out.toString();
    }

    /** A negated set, such as \D or \P{L}, inside a class: what it negates, as class contents. */
    private static final class NegatedInClass extends Exception {
        private static final long serialVersionUID = 1L;
        final String set;
        final int end;

        NegatedInClass(String set, int end) {
            super(null, null, false, false);
            this.set = set;
            this.end = end;
        }
    }

    /** Translates the escape at i into out; returns the index after it. */
    private static int escape(String p, int i, boolean inClass, StringBuilder out) throws Untranslatable {
        try {
            return escapeOrNegated(p, i, inClass, out);
        } catch (NegatedInClass e) {
            throw new IllegalStateException(e); // only raised inside a class
        }
    }

    private static int escapeOrNegated(String p, int i, boolean inClass, StringBuilder out)
            throws Untranslatable, NegatedInClass {
        if (i + 1 >= p.length()) {
            throw new Untranslatable("ends with a backslash");
        }
        char next = p.charAt(i + 1);
        if (next == 'x' && i + 2 < p.length() && p.charAt(i + 2) == '{') {
            Matcher m = HEX.matcher(p).region(i, p.length());
            if (!m.lookingAt() || m.group(1).length() > 8 || Long.parseLong(m.group(1), 16) > Character.MAX_CODE_POINT) {
                throw new Untranslatable("uses \\x{ without a valid code point");
            }
            out.append(m.group());
            return m.end();
        }
        if (next == 'p' || next == 'P') {
            String name;
            int end;
            if (i + 2 < p.length() && p.charAt(i + 2) == '{') {
                int close = p.indexOf('}', i + 3);
                if (close < 0) {
                    throw new Untranslatable("uses \\" + next + "{ without a closing brace");
                }
                name = p.substring(i + 3, close);
                end = close + 1;
            } else if (i + 2 < p.length() && Character.isLetter(p.charAt(i + 2))) {
                name = String.valueOf(p.charAt(i + 2));
                end = i + 3;
            } else {
                throw new Untranslatable("uses \\" + next + " without a property name");
            }
            boolean negated = next == 'P';
            if (name.startsWith("^")) {
                name = name.substring(1);
                negated = !negated;
            }
            String property = property(name);
            if (inClass) {
                if (negated) {
                    throw new NegatedInClass(property, end);
                }
                out.append(property);
            } else {
                out.append('[').append(negated ? "^" : "").append(property).append(']');
            }
            return end;
        }
        if (next == 'd' || next == 'w' || next == 's') {
            String set = SHORTHAND.get(next);
            out.append(inClass ? set : "[" + set + "]");
            return i + 2;
        }
        if (next == 'D' || next == 'W' || next == 'S') {
            String set = SHORTHAND.get(Character.toLowerCase(next));
            if (inClass) {
                throw new NegatedInClass(set, i + 2);
            }
            out.append("[^").append(set).append(']');
            return i + 2;
        }
        if (next == 'v') {
            out.append("\\x0b"); // Java's \v is a class of vertical whitespace
            return i + 2;
        }
        if (next == 'a' || next == 'f' || next == 't' || next == 'n' || next == 'r') {
            out.append('\\').append(next);
            return i + 2;
        }
        if (next == 'x') {
            if (i + 3 < p.length() && isHex(p.charAt(i + 2)) && isHex(p.charAt(i + 3))) {
                out.append(p, i, i + 4);
                return i + 4;
            }
            throw new Untranslatable("uses \\x without two hexadecimal digits");
        }
        if (next == '0') {
            int end = i + 2;
            while (end < p.length() && end < i + 4 && p.charAt(end) >= '0' && p.charAt(end) <= '7') {
                end++;
            }
            int code = end == i + 2 ? 0 : Integer.parseInt(p.substring(i + 2, end), 8);
            out.append(String.format("\\x{%x}", code));
            return end;
        }
        if (!inClass) {
            switch (next) {
                case 'b' -> {
                    out.append("(?:(?<!" + WORD + ")(?=" + WORD + ")|(?<=" + WORD + ")(?!" + WORD + "))");
                    return i + 2;
                }
                case 'B' -> {
                    out.append("(?:(?<=" + WORD + ")(?=" + WORD + ")|(?<!" + WORD + ")(?!" + WORD + "))");
                    return i + 2;
                }
                case 'A', 'z' -> {
                    out.append('\\').append(next);
                    return i + 2;
                }
                case 'Q' -> {
                    int close = p.indexOf("\\E", i + 2);
                    int end = close < 0 ? p.length() : close + 2;
                    out.append(Pattern.quote(p.substring(i + 2, close < 0 ? p.length() : close)));
                    return end;
                }
                default -> {
                    // falls through to the checks below
                }
            }
        }
        if (Character.isLetterOrDigit(next)) {
            // \C, \Z and letters RE2 does not know, such as \e.
            throw new Untranslatable("uses \\" + next + ", which Java has no equivalent of or reads differently");
        }
        out.append('\\').append(next);
        return i + 2;
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    /** A Unicode property as class contents: a general category, Any, or a script. */
    private static String property(String name) throws Untranslatable {
        if (name.equals("Any")) {
            return "\\x{0}-\\x{10ffff}";
        }
        if (CATEGORIES.contains(name)) {
            return "\\p{" + name + "}";
        }
        if (name.matches("[A-Z][A-Za-z_]*")) {
            String script = "\\p{Is" + name + "}";
            try {
                Pattern.compile(script);
            } catch (PatternSyntaxException e) {
                throw new Untranslatable("uses \\p{" + name + "}, a Unicode property Java has no equivalent of");
            }
            return script;
        }
        throw new Untranslatable("uses \\p{" + name + "}, a Unicode property Java has no equivalent of");
    }

    /**
     * Translates the class that starts at i into out; returns the index after it. A class that holds negated sets,
     * such as [\Dx] or [^\P{L}_], is written as an alternation or lookaheads.
     */
    private static int characterClass(String p, int i, StringBuilder out) throws Untranslatable {
        i++;
        boolean negated = i < p.length() && p.charAt(i) == '^';
        if (negated) {
            i++;
        }
        StringBuilder body = new StringBuilder();
        List<String> excluded = new ArrayList<>();
        boolean first = true;
        while (true) {
            if (i >= p.length()) {
                throw new Untranslatable("has an unclosed [");
            }
            char c = p.charAt(i);
            if (c == ']' && !first) {
                i++;
                break;
            }
            first = false;
            if (c == '\\') {
                try {
                    i = escapeOrNegated(p, i, true, body);
                } catch (NegatedInClass e) {
                    excluded.add(e.set);
                    i = e.end;
                }
                continue;
            }
            Matcher m = POSIX_CLASS.matcher(p).region(i, p.length());
            if (m.lookingAt()) {
                String ranges = POSIX.get(m.group(2));
                if (ranges == null) {
                    throw new Untranslatable("uses the unknown class [:" + m.group(2) + ":]");
                }
                if (m.group(1).isEmpty()) {
                    body.append(ranges);
                } else {
                    excluded.add(ranges);
                }
                i = m.end();
                continue;
            }
            if ("[]&\\".indexOf(c) >= 0) {
                body.append('\\');
            }
            body.append(c);
            i++;
        }
        if (excluded.isEmpty()) {
            if (body.length() == 0) {
                throw new Untranslatable("has an empty class");
            }
            out.append('[').append(negated ? "^" : "").append(body).append(']');
        } else if (!negated) {
            List<String> options = new ArrayList<>();
            if (body.length() > 0) {
                options.add("[" + body + "]");
            }
            for (String x : excluded) {
                options.add("[^" + x + "]");
            }
            out.append("(?:").append(String.join("|", options)).append(')');
        } else {
            out.append("(?:");
            for (String x : excluded) {
                out.append("(?=[").append(x).append("])");
            }
            out.append(body.length() > 0 ? "[^" + body + "]" : "[\\s\\S]").append(')');
        }
        return i;
    }
}
