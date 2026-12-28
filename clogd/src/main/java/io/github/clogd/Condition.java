package io.github.clogd;

import java.util.List;

/**
 * What rules and vetoes test on a record. The core builds channel conditions; the extended profiles build field,
 * span and template conditions.
 */
interface Condition {
    /** Weight in rule selection: more weight is more specific. */
    int weight();

    boolean matches(Lookup lookup);

    /** One record as the conditions see it. */
    record Lookup(LogRecord record, String separator) {}

    static boolean all(List<Condition> conditions, Lookup lookup) {
        for (Condition c : conditions) {
            if (!c.matches(lookup)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Tests a channel name of a rule or veto against a record's channel: a glob, or a name that matches itself and,
     * with a hierarchy separator, its descendants. A quoted (literal) name is never a glob.
     */
    static boolean nameMatches(String name, boolean literal, String channel, String separator) {
        if (!literal && Glob.isGlob(name)) {
            return Glob.matches(name, channel);
        }
        if (name.equals(channel)) {
            return true;
        }
        // A descendant is the name, the separator and at least one more character.
        return !separator.isEmpty()
                && channel.length() > name.length() + separator.length()
                && channel.startsWith(name)
                && channel.startsWith(separator, name.length());
    }

    record ChannelName(String name, boolean literal) {}

    /**
     * The channel test of a channel veto "!name": one or more names, globs or quoted literal names. A veto that
     * holds nothing else is decided by the channel alone.
     */
    record ChannelMatch(List<ChannelName> names) implements Condition {
        @Override
        public int weight() {
            return 1;
        }

        @Override
        public boolean matches(Lookup lookup) {
            return matchesChannel(lookup.record().channel(), lookup.separator());
        }

        boolean matchesChannel(String channel, String separator) {
            for (ChannelName n : names) {
                if (nameMatches(n.name(), n.literal(), channel, separator)) {
                    return true;
                }
            }
            return false;
        }
    }
}
