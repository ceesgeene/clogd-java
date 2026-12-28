package io.github.clogd;

import static io.github.clogd.Scanner.trim;

import io.github.clogd.Condition.ChannelMatch;
import io.github.clogd.Condition.ChannelName;
import io.github.clogd.Rule.LevelRange;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;

/**
 * Turns directives into resolved rules, vetoes and includes.
 *
 * <p>A target is names[span]{fields}: a span block (Spans profile), then a field block (Fields profile), both
 * optional and ANDed. The parser reads the full grammar; syntax of a profile that is not enabled is reported as
 * E_UNSUPPORTED and dropped. When what is dropped keeps records out (a veto, a pattern item, the /regex suffix), the
 * directive is blocked: its sink must not be built, unless errors are dropped.
 *
 * <p>A veto is a list of conditions (AND); a sink's vetoes are OR'd. Includes are "template does not match P"
 * conditions from "~P" items; the filter joins them, with the sink's include variables, into one veto.
 */
final class Parser {
    record Pattern(boolean negate, String regex) {}

    record Entry(String target, List<Pattern> patterns, LevelRange levels) {}

    static final class Items {
        LevelRange lead;
        final List<Entry> entries = new ArrayList<>();
        final List<List<Condition>> vetoes = new ArrayList<>();
        final List<Condition> includes = new ArrayList<>();
    }

    record Member(Entry entry, String variable) {}

    static final class Group {
        LevelRange defaultLevels;
        final List<Member> members = new ArrayList<>();
        final List<List<Condition>> vetoes = new ArrayList<>();
        final List<Condition> includes = new ArrayList<>();
        boolean blocked;
    }

    record ResolvedRule(String channel, boolean anyChannel, boolean literal, List<Condition> conditions,
            LevelRange levels) {}

    record Parsed(LevelRange lead, List<ResolvedRule> rules, List<List<Condition>> vetoes, List<Condition> includes,
            boolean blocked) {}

    record NamedDirectives(String name, List<Directive> directives) {}

    private final Function<String, List<Directive>> groups;
    private final Levels levels;
    final Diagnostics d;
    final ProfileSet profiles;
    private final OnError onError;
    private final Map<String, Group> parsedGroups = new HashMap<>(); // null value: no such group
    /** Every group looked up, in order, with its directives. */
    final List<NamedDirectives> groupDirectives = new ArrayList<>();
    /** Set when something that keeps records out was dropped; read and reset by directive(). */
    private boolean blocked;

    Parser(Function<String, List<Directive>> groups, Levels levels, Diagnostics d, ProfileSet profiles,
            OnError onError) {
        this.groups = groups;
        this.levels = levels;
        this.d = d;
        this.profiles = profiles;
        this.onError = onError;
    }

    Parsed directive(String directive, String variable) {
        blocked = false;
        Items it = items(directive, variable, false);
        List<ResolvedRule> rules = new ArrayList<>();
        for (Entry e : it.entries) {
            rules.addAll(resolve(e.target(), e.patterns(), e.levels(), new LevelRange(Level.TRACE.severity()), variable,
                    Set.of(), it.vetoes, it.includes));
        }
        return new Parsed(it.lead, rules, it.vetoes, it.includes, blocked);
    }

    /** Reports syntax of a missing profile; blocks when dropping it would let records through. */
    private void unsupported(Profile profile, String variable, String text, boolean blocks) {
        String name = profile.name().charAt(0) + profile.name().substring(1).toLowerCase(Locale.ROOT);
        d.add(DiagnosticCode.UNSUPPORTED, variable, text, "Needs the " + name
                + " profile, which this configuration does not implement" + (blocks ? "; the sink is not built." : "."));
        blocked = blocked || (blocks && onError != OnError.DROP);
    }

    /** A filter that keeps records out was invalid and dropped: under BLOCK, the sink is not built. */
    private void keptOutDropped() {
        blocked = blocked || onError == OnError.BLOCK;
    }

