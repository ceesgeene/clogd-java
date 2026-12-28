package io.github.clogd;

import java.util.List;

/**
 * A sink the implementation provides, with the options it declares. A name with "*" or "?" is a family, such as
 * "file_*": every active sink it matches gets its options, so the environment can add sinks of one kind.
 *
 * @param name the sink's name, or a family
 * @param options the options it declares
 */
public record Sink(String name, List<Option> options) {
    public Sink {
        options = List.copyOf(options);
    }

    /** A sink with options. */
    public static Sink of(String name, Option... options) {
        return new Sink(name, List.of(options));
    }
}
