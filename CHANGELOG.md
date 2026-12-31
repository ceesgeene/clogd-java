# Changelog

All notable changes to `io.github.clogd:clogd` are listed here. It follows
[Semantic Versioning](https://semver.org/); before 1.0.0 a minor version may break the API.

## [Unreleased]

## [0.1.0] - 2026-12-31

First release, implementing [CLOGD 0.2](https://clogd.github.io/spec/0.2/).

### Added

- `io.github.clogd:clogd`: every profile. Sinks from `LOG_SINKS`, `LOG` and contexts; levels per
    channel with globs, level ranges, groups and the channel hierarchy; vetoes; field, pattern
    and span filters, with the spec's RE2-compatible subset translated to `java.util.regex`;
    sink options, secret options and sink families; configuration exports; Throw, Block and Drop
    on errors. `Config.builder()`. Passes every conformance vector; JDK only, with the module
    name `io.github.clogd`.

Java 17 or later.

[Unreleased]: https://github.com/clogd/clogd-java/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/clogd/clogd-java/releases/tag/v0.1.0