    private Items items(String directive, String variable, boolean inGroup) {
        directive = Scanner.stripComments(directive);

        // Rust's "/regex" suffix: everything after the first top-level "/", taken literally.
        String[] suffixSplit = splitSuffix(directive);
        directive = suffixSplit[0];
        String suffix = suffixSplit[1];
        if (suffix != null && suffix.indexOf('#') >= 0) {
            d.add(DiagnosticCode.INVALID_ITEM, variable, "/" + suffix, "Use a quoted pattern for a regex with \"#\": ~\"#\\d+\".");
            keptOutDropped();
            suffix = null;
        }

        if (!Scanner.balanced(directive)) {
            d.add(DiagnosticCode.UNBALANCED, variable, directive, "Brackets or quotes do not balance.");
        }

        Items it = new Items();
        List<String> parts = Scanner.split(directive, ',');
        for (int position = 0; position < parts.size(); position++) {
            String item = parts.get(position);
            if (item.isEmpty()) {
                continue;
            }

            // A line break in a name, or a top-level ":" before whitespace, means a missing "," or ";".
            // Other colons belong to a name: hyper::proto, app:db.
            if (missingSeparator(Scanner.outside(item))) {
                d.add(DiagnosticCode.MISSING_SEPARATOR, variable, item, "Missing \",\" or \";\".");
                continue;
            }

            // "#" is reserved outside quotes: it only starts a comment line.
            if (Scanner.withoutQuoted(item).indexOf('#') >= 0) {
                d.add(DiagnosticCode.INVALID_ITEM, variable, item, "Quote a name or value with \"#\": \"app#1\", {color=\"#fff\"}.");
                if (item.startsWith("!") || isPatternItem(item)) {
                    keptOutDropped();
                }
                continue;
            }

            // Pattern items, also allowed in groups: "~P" is an include, "!~P" a veto.
            if (isPatternItem(item)) {
                if (!profiles.has(Profile.PATTERNS)) {
                    unsupported(Profile.PATTERNS, variable, item, true);
                } else if (!patternItem(item, variable, it)) {
                    keptOutDropped();
                }
                continue;
            }

            if (item.startsWith("!")) {
                List<List<Condition>> vetoes = veto(item.substring(1), item, variable, inGroup);
                if (vetoes == null) {
                    keptOutDropped();
                } else {
                    it.vetoes.addAll(vetoes);
                }
                continue;
            }

            int eq = Scanner.last(item, '=');

            // The lead: a single bare word in first position is always a level.
            if (position == 0 && eq < 0 && !containsAny(item, "|@[{!~\"")) {
                LevelRange lead = levelRange(item, item, variable, "The first word of a directive must be a level.");
                if (lead != null) {
                    it.lead = lead;
                }
                continue;
            }

            String target = item;
            LevelRange range = null;
            if (eq >= 0) {
                range = levelRange(item.substring(eq + 1), item, variable, "Unknown level after \"=\".");
                if (range == null) {
                    continue;
                }
                target = trim(item.substring(0, eq));
            }

            // Directive patterns: "T~P" or "T!~P" after the names and blocks.
            String[] targetSplit = splitTarget(target);
            target = targetSplit[0];
            List<Pattern> patterns = List.of();
            if (targetSplit[1] != null) {
                if (!profiles.has(Profile.PATTERNS)) {
                    unsupported(Profile.PATTERNS, variable, item, false);
                    continue;
                }
                patterns = Extensions.patterns.read(targetSplit[1], variable, d);
                if (patterns == null) {
                    continue;
                }
            }

            if (target.isEmpty()) {
                d.add(DiagnosticCode.INVALID_ITEM, variable, item, "Empty target.");
                continue;
            }
            it.entries.add(new Entry(target, patterns, range));
        }

        if (suffix != null) {
            if (!profiles.has(Profile.PATTERNS)) {
                unsupported(Profile.PATTERNS, variable, "/" + suffix, true);
            } else if (suffix.isEmpty()) {
                d.add(DiagnosticCode.INVALID_ITEM, variable, "/", "Empty regex after \"/\".");
                keptOutDropped();
            } else if (!addPattern(false, suffix, variable, it)) {
                keptOutDropped();
            }
        }
        return it;
    }

