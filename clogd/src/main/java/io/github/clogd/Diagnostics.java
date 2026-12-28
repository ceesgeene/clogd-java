package io.github.clogd;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The findings of one load, deduplicated: a shared directive is parsed once per sink. */
final class Diagnostics {
    final List<Diagnostic> items = new ArrayList<>();
    /** Lint-only findings: Config.lint(), never Config.diagnostics(). */
    final List<Diagnostic> lint = new ArrayList<>();
    private final Set<List<String>> seen = new HashSet<>();

    void add(DiagnosticCode code, String variable, String text, String message) {
        if (seen.add(List.of(code.code(), variable, text))) {
            items.add(new Diagnostic(code, variable, text, message));
        }
    }

    /** A finding for Config.lint() only, such as W_NONPORTABLE_REGEX. */
    void addLint(DiagnosticCode code, String variable, String text, String message) {
        for (Diagnostic d : lint) {
            if (d.code() == code && d.variable().equals(variable) && d.text().equals(text)) {
                return;
            }
        }
        lint.add(new Diagnostic(code, variable, text, message));
    }
}
