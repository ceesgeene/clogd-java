package io.github.clogd;

import java.util.ArrayList;
import java.util.List;

/** The include and exclude variables of one scope: global ("") or one sink ("STDERR_"). */
final class PatternVariables {
    /** A variable as shown in diagnostics, and its pattern. */
    record Named(String name, String value) {}

    final List<Named> include = new ArrayList<>();
    final List<Named> exclude = new ArrayList<>();

    /** The variables that set a pattern; an empty value disables a variable. */
    List<String> variables() {
        List<String> out = new ArrayList<>();
        for (List<Named> list : List.of(include, exclude)) {
            for (Named v : list) {
                if (!v.value().isEmpty()) {
                    out.add(v.name());
                }
            }
        }
        return out;
    }

    /** The excludes, plus one veto that drops records matching no include. */
    List<List<Condition>> vetoes(ProfileSet ps, Diagnostics d) {
        List<List<Condition>> vetoes = excludeVetoes(ps, d);
        List<Condition> includes = includeConditions(ps, d);
        if (!includes.isEmpty()) {
            vetoes.add(includes);
        }
        return vetoes;
    }

    /** One veto per exclude variable: the template matches its pattern. */
    List<List<Condition>> excludeVetoes(ProfileSet ps, Diagnostics d) {
        List<List<Condition>> vetoes = new ArrayList<>();
        for (Named v : exclude) {
            if (v.value().isEmpty()) {
                continue; // empty = disabled
            }
            Condition c = Extensions.template.create(v.value(), false, v.name(), ps, d);
            if (c != null) {
                vetoes.add(List.of(c));
            }
        }
        return vetoes;
    }

    /** "The template does not match P" per include variable; the caller ANDs them into one veto. */
    List<Condition> includeConditions(ProfileSet ps, Diagnostics d) {
        List<Condition> out = new ArrayList<>();
        for (Named v : include) {
            if (v.value().isEmpty()) {
                continue;
            }
            Condition c = Extensions.template.create(v.value(), true, v.name(), ps, d);
            if (c != null) {
                out.add(c);
            }
        }
        return out;
    }
}
