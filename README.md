# HooriAPI

A local-first desktop API client (Postman/Insomnia alternative) for Windows 11 and Linux (x64), written in Java 25 with the GPU-rendered UI framework [rethinkj UI](https://ui.rethinkj.com).

## Features

- **Request editor & response inspector**: HTTP methods, live bi-directional URL ↔ Query Params sync, Headers, Auth (Bearer, Basic, API Key), Body types (None, JSON with syntax highlighting & formatter, Form URL-Encoded, Raw), and Response tabs for formatted Body, Headers, and parsed Cookies.
- **Collections & Drag-and-Drop**: Organize requests in nested folders, save, rename, duplicate (`Ctrl+D`), delete, and reorder or move items via drag-and-drop.
- **Environments & OS Keyring secrets**: Interpolate `{{variable}}` placeholders across URLs, params, headers, auth, and bodies, switch active environments from the title bar or command palette, and keep secret variables exclusively in the OS keyring (Linux Secret Service / Windows Credential Manager via FFM — never written to `environments.json`).
- **cURL & OpenAPI import/export**: Paste `curl` commands directly into the URL bar or Import dialog, copy any request as cURL, and import OpenAPI 3.x / Swagger 2.0 specs (JSON & YAML).
- **Command Palette**: Press `Ctrl+Shift+P` (or `F1`) for commands and `Ctrl+P` (`@`) to jump directly to requests and switch environments.
- **Cookie Jar & Persistent Session**: Domain-based RFC 6265 cookie jar automatically captures and sends cookies (toggleable & clearable), and open tabs, active environment, and preferences restore on restart.
- **Built-in updates & nightly builds**: Self-contained `jpackage` bundles with rethinkj Updater (Stable/Nightly channels) and GitHub Actions CI, nightly, and release pipelines.

## Architecture

| Directory | Artifact | Purpose |
| --- | --- | --- |
| `core/` | `hooriapi-core` | Domain models, `{{variable}}` resolution, cURL codec, URL query sync, cookie jar, keyring contracts, and service interfaces (`java.base` only). |
| `services/` | `hooriapi-services` | Local implementations: `java.net.http` execution engine, OpenAPI JSON/YAML importer, FFM OS keyring bindings, atomic JSON stores, and `LocalServices`. |
| `app/` | `hooriapi-app` | Desktop application built on rethinkj UI (`dev.hoori.api.app.HooriApi`). |

## Build from source

Requires JDK 25 and Maven 3.9 or later. The first build downloads rethinkj UI, rethinkj Updater, and platform native JARs from Maven Central Snapshots.

```sh
mvn verify                                # build, test, and verify formatting
mvn -q -pl app -am compile exec:exec      # start the desktop app
mvn spotless:apply                        # format Java code
mvn -Pbundle verify                       # build the self-contained app bundle
```

## License

MIT License. Copyright (c) 2026 Patrick Trautmann and the HooriAPI contributors. See [LICENSE](LICENSE).
