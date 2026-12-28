package io.github.clogd;

import static io.github.clogd.Scanner.trim;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/** A loaded configuration: the active sinks and a compiled filter per sink. */
public final class Config {
    /**
     * Reserved words that cannot be sink names: LOG_LEVEL would otherwise be both the base level and the directive of a
     * sink "level".
     */
    private static final Set<String> RESERVED_SINKS =
            Set.of("sinks", "context", "level", "group", "include", "exclude", "clogd");

    private final String context;
    private final List<String> sinks;
    private final Map<String, List<Directive>> directives;
    private final Map<String, Filter> filters;
    private final Map<String, Map<String, String>> options;
    private final List<String> unread;
    private final List<Diagnostic> diagnostics;
    private final List<Diagnostic> linted;
    private final List<Parser.NamedDirectives> groups;
    private final EnvExport export;
    private final Map<String, Set<String>> secretOptions;
    private final Map<String, Integer> declarations;

    private Config(Loader l, String context, List<String> sinks, Map<String, List<Directive>> directives,
            Map<String, Filter> filters, Map<String, Map<String, String>> options, List<String> unread,
            List<Parser.NamedDirectives> groups, EnvExport export, Map<String, Set<String>> secretOptions,
            Map<String, Integer> declarations) {
        this.context = context;
        this.sinks = List.copyOf(sinks);
        this.directives = directives;
        this.filters = filters;
        this.options = options;
        this.unread = unread;
        this.diagnostics = List.copyOf(l.d.items);
        this.linted = List.copyOf(l.d.lint);
        this.groups = List.copyOf(groups);
        this.export = export;
        this.secretOptions = secretOptions;
        this.declarations = declarations;
    }

    /** A builder with every setting at its default. */
    public static Builder builder() {
        return new Builder();
    }

    /** The configuration from the process environment with every setting at its default: builder().build(). */
    public static Config fromEnv() {
        return builder().build();
    }

    /** The context; empty when none is set. */
    public Optional<String> context() {
        return Optional.ofNullable(context);
    }

    /** The active sinks, in order, including ones whose filter isOff(). */
    public List<String> sinks() {
        return sinks;
    }

    /** The compiled filter of an active sink. */
    public Optional<Filter> filter(String sink) {
        return Optional.ofNullable(filters.get(Names.key(sink)));
    }

    /** A sink's declared options that are set, by lowercase name. */
    public Map<String, String> options(String sink) {
        return Map.copyOf(options.getOrDefault(Names.key(sink), Map.of()));
    }

    /**
     * The index in Builder.sinks() of the entry an active sink came from: its own, else the first family that matches
     * it. Empty for a sink that is not active, or when no sinks were declared.
     */
    public OptionalInt declaration(String sink) {
        Integer i = declarations.get(Names.key(sink));
        return i == null ? OptionalInt.empty() : OptionalInt.of(i);
    }

    /** A sink's directives, in order, each with the variable it came from. A group reference stays a reference. */
    public List<Directive> effective(String sink) {
        return List.copyOf(directives.getOrDefault(Names.key(sink), List.of()));
    }

    /** The groups that active sinks reference, directly or through other groups. */
    public List<String> groups() {
        return groups.stream().map(Parser.NamedDirectives::name).toList();
    }

    /** A group's directives, in order. */
    public List<Directive> group(String name) {
        String key = Names.key(name);
        return groups.stream().filter(g -> g.name().equals(key)).findFirst()
                .map(g -> List.copyOf(g.directives())).orElse(List.of());
    }

    /** Every diagnostic of the load, warnings included. */
    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    /** The configuration written back out as variables. It holds secrets as given: do not log it. */
    public EnvExport exportEnv() {
        return export;
    }

