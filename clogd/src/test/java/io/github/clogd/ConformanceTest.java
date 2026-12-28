package io.github.clogd;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.clogd.spec.ClogdSpec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * The shared conformance vectors, from the clogd-spec artifact; CLOGD_VECTORS points the runner at a directory of
 * vector files instead, such as a spec checkout's conformance/vectors.
 */
class ConformanceTest {
    private static Map<String, String> vectorFiles() {
        String dir = System.getenv("CLOGD_VECTORS");
        if (dir == null || dir.isEmpty()) {
            return ClogdSpec.vectors();
        }
        Map<String, String> files = new TreeMap<>();
        try (Stream<Path> paths = Files.list(Path.of(dir))) {
            for (Path p : paths.filter(p -> p.toString().endsWith(".json")).toList()) {
                files.put(p.getFileName().toString(), Files.readString(p, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (files.isEmpty()) {
            throw new IllegalStateException("CLOGD_VECTORS=" + dir + " holds no vector files");
        }
        return files;
    }

    @TestFactory
    @SuppressWarnings("unchecked")
    Stream<DynamicTest> vectors() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Map.Entry<String, String> file : vectorFiles().entrySet()) {
            for (Object v : (List<Object>) Json.parse(file.getValue())) {
                Map<String, Object> vector = (Map<String, Object>) v;
                tests.add(DynamicTest.dynamicTest(file.getKey() + ": " + vector.get("name"), () -> run(vector)));
            }
        }
        return tests.stream();
    }

    /** A record from a vector case. Fields named "message" or "template" are ordinary fields. */
    record VectorRecord(String channel, int level, String message, Optional<String> template,
            Map<String, Object> fields, SpanList spans) implements LogRecord, HasSpans {
        @Override
        public Object field(String path) {
            return LogRecord.dig(fields, path);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T get(Map<String, Object> m, String key, T fallback) {
        Object v = m.get(key);
        return v == null ? fallback : (T) v;
    }

    /** The profiles to load a vector with; null when this build cannot run it. */
    private static Set<Profile> profiles(Map<String, Object> vector) {
        List<String> names = new ArrayList<>();
        names.add(get(vector, "profile", "core"));
        List<String> implementsList = get(vector, "implements", null);
        if (implementsList != null) {
            names.addAll(implementsList);
        }
        for (String n : names) {
            if (!Profile.valueOf(n.toUpperCase(java.util.Locale.ROOT)).implemented()) {
                return null;
            }
        }
        Set<Profile> out = EnumSet.noneOf(Profile.class);
        if (implementsList != null) {
            for (String n : implementsList) {
                out.add(Profile.valueOf(n.toUpperCase(java.util.Locale.ROOT)));
            }
            return out;
        }
        for (Profile p : Profile.values()) {
            if (p.implemented()) {
                out.add(p);
            }
        }
        return out;
    }

    private static OnError mode(Map<String, Object> vector) {
        return OnError.valueOf(get(vector, "on_error", "throw").toUpperCase(java.util.Locale.ROOT));
    }

    private record Loaded(Config config, List<Diagnostic> diagnostics) {}

    private static Loaded load(Map<String, Object> vector, Map<String, String> env, Set<Profile> profiles, OnError mode) {
        Config.Builder b = Config.builder().env(env).profiles(profiles).onError(mode)
                .separator(get(vector, "separator", ""));
        String context = get(vector, "context", null);
        if (context != null) {
            b.context(context);
        }
        if ("native".equals(vector.get("regex"))) {
            b.regex(Dialect.NATIVE);
        }
        try {
            Config config = b.build();
            return new Loaded(config, config.diagnostics());
        } catch (ConfigException e) {
            return new Loaded(null, e.diagnostics());
        }
    }

    private static List<String> codes(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(d -> d.code().code()).toList();
    }

    @SuppressWarnings("unchecked")
    private static void checkCases(Map<String, Object> vector, Config config, String label, List<String> failures) {
        Levels levels = new Levels();
        List<Object> cases = get(vector, "cases", List.of());
        for (int i = 0; i < cases.size(); i++) {
            Map<String, Object> c = (Map<String, Object>) cases.get(i);
            int severity = levels.severity((String) c.get("level")).orElseThrow();
            List<Span> spans = new ArrayList<>();
            List<Object> spanList = get(c, "spans", List.of());
            for (Object s : spanList) {
                Map<String, Object> span = (Map<String, Object>) s;
                spans.add(new Span((String) span.get("name"), get(span, "fields", Map.of())));
            }
            VectorRecord record = new VectorRecord((String) c.get("channel"), severity, get(c, "message", ""),
                    Optional.ofNullable((String) c.get("template")), get(c, "fields", Map.of()), new SpanList(spans));
            Filter f = config.filter(get(vector, "sink", "")).orElse(null);
            boolean allowed = f != null && !f.isOff() && f.allows(record);
            if (allowed != (Boolean) c.get("expect")) {
                failures.add(label + "case " + i + ": expected " + c.get("expect") + ", got " + allowed + ": " + c);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void run(Map<String, Object> vector) {
        Set<Profile> profiles = profiles(vector);
        Assumptions.assumeTrue(profiles != null, "needs a profile this build does not implement");
        List<String> failures = new ArrayList<>();
        Map<String, String> env = get(vector, "env", Map.of());

        // The diagnostics, active sinks, effective directives and cases.
        Loaded loaded = load(vector, env, profiles, mode(vector));
        List<String> expected = get(vector, "diagnostics", null);
        if (expected != null && !codes(loaded.diagnostics()).equals(expected)) {
            failures.add("diagnostics: expected " + expected + ", got " + codes(loaded.diagnostics()));
        }
        if (loaded.config() == null) {
            if (vector.containsKey("sinks") || vector.containsKey("effective") || vector.containsKey("cases")) {
                failures.add("refused, but the vector has sinks, effective or cases");
            }
        } else {
            List<String> sinks = get(vector, "sinks", null);
            if (sinks != null && !loaded.config().sinks().equals(sinks)) {
                failures.add("active sinks: expected " + sinks + ", got " + loaded.config().sinks());
            }
            String effective = get(vector, "effective", null);
            if (effective != null) {
                String got = String.join(", ", loaded.config().effective(get(vector, "sink", "")).stream()
                        .map(Directive::directive).toList());
                if (!got.equals(effective)) {
                    failures.add("effective directives: expected '" + effective + "', got '" + got + "'");
                }
            }
            checkCases(vector, loaded.config(), "", failures);
        }

        // The round trip: each export form loads to the same configuration, with the same diagnostics. Expanded and
        // compact are written from what was parsed, so a LOG section without a usable key and an invalid LOG_LEVEL
        // leave no diagnostic behind there.
        Config source = loaded.config() != null ? loaded.config() : load(vector, env, profiles, OnError.DROP).config();
        if (source == null) {
            failures.add("round trip: not even loaded with DROP");
        } else {
            EnvExport export = source.exportEnv();
            Map<String, Map<String, String>> forms = Map.of(
                    "effective", export.effective(), "expanded", export.expanded(), "compact", export.compact());
            for (String form : List.of("effective", "expanded", "compact")) {
                List<Diagnostic> kept = loaded.diagnostics().stream()
                        .filter(d -> form.equals("effective")
                                || (!d.code().code().startsWith("E_SECTION_") && !d.variable().endsWith("LEVEL")))
                        .toList();
                Loaded again = load(vector, forms.get(form), profiles, mode(vector));
                if (!codes(kept).equals(codes(again.diagnostics()))) {
                    failures.add(form + ": diagnostics: expected " + codes(kept) + ", got " + codes(again.diagnostics())
                            + " from " + forms.get(form));
                }
                boolean refused = mode(vector) == OnError.THROW && kept.stream().anyMatch(Diagnostic::isError);
                if (refused != (again.config() == null)) {
                    failures.add(form + ": refused: expected " + refused + ", got " + (again.config() == null));
                }
                if (loaded.config() != null && again.config() != null) {
                    if (!loaded.config().sinks().equals(again.config().sinks())) {
                        failures.add(form + ": active sinks: expected " + loaded.config().sinks() + ", got "
                                + again.config().sinks());
                    }
                    checkCases(vector, again.config(), form + ": ", failures);
                }
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }
}
