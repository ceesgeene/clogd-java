package io.github.clogd;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The configuration written back out as variables, from Config.exportEnv().
 *
 * <p>Every form holds the variables' values as given, secrets included: do not log them. redacted() gives the same
 * forms with the values of secret options masked, for showing a configuration to people.
 */
public final class EnvExport {
    /** What a secret value is replaced with. */
    public static final String REDACTED = "[redacted]";

    private final String prefix;
    private final List<String> sinks;
    private final Map<String, List<Directive>> directives;
    private final List<Parser.NamedDirectives> groups;
    private final Map<String, String> effective; // variables that took effect, with prefix
    private final Set<String> defaulted; // names, with prefix, that have an implementation default
    private final List<String> namedSinks; // sinks named by LOG sections, when they set the list; else null
    private final Set<String> secrets; // names, with prefix, of secret options

    EnvExport(String prefix, List<String> sinks, Map<String, List<Directive>> directives,
            List<Parser.NamedDirectives> groups, Map<String, String> effective, Set<String> defaulted,
            List<String> namedSinks, Set<String> secrets) {
        this.prefix = prefix;
        this.sinks = List.copyOf(sinks);
        this.directives = Map.copyOf(directives);
        this.groups = List.copyOf(groups);
        this.effective = new TreeMap<>(effective);
        this.defaulted = Set.copyOf(defaulted);
        this.namedSinks = namedSinks == null ? null : List.copyOf(namedSinks);
        this.secrets = Set.copyOf(secrets);
    }

    /**
     * The same export with the values of secret options masked. It does not load back to the same configuration: use
     * it for display only.
     */
    public EnvExport redacted() {
        Map<String, String> masked = new TreeMap<>(effective);
        masked.replaceAll((k, v) -> secrets.contains(k) ? REDACTED : v);
        return new EnvExport(prefix, sinks, directives, groups, masked, defaulted, namedSinks, secrets);
    }

    /** The redacted export. */
    @Override
    public String toString() {
        return "EnvExport" + redacted().effective;
    }

    /** The variables that took effect, with prefix: loaded again with the same settings, they build the same configuration. */
    public Map<String, String> effective() {
        return new TreeMap<>(effective);
    }

    /**
     * One variable per thing: LOG_&lt;SINK&gt; per active sink and LOG_GROUP_&lt;NAME&gt; per referenced group, each the
     * last lead followed by every item in order; no LOG and no LOG_LEVEL. Options, patterns and context stay as they
     * are.
     */
    public Map<String, String> expanded() {
        Map<String, String> env = effective();
        env.remove(compactName());
        env.remove(prefix + "LEVEL");
        if (namedSinks != null) {
            env.put(prefix + "SINKS", String.join(",", namedSinks)); // LOG sections named them
        }
        for (String sink : sinks) {
            String directive = merge(directives.getOrDefault(sink, List.of()));
            if (!directive.isEmpty()) {
                env.put(prefix + Names.env(sink), directive);
            }
        }
        for (Parser.NamedDirectives g : groups) {
            env.put(prefix + "GROUP_" + Names.env(g.name()), merge(g.directives()));
        }
        return env;
    }

    /**
     * expanded() with sink and group directives folded into LOG sections, except where a default exists for that
     * variable: the default would replace the section again on loading.
     */
    public Map<String, String> compact() {
        Map<String, String> env = expanded();
        List<String> sections = new ArrayList<>();
        List<String> folded = new ArrayList<>();
        for (String sink : sinks) {
            String name = prefix + Names.env(sink);
            if (env.containsKey(name) && !defaulted.contains(name)) {
                sections.add(sink + ": " + env.remove(name));
                folded.add(sink);
            }
        }
        for (Parser.NamedDirectives g : groups) {
            String name = prefix + "GROUP_" + Names.env(g.name());
            if (env.containsKey(name) && !defaulted.contains(name)) {
                sections.add("@" + g.name() + ": " + env.remove(name));
            }
        }

        // LOG_SINKS can go when the sections name exactly the active sinks and nothing else sets the list.
        String listName = prefix + "SINKS";
        boolean byContext = env.keySet().stream().anyMatch(n -> n.startsWith(listName + "_"));
        if (env.containsKey(listName)) {
            List<String> listed = new ArrayList<>();
            for (String s : Scanner.items(env.get(listName), ',')) {
                listed.add(Names.key(s));
            }
            if (!defaulted.contains(listName) && !byContext && folded.equals(sinks) && listed.equals(sinks)) {
                env.remove(listName);
            }
        }
        if (!sections.isEmpty()) {
            env.put(compactName(), String.join("; ", sections));
        }
        return env;
    }

    private String compactName() {
        return Config.trimUnderscores(prefix);
    }

    /**
     * Joins directives into one: the last lead, then every item in order. A /regex suffix becomes a ~"regex" item,
     * because the suffix may only end a directive.
     */
    static String merge(List<Directive> directives) {
        String lead = "";
        List<String> items = new ArrayList<>();
        for (Directive d : directives) {
            String[] split = Parser.splitSuffix(Scanner.stripComments(d.directive()));
            List<String> parts = Scanner.split(split[0], ',');
            for (int position = 0; position < parts.size(); position++) {
                String item = parts.get(position);
                if (item.isEmpty()) {
                    continue;
                }
                if (position == 0 && Scanner.last(item, '=') < 0 && !Parser.containsAny(item, "|@[{!~\"")) {
                    lead = item; // only the last lead counts
                } else {
                    items.add(item);
                }
            }
            String suffix = split[1];
            if (suffix == null || suffix.isEmpty()) {
                continue;
            }
            if (suffix.indexOf('#') >= 0) {
                items.add("~" + suffix); // invalid as a suffix, so kept unquoted: it stays invalid
            } else {
                // escaped, so the quoted pattern reads back the same
                items.add("~\"" + suffix.replace("\\", "\\\\").replace("\"", "\\\"") + "\"");
            }
        }
        if (!lead.isEmpty()) {
            items.add(0, lead);
        }
        return String.join(", ", items);
    }
}
