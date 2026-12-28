package io.github.clogd;

/**
 * An option a sink declares, read from LOG_&lt;SINK&gt;_&lt;OPTION&gt;. A secret option, such as a DSN or a token, never
 * shows its value in a redacted export or in a Config's toString().
 *
 * @param name the option's name
 * @param secret whether its value is masked
 */
public record Option(String name, boolean secret) {
    /** A plain option. */
    public static Option of(String name) {
        return new Option(name, false);
    }

    /** A secret option. */
    public static Option secret(String name) {
        return new Option(name, true);
    }
}
