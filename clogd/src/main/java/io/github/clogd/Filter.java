package io.github.clogd;

import io.github.clogd.Condition.ChannelMatch;
import io.github.clogd.Rule.LevelRange;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One sink's compiled filter. Safe to share between threads: it is immutable apart from its per-channel cache, a
 * ConcurrentHashMap filled once per new channel.
 */
public final class Filter {
    /** What a channel needs: the range of its static rule (or the default), and its conditional rules. */
    private record ForChannel(LevelRange levels, List<Rule> conditional) {}

    private static final ForChannel VETOED = new ForChannel(new LevelRange(Level.OFF.severity()), List.of());

    private final LevelRange defaultLevels;
    private final List<Rule> rules; // most specific first
    /** The vetoes that test the channel alone, resolved in the cache. */
    private final List<ChannelMatch> channelVetoes = new ArrayList<>();
    /** Every other veto: each a list of conditions (AND); the list is OR'd. */
    private final List<List<Condition>> vetoes = new ArrayList<>();
    private final String separator;
    /** Whether a rule or veto reads more than the level and the channel; decided once. */
    private final boolean needsRecord;
    private final ConcurrentHashMap<String, ForChannel> cache = new ConcurrentHashMap<>();

    private Filter(LevelRange defaultLevels, List<Rule> rules, List<List<Condition>> vetoes, String separator) {
        this.defaultLevels = defaultLevels;
        List<Rule> sorted = new ArrayList<>(rules);
        sorted.sort(Rule::compare);
        this.rules = List.copyOf(sorted);
        for (List<Condition> v : vetoes) {
            if (v.size() == 1 && v.get(0) instanceof ChannelMatch c) {
                channelVetoes.add(c);
            } else {
                this.vetoes.add(List.copyOf(v));
            }
        }
        this.separator = separator;
        this.needsRecord = !this.vetoes.isEmpty() || this.rules.stream().anyMatch(r -> !r.conditions.isEmpty());
    }

    /** Builds a sink's filter from its directives; null when a directive is blocked: the sink must not be built. */
    static Filter compile(List<Directive> directives, Parser parser, List<List<Condition>> vetoes,
            List<Condition> includes, String separator) {
        boolean blocked = false;
        LevelRange defaultLevels = new LevelRange(Level.WARNING.severity());
        List<Rule> rules = new ArrayList<>();
        List<List<Condition>> allVetoes = new ArrayList<>(vetoes);
        List<Condition> allIncludes = new ArrayList<>(includes);
        for (Directive d : directives) {
            Parser.Parsed parsed = parser.directive(d.directive(), d.variable());
            blocked = blocked || parsed.blocked();
            if (parsed.lead() != null) {
                defaultLevels = parsed.lead(); // the last default wins
            }
            for (Parser.ResolvedRule r : parsed.rules()) {
                rules.add(new Rule(r.channel(), r.anyChannel(), r.literal(), r.conditions(), r.levels(), rules.size()));
            }
            allVetoes.addAll(parsed.vetoes());
            allIncludes.addAll(parsed.includes());
        }
        // "~P" items and the sink's include variables are OR'd: drop records that match none.
        if (!allIncludes.isEmpty()) {
            allVetoes.add(allIncludes);
        }
        return blocked ? null : new Filter(defaultLevels, rules, allVetoes, separator);
    }

    /** The full decision on a record: rules, then vetoes. Call it after the adapter's processors have run. */
    public boolean allows(LogRecord record) {
        int severity = clamp(record.level());
        ForChannel channel = forChannel(record.channel());

        // Fast path: nothing for this channel reads the record, so the level decides alone.
        if (channel.conditional().isEmpty()) {
            if (!channel.levels().passes(severity)) {
                return false;
            }
            if (vetoes.isEmpty()) {
                return true;
            }
        }

        Condition.Lookup lookup = new Condition.Lookup(record, separator);
        LevelRange levels = channel.levels();
        for (Rule rule : channel.conditional()) {
            if (Condition.all(rule.conditions, lookup)) {
                levels = rule.levels;
                break;
            }
        }
        if (!levels.passes(severity)) {
            return false;
        }
        for (List<Condition> v : vetoes) {
            if (Condition.all(v, lookup)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A cheap upper bound with only the severity and the channel: false when no record of them can pass. Channel
     * vetoes included.
     */
    public boolean mayAllow(int severity, String channel) {
        severity = clamp(severity);
        ForChannel c = forChannel(channel);
        if (c.levels().passes(severity)) {
            return true;
        }
        for (Rule rule : c.conditional()) {
            if (rule.levels.passes(severity)) {
                return true;
            }
        }
        return false;
    }

    /**
     * False when levels and channel vetoes decide alone: mayAllow() is then the whole decision, and an adapter can skip
     * building a record for it.
     */
    public boolean needsRecord() {
        return needsRecord;
    }

    /** Whether the filter passes nothing: then do not build the sink. */
    public boolean isOff() {
        if (defaultLevels.min() < Level.OFF.severity()) {
            return false;
        }
        for (Rule r : rules) {
            if (r.levels.min() < Level.OFF.severity()) {
                return false;
            }
        }
        return true;
    }

    /** The lowest severity any rule can pass; adapters use it as a cheap global threshold. */
    public int floor() {
        int floor = defaultLevels.min();
        for (Rule r : rules) {
            floor = Math.min(floor, r.levels.min());
        }
        return floor;
    }

    private ForChannel forChannel(String channel) {
        ForChannel c = cache.get(channel);
        return c != null ? c : cache.computeIfAbsent(channel, this::resolveChannel);
    }

    private ForChannel resolveChannel(String channel) {
        for (ChannelMatch v : channelVetoes) {
            if (v.matchesChannel(channel, separator)) {
                return VETOED;
            }
        }
        // Rules with conditions sort before all static rules, so the first static match is the most specific.
        LevelRange levels = defaultLevels;
        List<Rule> conditional = new ArrayList<>();
        for (Rule r : rules) {
            if (!r.matchesChannel(channel, separator)) {
                continue;
            }
            if (!r.conditions.isEmpty()) {
                conditional.add(r);
                continue;
            }
            levels = r.levels;
            break;
        }
        return new ForChannel(levels, List.copyOf(conditional));
    }

    /** Counts a severity outside 1-24 as the nearest end of the scale, so "off" drops it. */
    private static int clamp(int severity) {
        return Math.max(Level.TRACE.severity(), Math.min(severity, 24));
    }
}