    static boolean missingSeparator(String top) {
        for (int i = 0; i < top.length(); i++) {
            char c = top.charAt(i);
            if (c == '\r' || c == '\n' || (c == ':' && (i + 1 == top.length() || Scanner.isSpace(top.charAt(i + 1))))) {
                return true;
            }
        }
        return false;
    }

    /** Reads "info" as (9, none) and "info..warning" as (9, 17), the ceiling of warning's band. */
    private LevelRange levelRange(String text, String item, String variable, String unknown) {
        String[] parts = trim(text).split("\\.\\.", -1);
        if (parts.length == 1) {
            OptionalInt min = levels.severity(parts[0]);
            if (min.isEmpty()) {
                d.add(DiagnosticCode.UNKNOWN_LEVEL, variable, item, unknown);
                return null;
            }
            return new LevelRange(min.getAsInt());
        }
        if (parts.length != 2 || trim(parts[0]).isEmpty() || trim(parts[1]).isEmpty()) {
            d.add(DiagnosticCode.INVALID_LEVEL_RANGE, variable, item, "A level range is min..max.");
            return null;
        }
        OptionalInt min = levels.severity(parts[0]);
        OptionalInt max = levels.severity(parts[1]);
        if (min.isEmpty() || max.isEmpty()) {
            d.add(DiagnosticCode.UNKNOWN_LEVEL, variable, item, unknown);
            return null;
        }
        int off = Level.OFF.severity();
        if (min.getAsInt() >= off || max.getAsInt() >= off || max.getAsInt() < min.getAsInt()) {
            d.add(DiagnosticCode.INVALID_LEVEL_RANGE, variable, item,
                    "A level range is min..max with min at most max, and without \"off\".");
            return null;
        }
        return new LevelRange(min.getAsInt(), Level.ceiling(max.getAsInt()));
    }

    private List<List<Condition>> veto(String target, String item, String variable, boolean inGroup) {
        if (inGroup) {
            d.add(DiagnosticCode.VETO_IN_GROUP, variable, item,
                    "Group definitions cannot contain full vetoes; pattern items are allowed.");
            return null;
        }
        if (Scanner.last(target, '=') >= 0) {
            d.add(DiagnosticCode.INVALID_ITEM, variable, item, "A veto has no level.");
            return null;
        }
        if (Scanner.first(target, '~') >= 0) {
            d.add(DiagnosticCode.INVALID_ITEM, variable, item,
                    "A veto takes no directive pattern: !~P drops matching records from the whole sink.");
            return null;
        }

        Blocks blocks = splitBlocks(trim(target), variable, true);
        if (blocks == null) {
            return null;
        }
        if (blocks.names.isEmpty() && blocks.conditions.isEmpty()) {
            d.add(DiagnosticCode.INVALID_ITEM, variable, item, "A veto is \"!\" followed by channels, a span block, a "
                    + "field block or a combination: !php, !app{uid=1}, ![span].");
            return null;
        }
        if (blocks.names.isEmpty()) {
            return List.of(blocks.conditions);
        }

        // "!a|b" drops those channels; with blocks, only their records that match the blocks.
        List<ChannelName> channels = new ArrayList<>();
        for (String name : Scanner.split(blocks.names, '|')) {
            if (name.isEmpty()) {
                d.add(DiagnosticCode.EMPTY_NAME, variable, item, "Empty name between \"|\".");
                return null;
            }
            if (name.startsWith("@")) {
                d.add(DiagnosticCode.INVALID_ITEM, variable, item, "A veto names channels, not groups.");
                return null;
            }
            ChannelName channel = channelName(name, variable, item);
            if (channel == null) {
                return null;
            }
            channels.add(channel);
        }
        List<Condition> veto = new ArrayList<>();
        veto.add(new ChannelMatch(List.copyOf(channels)));
        veto.addAll(blocks.conditions);
        return List.of(veto);
    }

    /** Reads a channel name of a rule or veto; a quoted name must be quoted whole. */
    private ChannelName channelName(String name, String variable, String text) {
        if (name.indexOf('"') < 0) {
            return new ChannelName(name, false);
        }
        if (name.charAt(0) != '"' || Scanner.closingQuote(name, 0) != name.length() - 1 || name.length() < 3) {
            d.add(DiagnosticCode.INVALID_ITEM, variable, text, "Quote a whole channel name: \"app:db\".");
            return null;
        }
        return new ChannelName(Scanner.unquote(name), true);
    }

