package io.github.clogd;

/**
 * One finding about a configuration.
 *
 * @param code the spec's code
 * @param variable the variable it was found in, such as LOG_STDERR
 * @param text the offending text
 * @param message what is wrong, in words; implementation-defined
 */
public record Diagnostic(DiagnosticCode code, String variable, String text, String message) {
    /** Whether this is an error (E_) rather than a warning (W_). */
    public boolean isError() {
        return code.isError();
    }

    @Override
    public String toString() {
        return code + " in " + variable + ": " + message + " (" + text + ")";
    }
}
