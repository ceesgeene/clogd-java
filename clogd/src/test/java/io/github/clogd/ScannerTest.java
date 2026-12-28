package io.github.clogd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScannerTest {
    @Test
    void splitsOutsideBracketsAndQuotes() {
        assertEquals(List.of("a", "b{x=1,2}", "\"c,d\"", "e[s{f=1,2}]"),
                Scanner.split("a, b{x=1,2}, \"c,d\", e[s{f=1,2}]", ','));
        assertEquals(List.of("a", "", "b"), Scanner.split("a,,b", ','));
        assertEquals(List.of("a", "b"), Scanner.items(" a , , b ", ','));
    }

    @Test
    void findsTopLevelCharacters() {
        assertEquals(6, Scanner.first("a{x=1}=b", '='));
        assertEquals(3, Scanner.last("a=b=c", '='));
        assertEquals(-1, Scanner.first("\"a=b\"", '='));
        assertEquals("ab", Scanner.outside("a\"x\"{y}b"));
    }

    @Test
    void findsBlocksAndBalance() {
        Map.of("a[s]{f=1}", 4, "a[s]", 1, "a[s}", -1, "a", -1)
                .forEach((s, want) -> assertEquals(want.intValue(), Scanner.blockStart(s), s));
        assertTrue(Scanner.balanced("a[{\"]\"}]"));
        assertFalse(Scanner.balanced("a[{]}"));
        assertFalse(Scanner.balanced("a\""));
    }

    @Test
    void readsQuotesAndComments() {
        assertEquals("a\"b\\c\\d", Scanner.unquote(" \"a\\\"b\\\\c\\d\" "));
        assertEquals("plain", Scanner.unquote("plain"));
        assertEquals(5, Scanner.closingQuote("\"a\\\"b\"c", 0));
        assertEquals("a,\nb", Scanner.stripComments("a,\n  # note\nb"));
        assertEquals("a,\nb", Scanner.stripComments("a,\r\n# note\rb"));
        assertEquals("ac", Scanner.withoutQuoted("a\"#b\"c"));
        assertEquals("a\"#b", Scanner.withoutQuoted("a\"#b"));
    }

    @Test
    void trimsAndKnowsWhitespace() {
        assertEquals("a b", Scanner.trim(" \t a b\0\n"));
        assertEquals("a ", Scanner.trimLeft(" a "));
        assertEquals(" a", Scanner.trimRight(" a \u000b"));
        for (char c : " \t\n\u000b\f\r".toCharArray()) {
            assertTrue(Scanner.isSpace(c));
        }
        assertFalse(Scanner.isSpace('\0'));
        assertFalse(Scanner.isSpace('a'));
    }

    @Test
    void matchesGlobs() {
        assertTrue(Glob.isGlob("a*"));
        assertTrue(Glob.isGlob("a?"));
        assertFalse(Glob.isGlob("a.b"));
        Object[][] cases = {
            {"my_*", "my_module", true}, {"*", "", true}, {"a?c", "abc", true}, {"a?c", "aéc", true},
            {"a?c", "a\uD83D\uDE00c", true}, {"a?c", "abbc", false}, {"*.payment", "orders.payment", true},
            {"App*", "app", false}, {"a*b*c", "axxbyyc", true}, {"a*b*c", "axxbyy", false}, {"exact", "exact", true},
        };
        for (Object[] c : cases) {
            assertEquals(c[2], Glob.matches((String) c[0], (String) c[1]), c[0] + " " + c[1]);
        }
    }
}
