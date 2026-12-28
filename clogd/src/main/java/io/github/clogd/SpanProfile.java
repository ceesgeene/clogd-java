package io.github.clogd;

import java.util.List;
import java.util.regex.Pattern;

/**
 * The Spans profile: a span block [name], [name{…}] or [{…}] tests the spans around a record, innermost first; one
 * matching span is enough.
 */
final class SpanProfile {
    static {
        Extensions.span = SpanProfile::parse;
    }

    private SpanProfile() {}

    private static final Pattern SPAN_NAME = Pattern.compile("[A-Za-z0-9_*?][A-Za-z0-9_.:/*?-]*");

    record SpanFilter(String name, List<FieldProfile.FieldFilter> inner) implements Condition {
        /** One, plus one per filter inside the block. */
        @Override
        public int weight() {
            return 1 + inner.size();
        }

        @Override
        public boolean matches(Lookup lookup) {
            if (!(lookup.record() instanceof HasSpans has)) {
                return false;
            }
            Spans spans = has.spans();
            if (spans == null) {
                return false;
            }
            List<String> names = spans.names();
            for (int depth = 0; depth < names.size(); depth++) {
                String span = names.get(depth);
                if (!span.equals(name) && !(Glob.isGlob(name) && Glob.matches(name, span))) {
                    continue;
                }
                boolean matched = true;
                for (FieldProfile.FieldFilter f : inner) {
                    if (!f.matchesValue(spans.field(depth, f.field()))) {
                        matched = false;
                        break;
                    }
                }
                if (matched) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Reads [name], [name{…}] or [{…}] (any span). The name may be a glob or quoted. Null after a reported error. */
    static Condition parse(String text, String variable, ProfileSet ps, Diagnostics d) {
        String block = "[" + text + "]";
        String head = text;
        List<FieldProfile.FieldFilter> inner = null;
        int start = Scanner.blockStart(text);
        if (start >= 0 && text.charAt(start) == '{') {
            head = text.substring(0, start);
            inner = FieldProfile.parseFilters(text.substring(start + 1, text.length() - 1), block, variable, ps, d);
            if (inner == null) {
                return null;
            }
        }
        head = Scanner.trim(head);
        if (head.isEmpty() && inner == null) {
            d.add(DiagnosticCode.INVALID_FIELD_BLOCK, variable, block, "Empty span block.");
            return null;
        }
        String name = head.isEmpty() ? "*" : head;
        boolean quoted = name.startsWith("\"");
        if (!quoted && Parser.containsAny(name, "=~|[]{}\"")) {
            String message = name.indexOf('|') >= 0
                    ? "One span per block; repeat the rule for alternatives."
                    : "A span block holds a span name, then optional {field=value}; record fields follow the block: "
                            + "name[span]{field=value}.";
            d.add(DiagnosticCode.INVALID_FIELD_BLOCK, variable, block, message);
            return null;
        }
        if (!quoted && !name.equals("*") && !SPAN_NAME.matcher(name).matches()) {
            d.add(DiagnosticCode.INVALID_FIELD_BLOCK, variable, block, "Not a span name.");
            return null;
        }
        if (quoted) {
            name = Scanner.unquote(name);
        }
        return new SpanFilter(name, inner == null ? List.of() : List.copyOf(inner));
    }
}
