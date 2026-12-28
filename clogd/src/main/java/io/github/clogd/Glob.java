package io.github.clogd;

/**
 * The spec's glob: "*" any run, "?" one character; anchored, case-sensitive, Unicode code points, no special
 * meaning for "/", "." or "[".
 */
final class Glob {
    private Glob() {}

    static boolean isGlob(String s) {
        return s.indexOf('*') >= 0 || s.indexOf('?') >= 0;
    }

    static boolean matches(String glob, String value) {
        int[] p = glob.codePoints().toArray();
        int[] v = value.codePoints().toArray();
        int pi = 0;
        int vi = 0;
        int star = -1;
        int mark = 0;
        while (vi < v.length) {
            if (pi < p.length && p[pi] == '*') {
                star = pi;
                mark = vi;
                pi++;
            } else if (pi < p.length && (p[pi] == '?' || p[pi] == v[vi])) {
                pi++;
                vi++;
            } else if (star >= 0) {
                pi = star + 1;
                mark++;
                vi = mark;
            } else {
                return false;
            }
        }
        while (pi < p.length && p[pi] == '*') {
            pi++;
        }
        return pi == p.length;
    }
}