    private List<ResolvedRule> resolve(String target, List<Pattern> patterns, LevelRange forced, LevelRange fallback,
            String variable, Set<String> seen, List<List<Condition>> vetoes, List<Condition> includes) {
        Blocks blocks = splitBlocks(target, variable, false);
        if (blocks == null) {
            return List.of();
        }
        if (blocks.names.isEmpty() && blocks.conditions.isEmpty()) {
            d.add(DiagnosticCode.INVALID_ITEM, variable, target, "Empty target.");
            return List.of();
        }
        List<Condition> conditions = new ArrayList<>(blocks.conditions);

        // T{f=v}~P adds a condition on the template.
        for (Pattern pat : patterns) {
            Condition c = Extensions.template.create(pat.regex(), pat.negate(), variable, profiles, d);
            if (c == null) {
                return List.of(); // never widen a rule
            }
            conditions.add(c);
        }

        LevelRange range = forced != null ? forced : fallback;
        if (blocks.names.isEmpty()) {
            return List.of(new ResolvedRule("", true, false, conditions, range));
        }

        List<ResolvedRule> out = new ArrayList<>();
        for (String name : Scanner.split(blocks.names, '|')) {
            if (name.isEmpty()) {
                d.add(DiagnosticCode.EMPTY_NAME, variable, target, "Empty name between \"|\".");
                continue;
            }
            if (!name.startsWith("@")) {
                ChannelName channel = channelName(name, variable, target);
                if (channel != null) {
                    out.add(new ResolvedRule(channel.name(), false, channel.literal(), conditions, range));
                }
                continue;
            }

            String groupName = Names.key(name.substring(1));
            if (seen.contains(groupName)) {
                d.add(DiagnosticCode.RECURSIVE_GROUP, variable, name, "The group contains itself.");
                continue;
            }
            Group g = group(groupName);
            if (g == null) {
                d.add(DiagnosticCode.UNKNOWN_GROUP, variable, name, "No such group.");
                continue;
            }

            blocked = blocked || g.blocked;
            // Pattern items in a group apply to the sink that references it.
            vetoes.addAll(g.vetoes);
            includes.addAll(g.includes);

            Set<String> inner = new HashSet<>(seen);
            inner.add(groupName);
            LevelRange groupFallback = g.defaultLevels != null ? g.defaultLevels : fallback;
            for (Member m : g.members) {
                LevelRange memberForced = forced != null ? forced : m.entry().levels();
                // The outer conditions combine with every member rule's conditions.
                for (ResolvedRule r : resolve(m.entry().target(), m.entry().patterns(), memberForced, groupFallback,
                        m.variable(), inner, vetoes, includes)) {
                    List<Condition> combined = new ArrayList<>(conditions);
                    combined.addAll(r.conditions());
                    out.add(new ResolvedRule(r.channel(), r.anyChannel(), r.literal(), combined, r.levels()));
                }
            }
        }
        return out;
    }

    private record Blocks(String names, List<Condition> conditions) {}

