package io.github.clogd;

import static io.github.clogd.TestRecord.filter;
import static io.github.clogd.TestRecord.load;
import static io.github.clogd.TestRecord.rec;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FieldsTest {
    @Test
    void aConditionRuleOrVetoNeedsTheRecord() {
        assertTrue(filter(load(Map.of("LOG_STDERR", "warning, app{uid=1}=debug")), "stderr").needsRecord());
        Filter f = filter(load(Map.of("LOG_STDERR", "warning, !app{uid=1}")), "stderr");
        assertTrue(f.needsRecord());
        assertFalse(f.allows(rec("app", Level.ERROR).field("uid", "1")));
        assertTrue(f.allows(rec("app", Level.ERROR).field("uid", "2")));
    }

    @Test
    void mayAllowJoinsTheRangesOfConditionRules() {
        Filter f = filter(load(Map.of("LOG_STDERR", "error, app{uid=1}=debug")), "stderr");
        assertTrue(f.mayAllow(5, "app"));
        assertFalse(f.mayAllow(5, "php"));
        assertTrue(f.allows(rec("app", Level.DEBUG).field("uid", "1")));
        assertFalse(f.allows(rec("app", Level.DEBUG).field("uid", "2")));
    }

    @Test
    void fieldValuesOfJavaTypes() {
        Filter f = filter(load(Map.of("LOG_STDERR", "off, app{status>=500, ok=false, user.id=7, ratio=0.5}=debug")), "stderr");
        TestRecord record = rec("app", Level.DEBUG).field("status", 503).field("ok", false)
                .field("user", Map.of("id", 7L)).field("ratio", new BigDecimal("0.50"));
        assertTrue(f.allows(record));
        record.field("status", List.of(503)); // a list is no value
        assertFalse(f.allows(record));
    }

    @Test
    void fieldText() {
        Object[][] cases = {
            {"a", "a"}, {true, "true"}, {42, "42"}, {-7L, "-7"}, {2.0, "2"}, {0.5, "0.5"}, {1e-7, "0.0000001"},
            {1e20, "100000000000000000000"}, {-0.0, "0"}, {new BigDecimal("2.50"), "2.5"}, {0.1f, "0.1"},
            {Double.POSITIVE_INFINITY, "+Inf"}, {List.of(1), ""}, {null, ""}, {LogRecord.MISSING, ""},
        };
        for (Object[] c : cases) {
            assertEquals(c[1], FieldProfile.text(c[0]), String.valueOf(c[0]));
        }
    }
}
