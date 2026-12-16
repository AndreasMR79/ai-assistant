---
name: server-in-docker
description: Local-dev runbook for Ktor servers with a Postgres-in-Docker backing store. Covers boot failures (connection refused, port already bound), Docker install pitfalls on macOS (Rosetta'd Homebrew installs the Intel cask; the `docker` formula is CLI-only with no daemon and no `compose` subcommand), kotlinx-datetime ↔ Exposed binary compatibility (the `0.7.1-0.6.x-compat` pin), and how to read a noisy Gradle log fast. Use this skill whenever the user is bringing up a Ktor server locally, hits `Connection to localhost:5432 refused`, `Cannot connect to the Docker daemon`, `unknown shorthand flag: 'd' in -d`, `Address already in use`, `NoClassDefFoundError: kotlinx/datetime/Instant`, or otherwise needs to debug why `./gradlew :server:run` won't start — even if they don't mention Docker or Postgres by name.
---

# Running a Ktor server with Postgres-in-Docker locally

This skill captures the patterns and gotchas you hit when standing up a Kotlin/Ktor server backed by Postgres-in-Docker for local development. It's specifically scoped to the shape `Ktor + Exposed + Hikari + Flyway + kotlinx-serialization`, which is the canonical "JVM web service in 2026" stack.

The skill is organized as a diagnosis-and-fix runbook. Each section names the symptom precisely so you can recognize it in a log dump, then explains *why* it happens before giving the fix — that way you can adapt when the variant doesn't match exactly.

## Design pattern: optional infrastructure with graceful degrade

Before any fix advice: when designing a Ktor server that depends on Postgres, **treat the database as optional infrastructure during boot**. If the JDBC pool fails to start, log a clear ERROR, skip mounting the routes that need it, and keep the rest of the server running. The pattern:

```kotlin
fun Application.configureDatabase(): EventRepository? {
    return try {
        val dataSource = HikariDataSource(/* … */).apply {
            connectionTimeout = 3_000           // fail fast
            initializationFailTimeout = 3_000
        }
        Flyway.configure().dataSource(dataSource).load().migrate()
        Database.connect(dataSource)
        log.info("Event log ready — Postgres at $url")
        EventRepository()
    } catch (e: Exception) {
        log.error("Event log disabled — could not initialise Postgres at $url. Cause: ${e.message}")
        null
    }
}
```

Then in `Application.module()`, only mount the DB-backed routes if the repository is non-null. The proxy / health / engram routes stay live regardless.

**Why this matters:** when you're debugging, the symptom "server doesn't respond at all" is much harder to diagnose than "server is up but /v1 routes are missing and the log explicitly says why." Graceful degrade collapses the diagnostic surface dramatically. If a contributor is just smoke-testing one path, they don't need to bring up the whole world.

The cost is one `if (repo != null) { … }` block at route registration. Worth it.

## Bringing up Postgres in Docker

Happy path from a clean Mac (Apple Silicon, Docker Desktop installed and running):

```bash
cd <repo-root>
docker compose up -d postgres
docker compose ps                          # dagrofa-ai-postgres … (healthy)
docker exec -it <container> psql -U <user> -d <db> -c '\conninfo'
./gradlew :server:run
```

A typical `docker-compose.yml` for this:

```yaml
services:
  postgres:
    image: postgres:16-alpine
    environment:
      POSTGRES_DB: <db>
      POSTGRES_USER: <user>
      POSTGRES_PASSWORD: <password>
    ports:
      - "5432:5432"
    volumes:
      - pg-data:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U <user> -d <db>"]
      interval: 5s
      timeout: 5s
      retries: 10

volumes:
  pg-data:
```

The healthcheck matters — `docker compose ps` will show `(healthy)` once Postgres is actually accepting connections, which is when `:server:run` can connect without retries.

Flyway migrations run automatically on the first `:server:run` against an empty DB. You shouldn't need to manually create the schema.

## Diagnosis ladder — server won't start

When `./gradlew :server:run` fails, follow this ladder. Don't skip steps — earlier failures cascade and make later symptoms misleading.

### 1. `Connection to localhost:5432 refused`

The pool retries 3× then `configureDatabase` throws. If the server has the graceful-degrade pattern, you'll then see:

```
ERROR  Event log disabled — could not initialise Postgres …
WARN   /v1 routes not mounted — the event log is unavailable …
INFO   Application started in 3.328 seconds.
```

The server is technically up; it just doesn't have a DB. To get the DB up:

```bash
cd <repo-root>
docker compose up -d postgres
```

If `docker` isn't on PATH at all, jump to the next section.

### 2. `zsh: command not found: docker`

Docker isn't installed. Don't reach for `brew install docker` — that pulls the CLI-only formula (no daemon, no compose plugin). See the macOS install pitfalls section below for the right install path.

### 3. `unknown shorthand flag: 'd' in -d`

This is the smoking-gun signature of having installed `brew install docker` (the formula, not the cask). The CLI is there but the compose plugin isn't, so `docker compose` isn't a recognized subcommand — `compose` gets parsed as a positional and `-d` looks like a stray flag.

Fix: `brew uninstall docker`, then install Docker Desktop properly (see macOS section).

### 4. `Cannot connect to the Docker daemon`

CLI is installed and `docker compose` resolves, but the daemon isn't running. With Docker Desktop, `open -a Docker` and wait for the whale icon to stop animating. With Colima, `colima start`.

Verify with:

```bash
docker version
```

You want BOTH a `Client:` section AND a `Server:` section. If `Server:` is missing or errors, the daemon isn't up.

### 5. `java.net.BindException: Address already in use`

A previous `:server:run` is still holding the port. This is sneaky because *the previous run may have failed downstream* — for instance, Postgres init threw an exception, but the Ktor HTTP listener had already bound before that. The process keeps running because Netty's still alive.

```bash
lsof -nP -iTCP:8080 -sTCP:LISTEN     # see who's holding it
lsof -ti tcp:8080 | xargs kill -9    # free it
```

Then re-run.

### 6. `NoClassDefFoundError: kotlinx/datetime/Instant`

Specifically when the stack trace points at `org.jetbrains.exposed.sql.kotlin.datetime.KotlinInstantColumnType` — this is the kotlinx-datetime/Exposed compatibility issue. See the dedicated section below; this one needs its own treatment.

## macOS install pitfalls — Docker on Apple Silicon

The `docker` Homebrew formula and the Docker Desktop cask are different things, and on Apple Silicon there's a third trap layered on top.

**Three install paths, in order of preference for Apple Silicon:**

1. **Direct arm64 DMG from docker.com** — safest. Auto-detects the right arch.

   ```bash
   curl -L -o ~/Downloads/Docker.dmg https://desktop.docker.com/mac/main/arm64/Docker.dmg
   hdiutil attach ~/Downloads/Docker.dmg
   cp -R /Volumes/Docker/Docker.app /Applications/
   hdiutil detach /Volumes/Docker
   open -a Docker
   ```

2. **Native arm64 Homebrew cask** — `brew install --cask docker` works *only* if `which brew` resolves to `/opt/homebrew/bin/brew` (the native arm64 brew). If it resolves to `/usr/local/bin/brew`, that's a Rosetta'd Intel brew, and casks installed through it pull Intel builds. The Intel build of Docker Desktop on Apple Silicon runs under Rosetta and is slower / occasionally buggy. Check first:

   ```bash
   which brew                  # /opt/homebrew/bin/brew = good, /usr/local/bin/brew = Intel
   file $(which brew)          # arm64 vs x86_64
   ```

3. **Colima + docker CLI plugin** — lighter alternative, no Desktop GUI, works with the same `docker-compose.yml`. Useful if you don't want Docker Desktop's footprint:

   ```bash
   brew install colima docker docker-compose
   colima start
   docker version              # Server section should now appear
   ```

**Verify after installing**:

```bash
docker version                 # Client AND Server sections, both Arch: arm64
docker compose version         # Compose v2.x
```

**Anti-patterns to avoid:**
- `brew install docker` (no cask flag) — CLI only, no daemon, no plugins. Trap.
- Assuming an existing `docker` command on PATH is fully functional. Always check `docker version` for the Server section before trusting it.
- Installing Docker Desktop via brew cask on a Rosetta'd Homebrew. Quietly produces an Intel build on Apple Silicon.

## kotlinx-datetime ↔ Exposed binary compatibility

This is the trickiest gotcha in the stack. In kotlinx-datetime 0.7.0, `kotlinx.datetime.Instant` and `kotlinx.datetime.Clock` were *removed as classes* in favor of `kotlin.time.Instant`/`Clock` from the stdlib. 0.7.1 added them back as source-level typealiases for migration convenience — but typealiases compile to references to the underlying type, so a JAR built against 0.6.x's real `kotlinx.datetime.Instant` class will throw `NoClassDefFoundError` at runtime when only 0.7.x is on the classpath.

**Signature:**

```
java.lang.NoClassDefFoundError: kotlinx/datetime/Instant
    at org.jetbrains.exposed.sql.kotlin.datetime.KotlinInstantColumnType.notNullValueToDB(KotlinDateColumnType.kt:…)
```

The top frame in Exposed is what nails it — Exposed's `exposed-kotlin-datetime` module was compiled against 0.6.2 and its column-type adapter holds a hard reference to `kotlinx.datetime.Instant`.

**Why something is pulling 0.7.x even though your catalog says 0.6.2:** Gradle's version conflict resolution upgrades transitive dependencies to the highest requested version. Some other transitive (often Ktor 3.x or a recent kotlinx-serialization) declares 0.7.x, and that wins. Confirm with:

```bash
./gradlew :server:dependencies --configuration runtimeClasspath | grep -i datetime
```

If you see `kotlinx-datetime:0.6.2 -> 0.7.x`, that's the upgrade.

**Fix:** pin to the compatibility artifact in the version catalog. It contains both the real `kotlinx.datetime.Instant` class (for Exposed) AND the typealiases (so code that's migrated to `kotlin.time.Instant` also works):

```toml
# gradle/libs.versions.toml
kotlinx-datetime = "0.7.1-0.6.x-compat"
```

**Don't try to migrate the code to `kotlin.time.Instant` to "fix" this** unless you also upgrade Exposed. The compat artifact provides `kotlinx.datetime.Instant` and `kotlin.time.Instant` as *distinct* types — passing a `kotlin.time.Instant` into a `Column<kotlinx.datetime.Instant>` is a type error. You'd be fighting Exposed's API surface. The right long-term fix is a newer Exposed (1.x+, which is built against `kotlin.time.Instant`); until then, stay on `kotlinx.datetime.*` imports throughout and accept the deprecation warnings.

**A useful sanity check before committing to the pin:** look at what API surface the codebase uses. If it's just `Instant`, `Clock.System.now()`, `Instant.parse`, `Instant.DISTANT_PAST`, `Instant.toEpochMilliseconds()`, the typealiases cover it cleanly. The 0.7.0 changelog also renamed `dayOfMonth` → `day` and `monthNumber` → `month`, and dropped the `java.time.DayOfWeek`/`Month` typealiases — if any of those appear in code, plan for a real port rather than just pinning.

## Reading a noisy Gradle log fast

`./gradlew :server:run` produces a wall of DEBUG output from Hikari, Exposed, and Ktor. To find signal quickly:

1. **Search for `ERROR` and `FAILED`** first. Those are real failures. `WARN` is often informational ("event log disabled — falling back").
2. **In a stack trace, the top frame is the diagnostic.** `at dk.mustache.dagrofa.core.foo.Bar.method(Bar.kt:42)` is *your* code; one frame up into a library (Exposed, Ktor, kotlinx.serialization) tells you which subsystem failed. The library + the exception type usually identify the gotcha.
3. **`Application started in N seconds`** means Netty bound the port and the module wiring completed. If you see it, the server is up — any errors above it are warnings about disabled subsystems, not boot failures.
4. **`Responding at http://0.0.0.0:8080`** is the final "ready to serve" signal. Combined with (3) you know the server is actually up.
5. **Gradle's `BUILD FAILED in Ns` at the bottom** doesn't always mean the server failed — it can also mean `:server:run` exited non-zero because of a runtime crash mid-serve. Scroll up to find the actual exception.

A useful trick: run with `--quiet --console=plain` to suppress most Gradle noise and see just the server's stdout/stderr:

```bash
./gradlew :server:run --quiet --console=plain
```

## Suggested order when something is wrong

If the user says "server won't start" without more detail, work the ladder in this order — each step is cheap and the diagnostic output tells you which step actually applies:

1. Is anything listening on the server port already? (`lsof -nP -iTCP:8080 -sTCP:LISTEN`)
2. Is Postgres reachable? (`docker compose ps` → `(healthy)`)
3. Is Docker even installed and running? (`docker version` → Server section)
4. Did the dependency resolution land on a known-broken version? (`./gradlew :server:dependencies --configuration runtimeClasspath | grep <suspect>`)

Don't propose code changes before checking environment. Most "won't start" reports turn out to be "I forgot to start Postgres" or "previous run left port bound." Source changes are last resort, not first.
