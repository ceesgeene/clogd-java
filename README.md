# clogd-java

[CLOGD (Compact Log Directives)](https://github.com/clogd/clogd-spec) for Java: decide through
`LOG_*` environment variables which records reach which sink.

| Module | Artifact | What |
| --- | --- | --- |
| [`clogd`](clogd) | `io.github.clogd:clogd` | The configuration: reads the variables, compiles a filter per sink. Implements the Core, Fields, Patterns and Spans profiles. JDK only. |

```java
Config config = Config.builder()
        .env(Map.of("LOG", "stderr: warning, app=debug, !app.health"))
        .separator(".")
        .build(); // throws ConfigException, with every diagnostic, for a configuration with an error
Filter stderr = config.filter("stderr").orElseThrow();
stderr.mayAllow(5, "app.orders");        // true
stderr.mayAllow(21, "app.health.probe"); // false
```

Records reach a filter as a `LogRecord`: a channel, a severity from 1 to 24, the message and its
template, and fields looked up by dotted path. Java 17 or later.

## Regular expressions

Patterns use the spec's RE2-compatible subset, translated to `java.util.regex` so they read as in
the other implementations: `$` does not match before a final newline, `\d`, `\w`, `\s` and `\b` are
ASCII as in RE2, `(?i)` folds Unicode case, and only `\n` ends a line. `java.util.regex` backtracks,
so a pattern such as `(a+)+$` can be slow; patterns come from whoever sets the environment. The
`(?U)` flag has no Java equivalent and is refused. `regex(Dialect.NATIVE)` hands patterns to
`java.util.regex` as they are.

## Development

```sh
git clone https://github.com/clogd/clogd-spec ../clogd-spec
mvn -f ../clogd-spec/packages/java/pom.xml install -DskipTests
mvn verify
```

The conformance tests take the vectors from the `io.github.clogd:clogd-spec` artifact. Until it is
published, install it from a checkout of the spec, as above and in CI. To run the tests against
another directory of vector files, set `CLOGD_VECTORS` to it. The regex tests compare the
translation with RE2 through `re2-matches.json`, which the `google-re2` Python package produced.

## License

MIT
