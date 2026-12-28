package io.github.clogd;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The Patterns profile: a regular expression tested against the record's template, or its message when the logging
 * library keeps no format string. Not a field filter: no field of the record can stand in for the template.
 */
final class PatternProfile {
    /** The characters that end a bare pattern. */
    static final String PATTERN_END = "~/: \t\r\n=;,|[]{}\"";

    static {
        Extensions.template = PatternProfile::create;
        Extensions.patterns = PatternProfile::read;
    }

    private PatternProfile() {}

    record TemplatePattern(Pattern regex, boolean negate) implements Condition {
        /** Counts as one filter. */
        @Override
        public int weight() {
            return 1;
        }

        @Override
        public boolean matches(Lookup lookup) {
            String template = lookup.record().template().orElseGet(() -> lookup.record().message());
            return regex.matcher(template).find() != negate;
        }
    }

    /** Matches when the template matches regex, or, with negate, when it does not. Null after E_INVALID_REGEX. */
    static Condition create(String regex, boolean negate, String variable, ProfileSet ps, Diagnostics d) {
        Pattern compiled = Regex.load(regex, ps.regex(), variable, d);
        return compiled == null ? null : new TemplatePattern(compiled, negate);
    }

    /** Reads one or more "~P" or "!~P"; null after a reported error. */
    static List<Parser.Pattern> read(String text, String variable, Diagnostics d) {
        List<Parser.Pattern> out = new ArrayList<>();
        String s = Scanner.trim(text);
        while (!s.isEmpty()) {
            boolean negate = s.startsWith("!~");
            if (!negate && !s.startsWith("~")) {
                String message = s.startsWith("=")
                        ? "Pattern items have no level; quote a pattern that contains \"=\"."
                        : "Expected ~pattern or !~pattern.";
                d.add(DiagnosticCode.INVALID_ITEM, variable, text, message);
                return null;
            }
            s = Scanner.trimLeft(s.substring(negate ? 2 : 1));

            String regex;
            if (s.startsWith("\"")) {
                int end = Scanner.closingQuote(s, 0);
                if (end < 0) {
                    return null; // unclosed: reported as E_UNBALANCED
                }
                regex = Scanner.unquote(s.substring(0, end + 1));
                s = Scanner.trimLeft(s.substring(end + 1));
            } else {
                int length = s.length();
                for (int i = 0; i < s.length(); i++) {
                    if (PATTERN_END.indexOf(s.charAt(i)) >= 0) {
                        length = i;
                        break;
                    }
                }
                // In "a!~b" the "!" starts the next pattern.
                if (length > 0 && s.charAt(length - 1) == '!' && length < s.length() && s.charAt(length) == '~') {
                    length--;
                }
                regex = s.substring(0, length);
                s = Scanner.trimLeft(s.substring(length));
            }

            if (regex.isEmpty()) {
                d.add(DiagnosticCode.INVALID_ITEM, variable, text, "Empty pattern.");
                return null;
            }
            out.add(new Parser.Pattern(negate, regex));
        }
        return out;
    }
}