    /**
     * An opt-in check, never part of diagnostics(): what the profiles found while parsing (such as
     * W_NONPORTABLE_REGEX), then variables under the prefix that nothing read, as W_UNKNOWN_VARIABLE. Globs in ignore
     * skip names that belong to other tools.
     */
    public List<Diagnostic> lint(String... ignore) {
        List<Diagnostic> out = new ArrayList<>(linted);
        for (String name : unread) {
            boolean skip = false;
            for (String g : ignore) {
                skip = skip || Glob.matches(g.toUpperCase(Locale.ROOT), name);
            }
            if (!skip) {
                out.add(new Diagnostic(DiagnosticCode.UNKNOWN_VARIABLE, name, "", "Nothing reads this variable."));
            }
        }
        return out;
    }

    /** The configuration with the values of secret options masked. */
    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("Config[context=").append(context).append(", sinks=").append(sinks);
        for (String sink : sinks) {
            for (Map.Entry<String, String> o : new TreeMap<>(options.getOrDefault(sink, Map.of())).entrySet()) {
                boolean secret = secretOptions.getOrDefault(sink, Set.of()).contains(o.getKey());
                b.append(", ").append(sink).append('.').append(o.getKey()).append('=')
                        .append(secret ? EnvExport.REDACTED : o.getValue());
            }
        }
        return b.append(']').toString();
    }

    static String trimUnderscores(String prefix) {
        int end = prefix.length();
        while (end > 0 && prefix.charAt(end - 1) == '_') {
            end--;
        }
        return prefix.substring(0, end);
    }

    /** The settings of a load. Every default is the safe one. */
    public static final class Builder {
        private Map<String, String> env;
        private String prefix = "LOG_";
        private Map<String, String> defaults = Map.of();
        private List<Sink> sinks;
        private String context;
        private String separator = "";
        private Levels levels = new Levels();
        private Set<Profile> profiles;
        private Dialect regex = Dialect.PORTABLE;
        private OnError onError = OnError.THROW;

        private Builder() {}

        /** The variables; by default System.getenv(). */
        public Builder env(Map<String, String> env) {
            this.env = Map.copyOf(env);
            return this;
        }

        /** The prefix of every variable; default "LOG_". The compact variable is the prefix without its "_". */
        public Builder prefix(String prefix) {
            this.prefix = prefix;
            return this;
        }

        /** The implementation defaults: names without prefix (LEVEL, SINKS, …), "" for the compact variable. */
        public Builder defaults(Map<String, String> defaults) {
            this.defaults = Map.copyOf(defaults);
            return this;
        }

        /**
         * The sinks the implementation provides; by default any sink, with no options. A sink's own entry wins, then
         * the first family that matches it, in this order.
         */
        public Builder sinks(List<Sink> sinks) {
            this.sinks = List.copyOf(sinks);
            return this;
        }

        /** The context as the integration knows it; by default none. LOG_CONTEXT wins. */
        public Builder context(String context) {
            this.context = context;
            return this;
        }

        /**
         * The separator of the channel hierarchy, such as "." or "::"; "" (the default) keeps channels flat.
         *
         * @throws IllegalArgumentException when it contains whitespace, '"', '*' or '?'
         */
        public Builder separator(String separator) {
            if (Parser.containsAny(separator, " \t\n\r\u000b\f\"*?")) {
                throw new IllegalArgumentException(
                        "a channel separator may not contain whitespace, '\"', '*' or '?'");
            }
            this.separator = separator;
            return this;
        }

        /** The level names, with the ones the implementation declares. */
        public Builder levels(Levels levels) {
            this.levels = levels;
            return this;
        }

        /**
         * Narrows the extended profiles to these (Core is always on); by default every profile this build has. Fewer
         * only to test E_UNSUPPORTED.
         *
         * @throws IllegalArgumentException for Spans without Fields
         */
        public Builder profiles(Set<Profile> profiles) {
            if (profiles.contains(Profile.SPANS) && !profiles.contains(Profile.FIELDS)) {
                throw new IllegalArgumentException("the Spans profile needs the Fields profile");
            }
            this.profiles = profiles.isEmpty() ? EnumSet.noneOf(Profile.class) : EnumSet.copyOf(profiles);
            return this;
        }

        /** The dialect of field regexes and patterns; default PORTABLE. */
        public Builder regex(Dialect regex) {
            this.regex = regex;
            return this;
        }

        /** What errors do; default THROW. */
        public Builder onError(OnError onError) {
            this.onError = onError;
            return this;
        }

        /**
         * Reads the configuration by looking names up; only pattern variables are found by prefix.
         *
         * @throws ConfigException with OnError.THROW, when there is an E_ diagnostic
         */
        public Config build() {
            return new Loader(this).load(env != null ? env : System.getenv());
        }
    }

    private record Section(List<String> keys, boolean group, String directive) {}

    /** One load. */
    private static final class Loader {
        final Builder o;
        final ProfileSet profiles;
        final Diagnostics d = new Diagnostics();
        final String prefix;
        final String compact;
        final Map<String, String> vars = new HashMap<>(); // name without prefix, uppercase => winning value
        final Set<String> fromEnv = new HashSet<>();
        final Set<String> defaulted = new HashSet<>(); // names with prefix that have an implementation default
        final Set<String> read = new HashSet<>();

        Loader(Builder o) {
            this.o = o;
            this.profiles = ProfileSet.select(o.profiles, o.regex);
            this.prefix = o.prefix.isEmpty() ? "LOG_" : o.prefix.toUpperCase(Locale.ROOT);
            this.compact = trimUnderscores(prefix);
        }

        String display(String name) {
            return name.isEmpty() ? compact : prefix + name;
        }

        /** Looks a name up and records the read, so unread names can be listed for the lint. */
        String get(String name) {
            read.add(name);
            return vars.get(name);
        }

        /** The variables whose name starts with start, sorted by name. */
        List<PatternVariables.Named> withPrefix(String start) {
            List<PatternVariables.Named> out = new ArrayList<>();
            for (Map.Entry<String, String> e : new TreeMap<>(vars).entrySet()) {
                if (e.getKey().startsWith(start)) {
                    read.add(e.getKey());
                    out.add(new PatternVariables.Named(e.getKey(), e.getValue()));
                }
            }
            return out;
        }

        /** Reads INCLUDE and EXCLUDE after start, by name and by prefix. */
        PatternVariables patternVariables(String start) {
            PatternVariables scope = new PatternVariables();
            for (String kind : List.of("INCLUDE", "EXCLUDE")) {
                List<PatternVariables.Named> found = kind.equals("INCLUDE") ? scope.include : scope.exclude;
                String base = start + kind;
                String value = get(base);
                if (value != null) {
                    found.add(new PatternVariables.Named(display(base), value));
                }
                for (PatternVariables.Named v : withPrefix(base + "_")) {
                    found.add(new PatternVariables.Named(display(v.name()), v.value()));
                }
            }
            return scope;
        }

        private void put(String name, String value, boolean isDefault) {
            name = name.toUpperCase(Locale.ROOT);
            if (value.isEmpty() && !isPatternVariable(name)) {
                return;
            }
            vars.put(name, value);
            if (isDefault) {
                defaulted.add(display(name));
            }
        }

        Config load(Map<String, String> env) {
            // 1. Sources, per name: environment > defaults. Names without prefix, uppercase. An empty value is
            // unset, except for a pattern variable.
            for (Map.Entry<String, String> e : new TreeMap<>(o.defaults).entrySet()) {
                put(e.getKey(), e.getValue(), true);
            }
            Map<String, String> found = new TreeMap<>();
            for (Map.Entry<String, String> e : env.entrySet()) {
                String key = e.getKey().toUpperCase(Locale.ROOT);
                if (key.equals(compact)) {
                    found.put("", e.getValue());
                } else if (key.startsWith(prefix)) {
                    found.put(key.substring(prefix.length()), e.getValue());
                }
            }
            for (Map.Entry<String, String> e : found.entrySet()) {
                fromEnv.add(e.getKey());
                put(e.getKey(), e.getValue(), false);
            }

            // 2. Context: LOG_CONTEXT > set by the integration > none. Never inferred here.
            String context = get("CONTEXT");
            if (context == null) {
                context = o.context == null ? "" : o.context;
            }
            if (trim(context).isEmpty()) {
                context = "";
            } else {
                context = Names.key(context);
                if (!Names.valid(context)) {
                    d.add(DiagnosticCode.INVALID_NAME, display("CONTEXT"), context,
                            "A context is ASCII: a letter, then letters, digits, \"_\" or \"-\".");
                    context = "";
                }
            }

            // 3. The compact variable: sections separated by ";".
            String compactValue = get("");
            List<Section> sections = sections(Scanner.stripComments(compactValue == null ? "" : compactValue));
            List<String> named = new ArrayList<>();
            Map<String, List<Directive>> sectionGroups = new HashMap<>();
            for (Section s : sections) {
                for (String key : s.keys()) {
                    if (s.group()) {
                        sectionGroups.computeIfAbsent(key.substring(1), k -> new ArrayList<>())
                                .add(new Directive(compact, s.directive()));
                    } else if (!key.equals("*") && !named.contains(key)) {
                        named.add(key);
                    }
                }
            }

            // 4. Active sinks: LOG_SINKS_<CONTEXT> (with a context) > LOG_SINKS > named in LOG > stderr.
            String listValue = context.isEmpty() ? null : get("SINKS_" + Names.env(context));
            if (listValue == null) {
                listValue = get("SINKS");
            }
            List<String> namedSinks = null;
            List<String> candidates = new ArrayList<>();
            if (listValue != null) {
                for (String s : Scanner.items(listValue, ',')) {
                    candidates.add(Names.key(s));
                }
            } else if (!named.isEmpty()) {
                candidates = named;
                namedSinks = named;
            } else {
                candidates.add("stderr");
            }
            List<String> sinks = new ArrayList<>();
            for (String sink : candidates) {
                if (sinks.contains(sink)) {
                    continue;
                }
                if (!Names.valid(sink)) {
                    d.add(DiagnosticCode.INVALID_NAME, display("SINKS"), sink,
                            "A sink name is ASCII: a letter, then letters, digits, \"_\" or \"-\".");
                } else if (RESERVED_SINKS.contains(sink) || sink.startsWith("include_") || sink.startsWith("exclude_")) {
                    d.add(DiagnosticCode.RESERVED_SINK, display("SINKS"), sink, "A reserved word cannot be a sink name.");
                } else if (o.sinks != null && declaration(sink) < 0) {
                    d.add(DiagnosticCode.UNKNOWN_SINK, display("SINKS"), sink,
                            "The implementation does not provide this sink.");
                } else {
                    sinks.add(sink);
                }
            }

            // 5. Per active sink, by name: directive, declared options, pattern variables.
            Map<String, Directive> sinkVariables = new HashMap<>();
            Map<String, Map<String, String>> options = new HashMap<>();
            Map<String, Set<String>> secretOptions = new HashMap<>();
            Set<String> secrets = new HashSet<>();
            Map<String, PatternVariables> patterns = new HashMap<>();
            Map<String, Integer> declarations = new HashMap<>();
            for (String sink : sinks) {
                int declared = declaration(sink);
                List<Option> declaredOptions = List.of();
                if (declared >= 0) {
                    declarations.put(sink, declared);
                    declaredOptions = o.sinks.get(declared).options();
                }
                String name = Names.env(sink);
                String directive = get(name);
                if (directive != null) {
                    sinkVariables.put(sink, new Directive(display(name), directive));
                }
                for (Option option : declaredOptions) {
                    String variable = name + "_" + option.name().toUpperCase(Locale.ROOT);
                    String key = option.name().toLowerCase(Locale.ROOT);
                    String value = get(variable);
                    if (value != null) {
                        options.computeIfAbsent(sink, k -> new TreeMap<>()).put(key, value);
                    }
                    if (option.secret()) {
                        secretOptions.computeIfAbsent(sink, k -> new HashSet<>()).add(key);
                        secrets.add(display(variable));
                    }
                }
                patterns.put(sink, patternVariables(name + "_"));
            }
            PatternVariables globalPatterns = patternVariables("");

            // 6. LOG_LEVEL: one level name, the base directive of every sink.
            List<Directive> base = new ArrayList<>();
            String level = get("LEVEL");
            if (level != null) {
                if (o.levels.severity(level).isPresent() && !Parser.containsAny(level, ",|@[{!=~/\"")) {
                    base.add(new Directive(display("LEVEL"), trim(level)));
                } else {
                    d.add(DiagnosticCode.UNKNOWN_LEVEL, display("LEVEL"), level, "LOG_LEVEL takes one level name.");
                }
            }

            // 7. Groups, looked up when referenced: LOG_GROUP_<NAME> replaces "@name:" sections.
            Function<String, List<Directive>> groups = group -> {
                String variable = "GROUP_" + Names.env(group);
                String value = get(variable);
                if (value != null) {
                    return List.of(new Directive(display(variable), value));
                }
                return sectionGroups.get(group);
            };

            // 8. Directives and a compiled filter per active sink.
            Parser parser = new Parser(groups, o.levels, d, profiles, o.onError);
            boolean hasPatterns = profiles.has(Profile.PATTERNS);
            // Include and exclude variables keep records out: unless errors are dropped, losing one stops the sink.
            boolean stops = o.onError != OnError.DROP;
            // Without Patterns, a global include or exclude variable stops every sink.
            if (!hasPatterns && unsupported(globalPatterns, "no sink is", stops)) {
                sinks = List.of();
            }
            int before = d.items.size();
            List<List<Condition>> globalVetoes = hasPatterns ? globalPatterns.vetoes(profiles, d) : List.of();
            if (stops && d.items.size() > before) {
                sinks = List.of(); // a global include or exclude variable is invalid
            }

            Map<String, List<Directive>> directives = new HashMap<>();
            Map<String, Filter> filters = new HashMap<>();
            List<String> built = new ArrayList<>();
            for (String sink : sinks) {
                List<Directive> list = new ArrayList<>(base);
                if (sinkVariables.containsKey(sink)) {
                    list.add(sinkVariables.get(sink));
                } else {
                    for (Section s : sections) {
                        if (!s.group() && (s.keys().contains(sink) || s.keys().contains("*"))) {
                            list.add(new Directive(compact, s.directive()));
                        }
                    }
                }
                PatternVariables scope = patterns.get(sink);
                if (!hasPatterns && unsupported(scope, "the sink is", stops)) {
                    continue;
                }
                // Sink includes stay separate: the filter ORs them with the sink's "~P" items.
                List<List<Condition>> vetoes = new ArrayList<>(globalVetoes);
                List<Condition> includes = List.of();
                if (hasPatterns) {
                    int sinkBefore = d.items.size();
                    vetoes.addAll(scope.excludeVetoes(profiles, d));
                    includes = scope.includeConditions(profiles, d);
                    if (stops && d.items.size() > sinkBefore) {
                        continue; // an include or exclude variable of this sink is invalid
                    }
                }
                Filter filter = Filter.compile(list, parser, vetoes, includes, o.separator);
                if (filter == null) {
                    continue; // blocked: it would lose a veto, pattern item or include
                }
                directives.put(sink, List.copyOf(list));
                filters.put(sink, filter);
                built.add(sink);
            }

            // Only names that came from the environment count for the lint.
            List<String> unread = new ArrayList<>();
            for (String n : new TreeSet<>(fromEnv)) {
                if (!read.contains(n)) {
                    unread.add(display(n));
                }
            }
            unread.sort(null);

            // The variables that took effect: read and set, with their winning value. Empty pattern variables stay
            // (they disable a pattern); unset names are left out.
            Map<String, String> effective = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : vars.entrySet()) {
                if (read.contains(e.getKey())) {
                    effective.put(display(e.getKey()), e.getValue());
                }
            }

            if (o.onError == OnError.THROW && d.items.stream().anyMatch(Diagnostic::isError)) {
                throw new ConfigException(d.items);
            }
            EnvExport export = new EnvExport(prefix, built, directives, parser.groupDirectives, effective, defaulted,
                    namedSinks, secrets);
            return new Config(this, context.isEmpty() ? null : context, built, directives, filters, options, unread,
                    parser.groupDirectives, export, secretOptions, declarations);
        }

        private boolean unsupported(PatternVariables scope, String what, boolean stops) {
            List<String> variables = scope.variables();
            for (String v : variables) {
                d.add(DiagnosticCode.UNSUPPORTED, v, "", "Needs the Patterns profile, which this configuration does "
                        + "not implement" + (stops ? "; " + what + " not built." : "."));
            }
            return stops && !variables.isEmpty();
        }

        private List<Section> sections(String text) {
            List<Section> sections = new ArrayList<>();
            next:
            for (String s : Scanner.split(text, ';')) {
                if (s.isEmpty()) {
                    continue;
                }
                int colon = Scanner.first(s, ':');
                if (colon < 0) {
                    d.add(DiagnosticCode.SECTION_NO_KEY, compact, s, "A section starts with \"keys:\".");
                    continue;
                }
                List<String> keys = new ArrayList<>();
                int groupKeys = 0;
                for (String raw : Scanner.split(s.substring(0, colon), '|')) {
                    String key;
                    if (raw.equals("*") || raw.isEmpty()) {
                        key = raw;
                    } else if (raw.startsWith("@")) {
                        key = "@" + Names.key(raw.substring(1));
                        groupKeys++;
                    } else {
                        key = Names.key(raw);
                    }
                    keys.add(key);
                }
                if (keys.contains("")) {
                    d.add(DiagnosticCode.SECTION_EMPTY_KEY, compact, s, "Empty key.");
                    continue;
                }
                for (String k : keys) {
                    if (!k.equals("*") && !Names.valid(k.startsWith("@") ? k.substring(1) : k)) {
                        d.add(DiagnosticCode.INVALID_NAME, compact, k,
                                "Sink and group names are ASCII: a letter, then letters, digits, \"_\" or \"-\".");
                        continue next;
                    }
                }
                if (groupKeys != 0 && groupKeys != keys.size()) {
                    d.add(DiagnosticCode.SECTION_MIXED_KEYS, compact, s, "A section names sinks or groups, not both.");
                    continue;
                }
                sections.add(new Section(keys, groupKeys != 0, s.substring(colon + 1)));
            }
            return sections;
        }

        /**
         * The index in Builder.sinks() of the sink's own entry, else of the first family (a name with "*" or "?") that
         * matches it; -1 when there is none.
         */
        private int declaration(String sink) {
            if (o.sinks == null) {
                return -1;
            }
            for (int i = 0; i < o.sinks.size(); i++) {
                if (Names.key(o.sinks.get(i).name()).equals(sink)) {
                    return i;
                }
            }
            for (int i = 0; i < o.sinks.size(); i++) {
                String key = Names.key(o.sinks.get(i).name());
                if (Glob.isGlob(key) && Glob.matches(key, sink)) {
                    return i;
                }
            }
            return -1;
        }

        private static boolean isPatternVariable(String name) {
            for (String part : name.split("_", -1)) {
                if (part.equals("INCLUDE") || part.equals("EXCLUDE")) {
                    return true;
                }
            }
            return false;
        }
    }
}