    /**
     * Reads {@code a|b[request{user=5}]{g, h=~"re"}} as "a|b" and the conditions of its blocks, ANDed. Null after a
     * reported error.
     */
    private Blocks splitBlocks(String target, String variable, boolean inVeto) {
        String fieldText = null;
        String spanText = null;
        int start = Scanner.blockStart(target);
        if (start >= 0 && target.charAt(start) == '{') {
            fieldText = target.substring(start + 1, target.length() - 1);
            target = Scanner.trimRight(target.substring(0, start));
            start = Scanner.blockStart(target);
        }
        if (start >= 0 && target.charAt(start) == '[') {
            spanText = target.substring(start + 1, target.length() - 1);
            target = Scanner.trimRight(target.substring(0, start));
        }
        if (containsAny(target, "[]{}")) {
            d.add(DiagnosticCode.INVALID_FIELD_BLOCK, variable, target,
                    "Blocks follow the name, once each: name[span]{field=value}.");
            return null;
        }

        List<Condition> conditions = new ArrayList<>();
        if (spanText != null) {
            if (!profiles.has(Profile.SPANS)) {
                unsupported(Profile.SPANS, variable, "[" + spanText + "]", inVeto);
                return null; // never widen a rule
            }
            Condition c = Extensions.span.parse(spanText, variable, profiles, d);
            if (c == null) {
                return null;
            }
            conditions.add(c);
        }
        if (fieldText != null) {
            if (!profiles.has(Profile.FIELDS)) {
                unsupported(Profile.FIELDS, variable, "{" + fieldText + "}", inVeto);
                return null;
            }
            List<Condition> filters = Extensions.fieldFilters.parse(fieldText, "{" + fieldText + "}", variable,
                    profiles, d);
            if (filters == null) {
                return null;
            }
            conditions.addAll(filters);
        }
        return new Blocks(target, conditions);
    }

    /**
     * Reads one pattern item: "!~P" becomes a veto on a matching template; "~P" joins the include veto as a
     * not-matching condition. False when the item was invalid and dropped.
     */
    private boolean patternItem(String item, String variable, Items it) {
        List<Pattern> patterns = Extensions.patterns.read(item, variable, d);
        if (patterns == null) {
            return false;
        }
        if (patterns.size() != 1) {
            d.add(DiagnosticCode.INVALID_ITEM, variable, item, "A pattern item holds one pattern.");
            return false;
        }
        return addPattern(patterns.get(0).negate(), patterns.get(0).regex(), variable, it);
    }

    private boolean addPattern(boolean negate, String regex, String variable, Items it) {
        // "!~P" vetoes records whose template matches; "~P" joins the include veto as "does not match".
        Condition c = Extensions.template.create(regex, !negate, variable, profiles, d);
        if (c == null) {
            return false;
        }
        if (negate) {
            it.vetoes.add(List.of(c));
        } else {
            it.includes.add(c);
        }
        return true;
    }

    private Group group(String name) {
        if (parsedGroups.containsKey(name)) {
            return parsedGroups.get(name);
        }
        List<Directive> directives = groups.apply(name);
        if (directives == null) {
            parsedGroups.put(name, null);
            return null;
        }
        groupDirectives.add(new NamedDirectives(name, directives));

        Group g = new Group();
        boolean outer = blocked;
        blocked = false;
        for (Directive dir : directives) {
            Items it = items(dir.directive(), dir.variable(), true);
            if (it.lead != null) {
                g.defaultLevels = it.lead;
            }
            for (Entry e : it.entries) {
                g.members.add(new Member(e, dir.variable()));
            }
            g.vetoes.addAll(it.vetoes);
            g.includes.addAll(it.includes);
        }
        g.blocked = blocked;
        blocked = outer;
        parsedGroups.put(name, g);
        return g;
    }

    static boolean containsAny(String s, String chars) {
        for (int i = 0; i < chars.length(); i++) {
            if (s.indexOf(chars.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    /** Whether an item is a pattern item: "~P" or "!~P" at its start. */
    static boolean isPatternItem(String item) {
        return item.startsWith("~") || item.startsWith("!~");
    }

    /** Splits Rust's /regex suffix off a directive: everything after the first top-level "/"; [1] is null without one. */
    static String[] splitSuffix(String directive) {
        int slash = Scanner.first(directive, '/');
        if (slash < 0) {
            return new String[] {directive, null};
        }
        return new String[] {directive.substring(0, slash), trim(directive.substring(slash + 1))};
    }

    /** Splits directive patterns off a target: {@code a[s]{f=v}!~P} gives {@code a[s]{f=v}} and {@code !~P}. */
    static String[] splitTarget(String target) {
        int tilde = Scanner.first(target, '~');
        if (tilde < 0) {
            return new String[] {target, null};
        }
        int cut = tilde > 0 && target.charAt(tilde - 1) == '!' ? tilde - 1 : tilde;
        return new String[] {trim(target.substring(0, cut)), target.substring(cut)};
    }
}
