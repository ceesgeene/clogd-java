package io.github.clogd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import org.junit.jupiter.api.Test;

/**
 * The portable subset and its translation to java.util.regex. re2-matches.json holds where RE2 itself first matches
 * each pattern of a corpus in each input; the translation must match at the same place.
 */
class RegexTest {
    @Test
    void portableViolations() {
        for (String bad : List.of("(a)\\1", "\\<a", "a\\>", "[a&&b]", "[a--b]", "[a~~b]", "(?=a)", "(?<!a)", "(?>a)",
                "a++", "a{2}+", "(?#c)")) {
            assertNotNull(Regex.portableViolation(bad), bad);
        }
        for (String good : List.of("^a+b?$", "\\d{2,3}", "(?i)abc", "[a-z]\\.", "\\p{L}+", "\\x{41}+", "(?P<x>a)")) {
            assertNull(Regex.portableViolation(good), good);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void theTranslationMatchesWhereRe2Does() throws IOException {
        Map<String, Object> fixture;
        try (InputStream in = RegexTest.class.getResourceAsStream("/re2-matches.json")) {
            assertNotNull(in, "re2-matches.json");
            fixture = (Map<String, Object>) Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        List<String> inputs = (List<String>) fixture.get("inputs");
        List<String> failures = new ArrayList<>();
        for (Object entry : (List<Object>) fixture.get("patterns")) {
            Map<String, Object> p = (Map<String, Object>) entry;
            String pattern = (String) p.get("pattern");
            Regex.Compiled compiled = Regex.compile(pattern, Dialect.PORTABLE);
            if (compiled.pattern() == null) {
                failures.add(pattern + ": " + compiled.why());
                continue;
            }
            List<Object> spans = (List<Object>) p.get("spans");
            for (int i = 0; i < inputs.size(); i++) {
                Matcher m = compiled.pattern().matcher(inputs.get(i));
                List<Long> got = m.find() ? List.of((long) m.start(), (long) m.end()) : null;
                if (!java.util.Objects.equals(got, spans.get(i))) {
                    failures.add(pattern + " on " + inputs.get(i).codePoints().mapToObj(c -> String.format("U+%04X", c))
                            .toList() + ": Java " + got + ", RE2 " + spans.get(i));
                }
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void translations() {
        Map.of("a$", "a\\z", "(?m)^a$", "(?m:^a$)", "a(?i)b(c)d", "a(?i:b(c)d)", "[[:alpha:]]", "[A-Za-z]",
                "a{,3}", "a\\{,3\\}", "(?P<my_name>a)", "(a)", "a\\vb", "a\\x0bb").forEach((pattern, want) -> {
                    try {
                        assertEquals(want, Regex.translate(pattern), pattern);
                    } catch (Regex.Untranslatable e) {
                        throw new AssertionError(pattern, e);
                    }
                });
    }

    @Test
    void whatJavaHasNoEquivalentOfIsRefused() {
        Map.of("(?U)a+", "(?U) flag", "a\\Z", "\\Z", "\\C", "\\C", "\\e", "\\e", "[a", "unclosed", "a\\", "backslash",
                "\\p{Nonsense}", "Unicode property").forEach((pattern, reason) -> {
                    Regex.Compiled c = Regex.compile(pattern, Dialect.PORTABLE);
                    assertNull(c.pattern(), pattern);
                    assertTrue(c.why().contains(reason), pattern + ": " + c.why());
                });
    }

    @Test
    void nativeCompilesAsJavaDoes() {
        Regex.Compiled c = Regex.compile("a$", Dialect.NATIVE);
        assertTrue(c.pattern().matcher("a\n").find()); // Java's $, not RE2's
        assertEquals("does not compile", Regex.compile("(", Dialect.NATIVE).why());
    }
}
