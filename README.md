# clogd-java

[CLOGD (Compact Log Directives)](https://github.com/clogd/clogd-spec) for Java: decide through
`LOG_*` environment variables which records reach which sink.

| Module | Artifact | What |
| --- | --- | --- |
| [`clogd`](clogd) | `io.github.clogd:clogd` | The configuration: reads the variables, compiles a filter per sink. Implements the Core profile. JDK only. |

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

## Development

```sh
git clone https://github.com/clogd/clogd-spec ../clogd-spec
mvn -f ../clogd-spec/packages/java/pom.xml install -DskipTests
mvn verify
```

The conformance tests take the vectors from the `io.github.clogd:clogd-spec` artifact. Until it is
published, install it from a checkout of the spec, as above and in CI. To run the tests against
another directory of vector files, set `CLOGD_VECTORS` to it.

## License

MIT
