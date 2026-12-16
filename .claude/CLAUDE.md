# Dagrofa Core — Project Guidelines

## What this project is

A Kotlin Multiplatform (KMP) codebase for Dagrofa AI. A Ktor JVM server bridges to a
Rust "engram" memory service, persists an event log in Postgres, and shares models,
wire formats and plan logic across JVM, Android, iOS, JS and WasmJS targets.

## Module layout

| Module | Purpose |
|---|---|
| `:shared` | KMP library — AI wire models/events, cockpit, CLI, plans. Targets: android, ios, jvm, js, wasmJs. Tests in `commonTest` and `jvmTest`. |
| `:server` | Ktor JVM server (`Application.kt`). Engram HTTP client + `/engram/*` routes, Postgres-backed event log (`db/`, `events/`), projections, cockpit. |
| `:daemon` | JVM daemon using SQLDelight (schema under `daemon/src/main/sqldelight`). |
| `:desktop` | Compose Multiplatform desktop app. |
| `iosApp/` | Xcode host app for the iOS target. |
| `build-logic/` | Included build with convention plugins: `dagrofa-ai.kotlin-jvm`, `dagrofa-ai.kotlin-multiplatform`, `dagrofa-ai.compose-multiplatform`, `dagrofa-ai.ktor-server`. |
| `external/engram-mcp/` | Rust engram service (SQLite + ONNX embeddings). Built with cargo; exposes the `engram-http` JSON bridge on `:8787`. See `external/engram-mcp/RUN_LOCAL.md`. |
| `scripts/` | Helper scripts (see below). |

## Build & toolchain

- Gradle wrapper 9.3.1 — always use `./gradlew` (never a system Gradle).
- Configuration cache and build cache are enabled (`gradle.properties`); keep new
  build logic compatible with them.
- Version catalog: `gradle/libs.versions.toml`. Add dependencies there, not inline.
- Prefer applying the `dagrofa-ai.*` convention plugins from `build-logic` in new
  modules instead of configuring Kotlin/Ktor/Compose plugins directly.

Common commands:

```bash
./gradlew build                 # full build
./gradlew :server:test          # server tests
./gradlew :shared:jvmTest       # shared JVM tests
./gradlew :shared:allTests      # shared tests on all targets
./gradlew :desktop:run          # desktop app
```

## Running the local stack

Pipeline: `curl -> Ktor server (:8080) -> engram-http bridge (:8787) -> SQLite + ONNX`.

1. Postgres (needed by the `:server` event log):
   `docker compose up -d` (db/user/password all `dagrofa-ai`, port 5432).
   Override via `DAGROFA_AI_DB_URL`, `DAGROFA_AI_DB_USER`, `DAGROFA_AI_DB_PASSWORD`.
2. Engram bridge: build/run per `external/engram-mcp/RUN_LOCAL.md`
   (on Apple Silicon: `cargo build --release --target aarch64-apple-darwin`).
3. Ktor server: `scripts/server.sh` — wraps `./gradlew :server:run` with a port-collision
   guard (`--force` to evict, `--port` to change; must match `shared/Constants.kt`).
4. End-to-end smoke test: `./scripts/run-and-test-stack.sh` — starts the whole stack,
   runs checks against the `/engram/*` routes, prints PASS/FAIL, tears down.
   Env knobs: `DAGROFA_AI_TOKEN` (bearer auth), `NO_BUILD=1`, `KEEP=1`, `ENGRAM_PORT`, `KTOR_PORT`.

## Conventions

- Package root: `dk.mustache.dagrofa.core`; server code under `...core.*` in `:server`,
  shared code under `...core.ai` / `...core.plans` etc. in `:shared`.
- Kotlin official code style (`kotlin.code.style=official`).
- Put platform-agnostic logic in `shared/src/commonMain`; only drop to a platform
  source set (`jvmMain`, `iosMain`, …) when necessary.
- Wire formats/events shared between client and server live in `:shared`
  (`ai/wire`, `ai/wire/events`) — change them there, and cover changes with
  `commonTest` tests so all targets stay in sync.
- Database: `:server` uses Postgres (docker-compose), `:daemon` uses SQLDelight/SQLite —
  don't mix them.
- Calendar module: shared wire models + focus-rotation logic live in
  `shared/.../core/calendar` (compose-free except `ai/CalendarFocusPanel.kt`);
  the server side (`V005__calendar.sql`, repository, `/v1/calendar/*` routes)
  lives in `server/.../core/calendar`.

## Testing expectations

- Bug fixes: add/extend a failing test first, then fix.
- Shared-module changes: run at least `:shared:jvmTest` and `commonTest`
  (`./gradlew :shared:allTests` for cross-target changes).
- Server changes that touch engram routes or the event log: run `:server:test`,
  and use `scripts/run-and-test-stack.sh` for end-to-end verification.

## Gotchas

- `local.properties` is machine-specific — never commit changes to it.
- `external/engram-mcp/target/` contains large Rust build output — don't scan or edit it.
- Stray `.fuse_hidden*` files may appear in the tree (FUSE artifacts) — ignore them.
- The VPS deployment (`external/engram-mcp/deploy/DEPLOY.md`) is a separate track;
  local work should stay local.
- `./gradlew :desktop:run` runs the app straight off `shared/build/libs/shared-jvm.jar`.
  Any build that reaches `:shared:jvmJar` while it is up replaces that jar, and the app
  then dies with `NoClassDefFoundError` on the next lazily-loaded lambda class (the
  stack trace points at whatever composable happened to need it — it is not a bug there).
  Launch it with `scripts/run-all.command`, which runs the packaged bundle instead, when
  a build is going to run alongside it. Desktop output only goes to
  `~/.cadence/logs/cadence.log` (the logback config has no console appender).
