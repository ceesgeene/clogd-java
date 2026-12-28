package io.github.clogd;

import java.util.List;

/**
 * A refused configuration: build() throws it with OnError.THROW when there is an E_ diagnostic. It holds every
 * diagnostic, warnings included.
 */
public final class ConfigException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final transient List<Diagnostic> diagnostics;

    ConfigException(List<Diagnostic> diagnostics) {
        super(message(diagnostics));
        this.diagnostics = List.copyOf(diagnostics);
    }

    /** Every diagnostic, warnings included. */
    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    private static String message(List<Diagnostic> diagnostics) {
        long errors = diagnostics.stream().filter(Diagnostic::isError).count();
        StringBuilder b = new StringBuilder("the logging configuration has " + errors + " error" + (errors == 1 ? "" : "s") + ":");
        for (Diagnostic d : diagnostics) {
            b.append("\n- ").append(d);
        }
        return b.toString();
    }
}
