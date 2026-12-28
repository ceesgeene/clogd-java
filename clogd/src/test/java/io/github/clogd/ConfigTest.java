package io.github.clogd;

import static io.github.clogd.TestRecord.allows;
import static io.github.clogd.TestRecord.codes;
import static io.github.clogd.TestRecord.filter;
import static io.github.clogd.TestRecord.load;
import static io.github.clogd.TestRecord.rec;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class ConfigTest {
    private static Config.Builder env(String... pairs) {
        Map<String, String> env = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            env.put(pairs[i], pairs[i + 1]);
        }
        return Config.builder().env(env);
    }

    @Test
    void errorsRefuseTheConfigurationByDefault() {
        ConfigException e = assertThrows(ConfigException.class, () -> env("LOG_STDERR", "warnig, app=debug").build());
        assertEquals(DiagnosticCode.UNKNOWN_LEVEL, e.diagnostics().get(0).code());
        assertTrue(e.getMessage().startsWith("the logging configuration has 1 error:"));

        Config config = env("LOG_STDERR", "warnig, app=debug").onError(OnError.DROP).build();
        assertEquals(List.of("E_UNKNOWN_LEVEL"), codes(config));
        assertTrue(allows(config, "stderr", rec("app", Level.DEBUG)));
    }

    @Test
    void sinkNamesAreLookedUpByKey() {
        Config config = env("LOG_SINKS", "My-Sink", "LOG_MY_SINK", "error").build();
        assertEquals(List.of("my_sink"), config.sinks());
        assertTrue(config.filter("my-sink").isPresent());
        assertEquals("LOG_MY_SINK", config.effective("MY_SINK").get(0).variable());
    }

    @Test
    void onlyDeclaredOptionsAreRead() {
        Config config = env("LOG_FILE_PATH", "/tmp/a.log", "LOG_FILE_SECRET", "x", "LOG_SINKS", "file")
                .sinks(List.of(Sink.of("file", Option.of("path")))).build();
        assertEquals(Map.of("path", "/tmp/a.log"), config.options("file"));
        assertEquals("LOG_FILE_SECRET", config.lint().get(0).variable());
    }

    @Test
    void theEnvironmentBeatsDefaults() {
        Config config = env("LOG_STDERR", "info", "LOG_SINKS", "stderr")
                .defaults(Map.of("STDERR", "debug", "FILE", "error")).build();
        assertEquals(List.of("stderr"), config.sinks());
        assertEquals("info", config.effective("stderr").get(0).directive());
    }

    @Test
    void logLevelIsTheBaseOfEverySinkAndTakesOneName() {
        Config config = env("LOG_LEVEL", "error", "LOG_STDERR", "app=debug").build();
        assertEquals(List.of("error", "app=debug"),
                config.effective("stderr").stream().map(Directive::directive).toList());
        assertFalse(allows(config, "stderr", rec("php", Level.WARNING)));
        assertEquals(List.of("E_UNKNOWN_LEVEL"), codes(env("LOG_LEVEL", "error, app=debug").onError(OnError.DROP).build()));
    }

    @Test
    void reservedAndUnknownSinks() {
        Config config = env("LOG_SINKS", "stderr,mail").sinks(List.of(Sink.of("stderr"))).build();
        assertEquals(List.of("stderr"), config.sinks());
        assertEquals(List.of("W_UNKNOWN_SINK"), codes(config)); // a warning: not refused
        ConfigException e = assertThrows(ConfigException.class, () -> env("LOG_SINKS", "stderr,include_x").build());
        assertEquals(DiagnosticCode.RESERVED_SINK, e.diagnostics().get(0).code());
    }

    @Test
    void contextSelectsItsSinkList() {
        assertEquals(List.of("file"), env("LOG_SINKS", "stderr", "LOG_SINKS_CLI", "file").context("cli").build().sinks());
        assertEquals(List.of("stderr"), env("LOG_SINKS", "stderr", "LOG_SINKS_CLI", "file").context("web").build().sinks());
        Config config = env("LOG_SINKS", "stderr", "LOG_SINKS_CLI", "file", "LOG_CONTEXT", "cli").context("web").build();
        assertEquals(List.of("file"), config.sinks());
        assertEquals(Optional.of("cli"), config.context());
        assertEquals(Optional.empty(), env().build().context());
    }

    @Test
    void compactFormWithCommentsAndSections() {
        Config config = load(Map.of("LOG", "# defaults\n*: warning;\nstderr: app=debug;\n@noise: off, cron;\nfile: error, @noise"));
        assertEquals(List.of("stderr", "file"), config.sinks());
        assertTrue(allows(config, "stderr", rec("app", Level.DEBUG)));
        assertFalse(allows(config, "file", rec("cron", Level.EMERGENCY)));
        assertEquals(List.of("noise"), config.groups());
        assertEquals(" off, cron", config.group("Noise").get(0).directive());
    }

    @Test
    void sectionsNeedAKeyAndSeparators() {
        Config config = env("LOG", "error; stderr: info, dblog: error").onError(OnError.DROP).build();
        assertEquals(List.of("E_SECTION_NO_KEY", "E_MISSING_SEPARATOR"), codes(config));
    }

    @Test
    void customLevels() {
        Filter f = filter(env("LOG_STDERR", "verbose").levels(new Levels(Map.of("verbose", 3))).build(), "stderr");
        assertTrue(f.mayAllow(3, "app"));
        assertFalse(f.mayAllow(2, "app"));
    }

    @Test
    void aCustomPrefix() {
        Config config = env("APP_LOG", "stderr: error", "LOG", "stderr: debug").prefix("APP_LOG_").build();
        assertEquals("APP_LOG", config.effective("stderr").get(0).variable());
        assertFalse(allows(config, "stderr", rec("x", Level.WARNING)));
    }

    @Test
    void invalidSettingsAreIllegalArguments() {
        for (String separator : List.of("*", " / ")) {
            assertThrows(IllegalArgumentException.class, () -> Config.builder().separator(separator));
        }
        assertThrows(IllegalArgumentException.class, () -> Config.builder().profiles(Set.of(Profile.CORE, Profile.SPANS)));
    }

    // --- Filter ---

    @Test
    void levelOnlyFiltersNeedNoRecordAndReadNoField() {
        Filter f = filter(load(Map.of("LOG_STDERR", "warning, app=debug, !php")), "stderr");
        assertFalse(f.needsRecord());
        TestRecord record = rec("app", Level.DEBUG);
        assertTrue(f.allows(record));
        assertEquals(0, record.lookups);
        assertFalse(f.mayAllow(21, "php")); // the channel veto, without a record
        assertEquals(Level.DEBUG.severity(), f.floor());
    }

    @Test
    void aRangeEndsWithTheBandOfItsMax() {
        Filter f = filter(load(Map.of("LOG_STDERR", "off, app=info..warning")), "stderr");
        assertTrue(f.mayAllow(16, "app"));
        assertFalse(f.mayAllow(17, "app"));
        assertFalse(f.mayAllow(8, "app"));
    }

    @Test
    void aSinkThatPassesNothingIsOff() {
        assertTrue(filter(load(Map.of("LOG_STDERR", "off")), "stderr").isOff());
        assertFalse(filter(load(Map.of("LOG_STDERR", "off, app=error")), "stderr").isOff());
    }

    @Test
    void severitiesOutsideTheScaleCountAsItsNearestEnd() {
        Filter f = filter(load(Map.of("LOG_STDERR", "warning, cron=off, app=error..emergency, debug=trace..trace")), "stderr");
        for (int severity : new int[] {25, 99, Integer.MAX_VALUE}) {
            assertFalse(f.allows(new TestRecord("cron", severity)));
            assertFalse(f.mayAllow(severity, "cron"));
            assertTrue(f.allows(new TestRecord("app", severity)));
            assertTrue(f.mayAllow(severity, "app"));
        }
        assertTrue(f.allows(new TestRecord("debug", 0)));
        assertFalse(f.allows(new TestRecord("php", -5)));
    }

    // --- Channel hierarchy ---

    @Test
    void nameMatches() {
        assertTrue(Condition.nameMatches("orders", false, "orders.payment", "."));
        assertFalse(Condition.nameMatches("orders", false, "orderservice", "."));
        assertFalse(Condition.nameMatches("orders", false, "orders.payment", ""));
        assertTrue(Condition.nameMatches("a", true, "a::b", "::"));
        assertFalse(Condition.nameMatches("a*", true, "ab", ""));
        assertTrue(Condition.nameMatches("a*", false, "ab", ""));
    }

    @Test
    void aSeparatorMakesRulesCoverDescendants() {
        Map<String, String> vars = Map.of("LOG_STDERR", "warning, orders=debug, orders::legacy=error, order*=info");
        Filter f = filter(Config.builder().env(vars).separator("::").build(), "stderr");
        assertTrue(f.mayAllow(5, "orders::payment")); // ancestor beats glob
        assertFalse(f.mayAllow(13, "orders::legacy::import")); // the deeper ancestor wins
        assertTrue(f.mayAllow(9, "orderservice")); // not a descendant: the glob
        assertTrue(f.mayAllow(9, "ordersx::a")); // not a descendant of orders: the glob order*
        assertFalse(filter(load(vars), "stderr").mayAllow(5, "orders::payment")); // flat: the glob
    }

    @Test
    void aTrailingSeparatorMakesNoDescendant() {
        Filter f = filter(env("LOG_STDERR", "warning, app=debug").separator(".").build(), "stderr");
        assertTrue(f.mayAllow(5, "app.db"));
        assertFalse(f.mayAllow(5, "app."));
    }

    @Test
    void aVetoDropsDescendantsToo() {
        Filter f = filter(env("LOG_STDERR", "debug, !app::health").separator("::").build(), "stderr");
        assertFalse(f.mayAllow(21, "app::health::probe"));
        assertTrue(f.mayAllow(21, "app::healthy"));
    }

    @Test
    void theFilterIsSafeForConcurrentUse() throws Exception {
        Filter f = filter(load(Map.of("LOG_STDERR", "warning, app*=debug, !app.health")), "stderr");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int g = 0; g < 8; g++) {
                int start = g * 500;
                results.add(pool.submit(() -> {
                    boolean all = true;
                    for (int i = 0; i < 500; i++) {
                        all &= f.mayAllow(5, "app." + ((start + i) % 97));
                    }
                    return all;
                }));
            }
            for (Future<Boolean> r : results) {
                assertTrue(r.get());
            }
        } finally {
            pool.shutdown();
        }
    }

    // --- Sinks and options ---

    @Test
    void aSinkFamilyLetsTheEnvironmentAddSinksOfOneKind() {
        Config config = env(
                "LOG_SINKS", "stderr,file_errors,file_audit,file_app,syslog",
                "LOG_FILE_ERRORS_PATH", "/var/log/errors.log",
                "LOG_FILE_AUDIT_PATH", "/var/log/audit.log",
                "LOG_FILE_AUDIT_MODE", "0600",
                "LOG_FILE_APP_PATH", "/var/log/app.log",
                "LOG_FILE_APP_ROTATE", "daily")
                .sinks(List.of(
                        Sink.of("stderr"),
                        Sink.of("file_app", Option.of("path"), Option.of("rotate")), // its own entry wins
                        Sink.of("file_*", Option.of("path")),
                        Sink.of("file_a*", Option.of("path"), Option.of("mode")))) // after file_*: never chosen
                .build();
        assertEquals(List.of("stderr", "file_errors", "file_audit", "file_app"), config.sinks());
        assertEquals(List.of("W_UNKNOWN_SINK"), codes(config));
        assertEquals(Map.of("path", "/var/log/audit.log"), config.options("file_audit"));
        assertEquals(2, config.options("file_app").size());
        assertEquals(OptionalInt.of(2), config.declaration("file_audit"));
        assertEquals(OptionalInt.of(1), config.declaration("file_app"));
        assertEquals(OptionalInt.empty(), config.declaration("syslog"));
    }

    @Test
    void aFamilyNeverMakesAReservedWordASink() {
        Config config = env("LOG_SINKS", "stderr,level,include_x").onError(OnError.DROP)
                .sinks(List.of(Sink.of("*"))).build();
        assertEquals(List.of("stderr"), config.sinks());
        assertEquals(List.of("E_RESERVED_SINK", "E_RESERVED_SINK"), codes(config));
    }

    private static final String DSN = "https://key@sentry.example/1";

    private static Config secretConfig(String... extra) {
        List<String> pairs = new ArrayList<>(List.of("LOG_SINKS", "stderr,sentry", "LOG_STDERR_FORMAT", "json", "LOG_SENTRY", "error"));
        pairs.addAll(List.of(extra));
        return env(pairs.toArray(String[]::new))
                .sinks(List.of(Sink.of("stderr", Option.of("format")), Sink.of("sentry", Option.secret("dsn"))))
                .defaults(Map.of("SENTRY_DSN", DSN)).build();
    }

    @Test
    void theAdapterGetsASecretOptionsValue() {
        Config config = secretConfig();
        assertEquals(Map.of("dsn", DSN), config.options("sentry"));
        assertEquals(Map.of("format", "json"), config.options("stderr"));
    }

    @Test
    void exportsKeepASecretAndRedactedExportsMaskIt() {
        Config config = secretConfig();
        assertEquals(DSN, config.exportEnv().effective().get("LOG_SENTRY_DSN"));
        EnvExport redacted = config.exportEnv().redacted();
        for (Map<String, String> env : List.of(redacted.effective(), redacted.expanded(), redacted.compact())) {
            assertEquals(EnvExport.REDACTED, env.get("LOG_SENTRY_DSN"));
            assertEquals("json", env.get("LOG_STDERR_FORMAT"));
        }
    }

    @Test
    void toStringNeverShowsASecretOrTheEnvironment() {
        Config config = secretConfig("DB_PASSWORD", "hunter2");
        for (String dump : List.of(config.toString(), config.exportEnv().toString())) {
            assertFalse(dump.contains(DSN), dump);
            assertFalse(dump.contains("hunter2"), dump);
        }
    }

    @Test
    void aSecretOptionOfAFamilyIsMasked() {
        Config config = env("LOG_SINKS", "sentry_eu", "LOG_SENTRY_EU_DSN", DSN)
                .sinks(List.of(Sink.of("sentry_*", Option.secret("dsn"))))
                .defaults(Map.of("SENTRY_US_DSN", DSN)).build();
        assertEquals(Map.of("dsn", DSN), config.options("sentry_eu"));
        assertFalse(config.toString().contains(DSN));
        assertEquals(EnvExport.REDACTED, config.exportEnv().redacted().effective().get("LOG_SENTRY_EU_DSN"));
    }

    // --- Export and lint ---

    @Test
    void exportForms() {
        EnvExport export = load(Map.of("LOG", "stderr: info, @audit; @audit: info, user", "LOG_LEVEL", "error",
                "LOG_STDERR_FORMAT", "json")).exportEnv();
        assertEquals("error", export.effective().get("LOG_LEVEL"));
        Map<String, String> expanded = export.expanded();
        assertEquals("info, @audit", expanded.get("LOG_STDERR"));
        assertEquals("info, user", expanded.get("LOG_GROUP_AUDIT"));
        assertFalse(expanded.containsKey("LOG"));
        assertFalse(expanded.containsKey("LOG_LEVEL"));
        assertEquals("stderr: info, @audit; @audit: info, user", export.compact().get("LOG"));
    }

    @Test
    void compactKeepsAVariableThatHasADefault() {
        Map<String, String> compact = env("LOG_STDERR", "info").defaults(Map.of("STDERR", "error")).build()
                .exportEnv().compact();
        assertEquals("info", compact.get("LOG_STDERR"));
        assertFalse(compact.containsKey("LOG"));
    }

    @Test
    void lintListsUnreadVariablesOnRequestOnly() {
        Config config = load(Map.of("LOG_STDERR", "info", "LOG_SLACK_URL", "x", "LOG_FORMAT", "y", "OTHER", "z"));
        assertEquals(List.of(), config.diagnostics());
        assertEquals(List.of("W_UNKNOWN_VARIABLE in LOG_FORMAT: Nothing reads this variable. ()"),
                config.lint("log_slack_*").stream().map(Diagnostic::toString).toList());
    }

    // --- Profiles ---

    @Test
    void aMissingProfileDropsARuleButStopsASinkThatWouldLoseAVeto() {
        Set<Profile> core = EnumSet.of(Profile.CORE);
        Config config = env("LOG_STDERR", "warning, app{uid=1}=debug").profiles(core).onError(OnError.BLOCK).build();
        assertEquals(List.of("E_UNSUPPORTED"), codes(config));
        assertEquals(List.of("stderr"), config.sinks());
        assertEquals(List.of(), env("LOG_STDERR", "warning, !app{uid=1}").profiles(core).onError(OnError.BLOCK).build().sinks());
        assertEquals(List.of("stderr"), env("LOG_STDERR", "warning, !~health").profiles(core).onError(OnError.DROP).build().sinks());
        assertEquals(List.of(), env("LOG_EXCLUDE", "health").profiles(core).onError(OnError.BLOCK).build().sinks());
    }

    @Test
    void dig() {
        Map<String, Object> fields = new HashMap<>(Map.of("a.b", 1, "http", Map.of("status", 500)));
        fields.put("x", null);
        assertEquals(1, LogRecord.dig(fields, "a.b"));
        assertEquals(500, LogRecord.dig(fields, "http.status"));
        for (String path : List.of("x", "http.code", "nope.status")) {
            assertSame(LogRecord.MISSING, LogRecord.dig(fields, path), path);
        }
    }
}
