package io.github.clogd;

import static io.github.clogd.TestRecord.allows;
import static io.github.clogd.TestRecord.rec;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PatternsTest {
    @Test
    void patternsWithoutFields() {
        Config config = Config.builder().env(Map.of("LOG_STDERR", "debug, !~\"^Health\""))
                .profiles(EnumSet.of(Profile.CORE, Profile.PATTERNS)).build();
        assertFalse(allows(config, "stderr", rec("app", Level.INFO).template("Health check")));
        assertTrue(allows(config, "stderr", rec("app", Level.INFO).template("Saved")));
    }

    @Test
    void patternsMatchTheMessageWithoutATemplate() {
        Config config = TestRecord.load(Map.of("LOG_STDERR", "debug, !~^Health"));
        assertFalse(allows(config, "stderr", rec("app", Level.INFO).message("Health check")));
    }

    @Test
    void theSuffixIsExportedAsAQuotedPatternItem() {
        Map<String, String> expanded = TestRecord.load(Map.of("LOG_STDERR", "info/a\"b")).exportEnv().expanded();
        assertEquals("info, ~\"a\\\"b\"", expanded.get("LOG_STDERR"));
    }

    @Test
    void nativeRegexesAreLintedNotRefused() {
        Config config = Config.builder()
                .env(Map.of("LOG_STDERR", "info, !~\"[a&&b]\", app{path=~\"^/[a~~z]\"}=debug, !~\"plain\""))
                .regex(Dialect.NATIVE).build();
        assertEquals(List.of(), config.diagnostics());
        assertEquals(List.of("[a&&b]", "^/[a~~z]"), config.lint().stream().map(Diagnostic::text).toList());
        assertTrue(config.lint().stream().allMatch(d -> d.code() == DiagnosticCode.NONPORTABLE_REGEX));
    }

    @Test
    void portableRefusesWhatNativeLints() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> TestRecord.load(Map.of("LOG_STDERR", "info, !~\"[a&&b]\"")));
        assertEquals(DiagnosticCode.INVALID_REGEX, e.diagnostics().get(0).code());
    }
}
