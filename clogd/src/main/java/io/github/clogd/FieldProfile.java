package io.github.clogd;

import static io.github.clogd.Scanner.trim;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The Fields profile: one filter inside a field block {…}: f, !f, f=a|b*, f=500..599, f!=a, f=~"re", f!~"re", f&lt;n,
 * each comparison optionally prefixed with "?" (a missing field counts as a match).
 */
final class FieldProfile {
    static {
        Extensions.fieldFilters = FieldProfile::parseBlock;
    }

    private FieldProfile() {}

    enum Op { PRESENT, EQUALS, REGEX, LESS, LESS_OR_EQUAL, GREATER, GREATER_OR_EQUAL }

    record Value(String text, boolean isRange, double min, double max) {}

    record FieldFilter(String field, Op op, List<Value> values, Pattern regex, double limit, boolean negate,
            boolean optional) implements Condition {
        /** One filter. */
        @Override
        public int weight() {
            return 1;
        }

        @Override
        public boolean matches(Lookup lookup) {
            return matchesValue(lookup.record().field(field));
        }

        /**
         * The test on one field value. A missing value, an empty one and one that is not a string, boolean or number
         * count as missing.
         */
        boolean matchesValue(Object raw) {
            String value = text(raw);
            if (value.isEmpty()) {
                return op == Op.PRESENT ? negate : optional;
            }
            boolean hit = switch (op) {
                case PRESENT -> true;
                case LESS, LESS_OR_EQUAL, GREATER, GREATER_OR_EQUAL -> {
                    Double n = numeric(value);
                    if (n == null) {
                        yield negate; // not a number: never matches (negate is false for comparisons)
                    }
                    yield switch (op) {
                        case LESS -> n < limit;
                        case LESS_OR_EQUAL -> n <= limit;
                        case GREATER -> n > limit;
                        default -> n >= limit;
                    };
                }
                case REGEX -> regex.matcher(value).find();
                case EQUALS -> {
                    for (Value v : values) {
                        if (equalsValue(v, value)) {
                            yield true;
                        }
                    }
                    yield false;
                }
            };
            return hit != negate;
        }

        private static boolean equalsValue(Value v, String value) {
            if (v.isRange()) {
                Double n = numeric(value);
                return n != null && n >= v.min() && n <= v.max();
            }
            return v.text().equals(value) || (Glob.isGlob(v.text()) && Glob.matches(v.text(), value));
        }
    }

    /** Parses the filters of one field block; null after a reported error. */
    static List<Condition> parseBlock(String text, String block, String variable, ProfileSet ps, Diagnostics d) {
        List<FieldFilter> filters = parseFilters(text, block, variable, ps, d);
        return filters == null ? null : List.copyOf(filters);
    }

    static List<FieldFilter> parseFilters(String text, String block, String variable, ProfileSet ps, Diagnostics d) {
        List<FieldFilter> filters = new ArrayList<>();
        for (String part : Scanner.split(text, ',')) {
            if (part.isEmpty()) {
                continue;
            }
            FieldFilter f = parseFilter(part, variable, ps.regex(), d);
            if (f == null) {
                return null;
            }
            filters.add(f);
        }
        if (filters.isEmpty()) {
            d.add(DiagnosticCode.INVALID_FIELD_BLOCK, variable, block, "Empty field block.");
            return null;
        }
        return filters;
    }

    private static FieldFilter parseFilter(String text, String variable, Dialect dialect, Diagnostics d) {
        String[] parsed = splitFilter(text);
        if (parsed == null) {
            d.add(DiagnosticCode.INVALID_FIELD_FILTER, variable, text, "Malformed field filter.");
            return null;
        }
        String prefix = parsed[0];
        String field = parsed[1];
        String op = parsed[2];
        String value = trim(parsed[3]);

        if (op.isEmpty()) {
            if (prefix.equals("?")) {
                d.add(DiagnosticCode.INVALID_FIELD_FILTER, variable, text, "\"?\" needs a comparison.");
                return null;
            }
            return new FieldFilter(field, Op.PRESENT, List.of(), null, 0, prefix.equals("!"), false);
        }
        if (prefix.equals("!")) {
            d.add(DiagnosticCode.INVALID_FIELD_FILTER, variable, text, "Use != or !~ instead of a leading \"!\".");
            return null;
        }
        boolean optional = prefix.equals("?");
        switch (op) {
            case "=~", "!~" -> {
                Pattern regex = Regex.load(Scanner.unquote(value), dialect, variable, d);
                return regex == null ? null
                        : new FieldFilter(field, Op.REGEX, List.of(), regex, 0, op.equals("!~"), optional);
            }
            case "<", "<=", ">", ">=" -> {
                Double limit = plainNumber(value);
                if (limit == null) {
                    d.add(DiagnosticCode.INVALID_FIELD_FILTER, variable, text, "Compare with a number, such as 500 or 0.25.");
                    return null;
                }
                Op comparison = switch (op) {
                    case "<" -> Op.LESS;
                    case "<=" -> Op.LESS_OR_EQUAL;
                    case ">" -> Op.GREATER;
                    default -> Op.GREATER_OR_EQUAL;
                };
                return new FieldFilter(field, comparison, List.of(), null, limit, false, optional);
            }
            default -> {
                // = and !=
            }
        }

        List<Value> values = new ArrayList<>();
        for (String part : Scanner.split(value, '|')) {
            // A bare "min..max" of two numbers is a numeric range, both ends included; quoted, it is text.
            int dots = part.indexOf("..");
            if (dots >= 0) {
                Double min = plainNumber(part.substring(0, dots));
                Double max = plainNumber(part.substring(dots + 2));
                if (min != null && max != null) {
                    if (min > max) {
                        d.add(DiagnosticCode.INVALID_FIELD_FILTER, variable, text, "A range is min..max with min at most max.");
                        return null;
                    }
                    values.add(new Value("", true, min, max));
                    continue;
                }
            }
            values.add(new Value(Scanner.unquote(part), false, 0, 0));
        }
        return new FieldFilter(field, Op.EQUALS, List.copyOf(values), null, 0, op.equals("!="), optional);
    }

