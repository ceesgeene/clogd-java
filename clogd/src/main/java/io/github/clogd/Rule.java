package io.github.clogd;

import java.util.List;

/** One rule: a channel (or any), conditions that must all match, and a level range. */
final class Rule {
    /** The ceiling of a range without one. */
    static final int NO_CEILING = 1 << 30;

    /** A threshold (the lowest severity that passes) and a ceiling (the lowest severity above min..max). */
    record LevelRange(int min, int below) {
        LevelRange(int min) {
            this(min, NO_CEILING);
        }

        boolean passes(int severity) {
            return severity >= min && severity < below;
        }
    }

    final String channel; // exact name or glob
    final boolean anyChannel; // no channel name: any channel
    final boolean literal; // a quoted channel name: never a glob
    final List<Condition> conditions;
    final LevelRange levels;
    final int[] specificity;

    Rule(String channel, boolean anyChannel, boolean literal, List<Condition> conditions, LevelRange levels, int order) {
        this.channel = channel;
        this.anyChannel = anyChannel;
        this.literal = literal;
        this.conditions = List.copyOf(conditions);
        this.levels = levels;
        this.specificity = specificity(order);
    }

    boolean matchesChannel(String channel, String separator) {
        return anyChannel || Condition.nameMatches(this.channel, literal, channel, separator);
    }

    boolean isGlob() {
        return !anyChannel && !literal && Glob.isGlob(channel);
    }

    /**
     * Orders rules: conditions first, then any channel name over none, the longest literal prefix (a glob's
     * characters before the first "*" or "?", or a whole name), the most literal characters, a name over a glob,
     * more filters, later definition. For the channel a rule is chosen for, a matching name is the channel itself or
     * one of its ancestors, so the exact match always has the longest prefix.
     */
    private int[] specificity(int order) {
        int prefix = 0;
        int literals = 0;
        if (anyChannel) {
            // no name
        } else if (isGlob()) {
            String head = channel.replace('?', '*');
            int star = head.indexOf('*');
            prefix = head.codePointCount(0, star);
            String rest = channel.replace("*", "").replace("?", "");
            literals = rest.codePointCount(0, rest.length());
        } else {
            prefix = channel.codePointCount(0, channel.length());
            literals = prefix;
        }
        int weight = 0;
        for (Condition c : conditions) {
            weight += c.weight();
        }
        return new int[] {
            conditions.isEmpty() ? 0 : 1, anyChannel ? 0 : 1, prefix, literals, !anyChannel && !isGlob() ? 1 : 0,
            weight, order
        };
    }

    /** Most specific first. */
    static int compare(Rule a, Rule b) {
        return java.util.Arrays.compare(b.specificity, a.specificity);
    }
}
