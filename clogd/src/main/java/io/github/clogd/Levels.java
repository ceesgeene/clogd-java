package io.github.clogd;

import java.util.Map;
import java.util.OptionalInt;
import java.util.TreeMap;

/** The level names: the canonical ones plus names an implementation declares. */
public final class Levels {
    private final Map<String, Integer> custom = new TreeMap<>();

    /** The canonical levels only. */
    public Levels() {}

    /**
     * The canonical levels plus declared names, each with a severity from 1 to 24.
     *
     * @throws IllegalArgumentException for a name that is not ASCII, is canonical, or has no valid severity
     */
    public Levels(Map<String, Integer> custom) {
        for (Map.Entry<String, Integer> e : new TreeMap<>(custom).entrySet()) { // the same error every time
            String name = e.getKey();
            String key = Names.key(name);
            Integer severity = e.getValue();
            if (!Names.valid(key)) {
                throw new IllegalArgumentException("level \"" + name + "\" is not an ASCII name");
            }
            if (Level.fromName(key).isPresent()) {
                throw new IllegalArgumentException("level \"" + name + "\" is canonical and cannot be redefined");
            }
            if (severity == null || severity < 1 || severity > 24) {
                throw new IllegalArgumentException("level \"" + name + "\" needs a severity from 1 to 24");
            }
            this.custom.put(key, severity);
        }
    }

    /** The severity of a canonical or declared name; empty when unknown. */
    public OptionalInt severity(String name) {
        String key = Names.key(name);
        Integer custom = this.custom.get(key);
        if (custom != null) {
            return OptionalInt.of(custom);
        }
        return Level.fromName(key).map(l -> OptionalInt.of(l.severity())).orElse(OptionalInt.empty());
    }

    /** The canonical name of the band a severity falls in. */
    public String name(int severity) {
        return Level.band(severity).label();
    }
}
