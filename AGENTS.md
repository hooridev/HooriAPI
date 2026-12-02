# HooriAPI

A local-first desktop API client (like Postman and Insomnia) written in Java and rendered with [rethinkj UI](https://ui.rethinkj.com).

## Targets

- Desktop only: Windows 11 or later and Linux, on x64. macOS, web and mobile are not targets.
- JDK 25 and Maven 3.9 or later. There is no Maven Wrapper.

## Build and run

```sh
mvn verify                                # build, test and check formatting
mvn -q -pl app -am compile exec:exec      # start the app in a window
mvn spotless:apply                        # format all Java code
mvn -Pbundle verify                       # build the release bundle for this platform
```

The first build downloads rethinkj UI, rethinkj Updater, and platform native JARs from Maven Central Snapshots and needs network access.

With `-Dargs="--script <file> --out <folder>"` the app runs a headless script without opening a window and writes PNG snaps and element tree dumps into `<folder>`. Script runs use an isolated temporary folder and never touch the user's real configuration, OS keyring, or GitHub Releases.

## Modules

| Directory | Artifact | Base package | Purpose |
| --- | --- | --- | --- |
| `core/` | `hooriapi-core` | `dev.hoori.api.core` | Domain models, `{{variable}}` resolution, cURL codec, URL query sync, cookie jar, keyring contracts, platform paths and service contracts (`java.base` only). |
| `services/` | `hooriapi-services` | `dev.hoori.api.services` | Local service implementations: `java.net.http` execution engine, OpenAPI JSON/YAML importer, FFM OS keyring bindings, atomic JSON storage and `LocalServices` lifecycle container. |
| `app/` | `hooriapi-app` | `dev.hoori.api.app` | Desktop app: state, views, command palette, updater integration and windows (`dev.hoori.api.app.HooriApi`). |

- Dependencies point strictly one way: `app` depends on `services` and `core`; `services` depends on `core`; `core` depends on `java.base` only.
- UI state and views program against the service interfaces in `dev.hoori.api.core.service`, never concrete storage or HTTP implementations directly, so tests inject lightweight fakes without network or disk side effects.
- Shared build configuration (Java release, plugin and dependency versions) belongs in the root `pom.xml`.

## Service architecture

- All service contracts live under `dev.hoori.api.core.service`: `WorkspaceService`, `EnvironmentService`, `HistoryService`, `RequestExecutionService`, `OpenApiImportService`, `CookieJarService`, `SessionService`, and the `AutoCloseable` facade `ServiceRegistry`.
- `dev.hoori.api.services.LocalServices` wires concrete implementations explicitly via constructor injection (no reflection or DI container) and owns clean resource shutdown.
- Secret environment variables store only metadata in `environments.json`; their values are stored in the platform keyring (Linux `libsecret` / Windows Credential Manager via FFM) keyed by variable UUID.
- Nothing that touches the file system, OS keyring, or network runs on the UI thread: `app` invokes services through `App.background` and receives immutable records back on the UI thread.

## Conventions

- Code, comments, messages and docs are in American English.
- Data are immutable records and sealed interfaces.
- Java code is formatted by Palantir Java Format in Google style (2 spaces, 100 columns) via Spotless (`mvn spotless:apply`). `mvn verify` fails on unformatted files.
- Compiler warnings and Javadoc errors fail the build (`-Xlint:all -Xdoclint:all,-missing -Werror`).
- Credentials, tokens, and secret variable values never go into JSON files, logs, exception messages, element trees or stored images.
- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/): `<type>(<scope>): <summary>`.

## Releases and nightly builds

- **Nightlies** (`.github/workflows/nightly.yml`): Each night at 06:07 UTC (and on manual dispatch), builds `main` when it changed since the last nightly as `X.Y.Z-nightly.YYYYMMDDHHMM`, calls `build.yml` on Linux and Windows (including a headless `--script` smoke test of the `jpackage` image), publishes the archives, Windows installer and `SHA256SUMS` as a GitHub pre-release `vX.Y.Z-nightly.YYYYMMDDHHMM`, and retains the 14 newest nightlies.
- **Releases** (`.github/workflows/release.yml`): Triggered on tags `vX.Y.Z` (excluding nightlies). Verifies the tag matches `project.version` and that no `-SNAPSHOT` versions remain in any `pom.xml`, builds via `build.yml`, and publishes the GitHub release with `SHA256SUMS`.
- **Built-in updates**: Installed app images check GitHub Releases via rethinkj Updater (Stable or Nightly channel), confirm their first rendered frame to prevent broken updates, and support `-Dhooriapi.releases=<url>` for local update testing.