    private static final Pattern PLAIN_NUMBER = Pattern.compile("-?[0-9]+(?:\\.[0-9]+)?");
    /**
     * A number written as text, as PHP's is_numeric accepts it: surrounding whitespace, a sign, digits with an optional
     * fraction, an optional exponent.
     */
    private static final Pattern NUMERIC = Pattern.compile(
            "[ \\t\\n\\r\\x0b\\f]*[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?[ \\t\\n\\r\\x0b\\f]*");

    /** Reads -?\d+(\.\d+)?: the numbers a directive can hold; null otherwise. */
    static Double plainNumber(String s) {
        return PLAIN_NUMBER.matcher(s).matches() ? Double.valueOf(s) : null;
    }

    /** The number a field value holds; null when it holds none. */
    static Double numeric(String s) {
        return NUMERIC.matcher(s).matches() ? Double.valueOf(s.strip()) : null;
    }

    /**
     * Reads ^\s*([!?]?)\s*([^=!~?&lt;&gt;\s][^=!~&lt;&gt;]*?)\s*(?:(=~|!~|!=|&lt;=|&gt;=|=|&lt;|&gt;)(.*))?$ as the prefix, the field,
     * the operator ("" = none) and the value; null when it does not.
     */
    private static String[] splitFilter(String text) {
        String s = trimSpaceLeft(text);
        String prefix = "";
        if (!s.isEmpty() && (s.charAt(0) == '!' || s.charAt(0) == '?')) {
            prefix = s.substring(0, 1);
            s = trimSpaceLeft(s.substring(1));
        }
        if (s.isEmpty() || "=!~?<>".indexOf(s.charAt(0)) >= 0 || Scanner.isSpace(s.charAt(0))) {
            return null;
        }
        int end = s.length();
        for (int i = 0; i < s.length(); i++) {
            if ("=!~<>".indexOf(s.charAt(i)) >= 0) {
                end = i;
                break;
            }
        }
        String field = s.substring(0, end).replaceAll("[ \\t\\n\\r\\x0b\\f]+$", "");
        String rest = s.substring(end);
        if (rest.isEmpty()) {
            return new String[] {prefix, field, "", ""};
        }
        for (String op : List.of("=~", "!~", "!=", "<=", ">=", "=", "<", ">")) {
            if (rest.startsWith(op)) {
                return new String[] {prefix, field, op, rest.substring(op.length())};
            }
        }
        return null;
    }

    private static String trimSpaceLeft(String s) {
        int i = 0;
        while (i < s.length() && " \t\n\r\u000b\f".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        return s.substring(i);
    }

    /**
     * A field value as the text that values, globs and regexes match; "" when it has none. Numbers as digits (2.0 as
     * "2"), booleans as true and false. Other values have no text.
     */
    static String text(Object value) {
        if (value == null || value == LogRecord.MISSING) {
            return "";
        }
        if (value instanceof CharSequence s) {
            return s.toString();
        }
        if (value instanceof Boolean b) {
            return b.toString();
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long
                || value instanceof BigInteger) {
            return value.toString();
        }
        if (value instanceof Float f) {
            return plain(f.doubleValue() == f.floatValue() ? new BigDecimal(Float.toString(f)) : null, f.doubleValue());
        }
        if (value instanceof Double v) {
            return plain(null, v);
        }
        if (value instanceof BigDecimal b) {
            return plainDecimal(b);
        }
        return "";
    }

    private static String plain(BigDecimal exact, double v) {
        if (Double.isNaN(v)) {
            return "NaN";
        }
        if (Double.isInfinite(v)) {
            return v > 0 ? "+Inf" : "-Inf";
        }
        return plainDecimal(exact != null ? exact : new BigDecimal(Double.toString(v)));
    }

    /** Positional notation without trailing zeros: 2.0 as "2", 1e-7 as "0.0000001". */
    private static String plainDecimal(BigDecimal d) {
        if (d.signum() == 0) {
            return "0";
        }
        return d.stripTrailingZeros().toPlainString();
    }
}
