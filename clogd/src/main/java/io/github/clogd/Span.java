package io.github.clogd;

import java.util.Map;

/**
 * One span of a SpanList.
 *
 * @param name the span's name
 * @param fields its fields; nested maps are reached by dotted paths, such as http.status
 */
public record Span(String name, Map<String, ?> fields) {}
