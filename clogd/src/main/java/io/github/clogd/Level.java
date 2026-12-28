package io.github.clogd;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * A canonical level: the lowest severity of its band on the OpenTelemetry SeverityNumber scale (1-24).
 *
 * <p>Severities themselves stay ints, because records and declared levels use the whole scale, including the steps
 * between bands.
 */
public enum Level {
    TRACE(1),
    DEBUG(5),
    INFO(9),
    NOTICE(10),
    WARNING(13),
    ERROR(17),
    CRITICAL(18),
    ALERT(19),
    /** FATAL; 22-24 are in its band too. */
    EMERGENCY(21),
    /** Above every level: passes nothing. */
    OFF(25);

    private static final Map<String, Level> ALIASES = Map.of(
            "all", TRACE, "warn", WARNING, "err", ERROR, "crit", CRITICAL, "emerg", EMERGENCY, "fatal", EMERGENCY,
            "none", OFF);

    private final int severity;

    Level(int severity) {
        this.severity = severity;
    }

    /** The lowest severity of the band. */
    public int severity() {
        return severity;
    }

    /** The canonical name, such as "warning". */
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return label();
    }

    /**
     * The level of a canonical name or alias, in any case, with "-" or "_". The aliases are all, warn, err, crit,
     * emerg, fatal and none.
     */
    public static Optional<Level> fromName(String name) {
        String key = Names.key(name);
        for (Level level : values()) {
            if (level.label().equals(key)) {
                return Optional.of(level);
            }
        }
        return Optional.ofNullable(ALIASES.get(key));
    }

    /** The level a severity falls in: 14 is WARNING, 25 and above is OFF, below 1 is TRACE. */
    public static Level band(int severity) {
        Level band = TRACE;
        for (Level level : values()) {
            if (severity >= level.severity) {
                band = level;
            }
        }
        return band;
    }

    /**
     * The exclusive upper bound of a range that ends at severity: the next canonical level above it, so "..warning"
     * passes the whole warning band (13-16).
     */
    static int ceiling(int severity) {
        for (Level level : values()) {
            if (level.severity > severity) {
                return level.severity;
            }
        }
        return OFF.severity;
    }
}
