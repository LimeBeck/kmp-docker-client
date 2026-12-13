# Compatibility policy

**2.0.0** changes source compatibility and default connection behavior. The new `NamedPipeConnection` subtype requires a branch in exhaustive `when` expressions over `ConnectionConfig`. The default client now honors `DOCKER_HOST`, which can change the daemon an application controls. See [Migrating from 1.x](USAGE.md#migrating-from-1x) to preserve the previous Unix socket explicitly.

Version 1.3.0 introduced Swarm APIs and controls for existing Compose containers. Version 1.1.0 introduced Compose discovery and logs. Version 1.0.1 passed all four Docker/JDK PR matrix cells and release SDK checks. Its metadata, JVM, JS and Linux X64 artifacts are available on Maven Central. Stable 1.0.0 passed the Docker/JDK PR matrix, ABI checks and release SDK tests with the same public API as the RC. See [Migration to 1.0.0](MIGRATION-1.0.0.md).

## Supported scope and CI matrix

Each client addresses one local Docker daemon through a Unix domain socket or Windows named pipe. JVM and Node use the host OS transport; Native targets include Linux X64, macOS ARM64 and Windows X64. On Intel Macs use the JVM or Node.js client. Kotlin 2.5.0 no longer compiles the Intel macOS Native target. See [Desktop setup](DESKTOP.md) for defaults and validation status. Requests use Docker API **1.51**, with no automatic version negotiation. Older daemons that cannot serve 1.51 are unsupported. TCP/TLS, browser JavaScript, Windows ARM64 Native and automatic multi-host orchestration remain outside this target. Swarm cluster management, nodes, services, tasks, secrets and configs are supported through `client.swarm`; each client addresses one daemon. Resource operations require a manager; init/join/leave/unlock address the configured node. See [Swarm APIs](SWARM.md).

PR CI on Ubuntu 24.04 X64 runs the Cartesian product below. Every cell builds and tests the JVM, Node.js and Linux X64 targets, checks ABI, builds samples and generates Dokka:

| Docker Engine | Temurin JDK | Kotlin/JS Node.js | Kotlin/Native |
| --- | --- | --- | --- |
| 28.5.2 | 17 | 24.16.0 | Linux X64 |
| 28.5.2 | 21 | 24.16.0 | Linux X64 |
| 29.0.0 | 17 | 24.16.0 | Linux X64 |
| 29.0.0 | 21 | 24.16.0 | Linux X64 |

These are pinned regression targets, not a promise that every Docker patch release is tested. Docker 28.5 supports API 1.51; Docker 29.0 accepts it within its supported API range ([Docker API matrix](https://docs.docker.com/reference/api/engine/)). The workflow verifies `/v1.51/_ping` before testing. A compatible version range alone is not evidence that behavioral tests passed; inspect all four PR check results before merging.

The library emits JVM 17 bytecode. The build uses Kotlin 2.5.0 and Ktor 3.6.2. Consumer builds with older Kotlin compilers or other Ktor versions are not covered by this matrix. Kotlin/JS is tested under Node.js, not a browser. The Docker/JDK matrix validates Linux X64 Native; desktop targets have separate OS-fixture checks and require real Docker Desktop acceptance. Release CI retains Docker 28.5.2 / JDK 21.

## Migration notes for image and Compose operations

- `push("repo:v4")` publishes only `v4`. Use a plain repository without either tag to request all tags. A digest or conflicting tags produce a request error.
- Use `images.importImage(fromSrc = url)` or `importImage(fromSrc = "-", body = tar)` for a root filesystem. The existing `create` signatures remain available. For legacy URL imports, leave `fromImage` empty. A simultaneous pull and import is invalid.
- Archive reads now return a live channel. Read to EOF or cancel the channel before closing the client. Bound long waits, stops and restarts with your own coroutine deadline.
- `compose.getProjectSnapshot(name)` adds an optional `ComposeProjectSnapshot` with the project's original inspection data. Existing project and service lookups retain their return types.

## Public API baseline

The Kotlin Gradle Plugin generates reference ABI dumps at `lib/api/lib.api` (JVM) and `lib/api/lib.klib.api` (JS/Linux X64/macOS ARM64/Windows X64 KLib). The built-in ABI DSL currently requires an explicit experimental opt-in. Generated OpenAPI models are part of the public API and are included. Run:

```sh
./gradlew :lib:checkKotlinAbi --warning-mode=fail --console=plain --max-workers=2
```

The same check is attached to `check`/`build` and runs explicitly in PR CI. Desktop integration retains reference declarations for locally unsupported targets. Cross-compilation validates KLib declarations; native executable linking and runtime behavior still require the corresponding desktop host. See [Desktop setup](DESKTOP.md).

For an intentional API change, inspect the source and generated-model diff, assess migration impact, then regenerate locally:

```sh
./gradlew :lib:updateKotlinAbi --warning-mode=fail --console=plain --max-workers=2
```

Commit the reviewed reference diff with the change and migration notes. CI must never refresh the baseline automatically. The initial candidate baseline records the current API; it does not retroactively prove binary compatibility with 0.1.0. The checker also flags additions, so not every detected difference is a breaking change. Kotlin documents the mechanism in [binary compatibility validation](https://kotlinlang.org/docs/gradle-binary-compatibility-validation.html).

Snapshots do not prove behavior, JSON wire compatibility, transitive dependency compatibility or every Kotlin source-compatibility case. Changes to defaults, serialization names, nullability, coroutine ownership or generated schemas require tests and review even when the ABI check passes.

## Versioning after 1.0.0

Patch releases fix defects while preserving supported public API and documented behavior. Minor releases may add API; removal or incompatible changes require a major release. Before removing an API, provide a deprecated replacement and migration guidance in a minor release. Changes to generated public models count as API changes, not an implementation exception. Pre-1.0 and RC changes may still require migration and must be documented.

Kotlin, Ktor, coroutine and serialization upgrades need the same ABI and behavior review. The project does not guarantee arbitrary mixes of dependency versions. Keep the library's dependency set aligned until another combination has been tested.

## Warning policy

Kotlin compilation treats warnings as errors across library and samples, including generated code compilation. Gradle checks use `--warning-mode=fail`; Dokka uses `failOnWarning`. Do not blanket-suppress warnings to make CI green.

The OpenAPI generator currently prints diagnostics about unnamed `allOf` schemas while generating Docker's schema. These are generator diagnostics, not compiler or Gradle deprecations; changing schema/model generation requires API review and new snapshots. This known limitation is separate from a successful warning-as-error compilation.

Contracts: `spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-002.md#ci.pr` and `spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-002.md#ci.abi`.

## Desktop integration

The [desktop guide](DESKTOP.md) covers endpoint selection and host-specific tests. The [2.0.0 release checklist](RELEASE-2.0.0.md) tracks real Docker Desktop acceptance separately from the Linux matrix.
