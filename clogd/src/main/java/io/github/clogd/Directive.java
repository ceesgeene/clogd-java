package io.github.clogd;

/**
 * One directive and the variable it came from.
 *
 * @param variable the variable, such as LOG_STDERR
 * @param directive the directive as written
 */
public record Directive(String variable, String directive) {}
