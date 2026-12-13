# FEAT-002: Single-Host Dashboard Readiness for 1.0.0 {#root}

Status: ACCEPTED ROADMAP (not a claim of current readiness)
Module URI: `spec://io.github.limebeck.kmp-docker-client/specs/ipc/FEAT-002.md`

## Goal {#goal}
Version 1.0.0 must reliably support a management panel for one Docker host.
This target was accepted by the project owner. Complete Docker API coverage is not a release requirement.

## Boundary {#boundary}
- The library owns Docker API access, registry authentication, transport/session lifecycle, typed errors, and streaming behavior.
- The application owns user authentication, roles, credential storage, audit trails, HTTP/WebSocket access control, and orchestration policy.
- Unix domain sockets remain the baseline. Multi-host management, TCP/TLS transport, Swarm, and Windows named pipes are outside this 1.0.0 target.
- The sample dashboard is a development example, not a production authentication boundary.
- Compose project management belongs in an application/integration layer. Readiness requires validating the Docker operations that layer needs, not implementing a Compose engine inside the SDK.

## Priorities {#priorities}
1. Reliable interactive terminal: byte/chunk delivery without waiting for a newline, stdout/stderr framing where applicable, resize, cancellation, and session cleanup.
2. Reliable logs, stats, and events: bounded resource use, explicit failure/completion behavior, cancellation, daemon restart, and a documented application resubscription strategy.
3. Container lifecycle workflows: ports, mounts, environment, network attachment, recreate/update workflows, and explicit protection of persistent data.
4. Observable long operations: pull/push/load progress available to consumers, terminal success/error state, and cancellation semantics.
5. Stable API and release guarantees: consistent errors, connection ownership, documented compatibility, PR CI, and reproducible Maven Central publication.

## Milestones {#milestones}
- 0.1.0: released terminal/session ownership, bounded logs/stats/events, unsigned counters, and dashboard terminal sizing.
- 1.0.0-rc: one release combining the remaining single-host readiness work. Implement it in the ordered steps below; do not publish intermediate feature releases.
- 1.0.0: release only after the acceptance gates below pass and the release candidate has passed SDK integration tests against real Docker. Milestones describe scope, not delivery dates.

### Ordered release-candidate work {#milestones.rc}
1. Stabilize timing-sensitive tests, establish PR CI, and synchronize release documentation.
2. Validate create/start/inspect/recreate/delete with ports, environment, network attachment, and persistent volumes; retained data is an explicit assertion.
3. Expose pull/push/load progress, final success/error, and cancellation to consumers.
4. Validate stream termination and application resubscription after restart of an isolated Docker daemon, including repeated session cleanup. The owner resumed the remaining RC work on 2026-09-12. The isolated JVM/Docker 29 acceptance test now covers old-stream termination, explicit application resubscription, state reconciliation and repeated terminal socket cleanup; see docs/STREAM-RECOVERY.md.
5. Establish the supported Docker/platform CI matrix, public API compatibility baseline, migration guidance, and an SDK acceptance checklist.
6. Run the complete acceptance suite before publishing 1.0.0-rc. Preparing the candidate does not itself create a release tag.

### Stable release preparation {#milestones.stable}
- Prepare 1.0.0 with the published RC API, migration/compatibility guidance, and a Dokka-integrated user guide whose marked Kotlin examples compile.
- Validate the final preparation commit using the existing SDK matrix, ABI and warning checks. Tagging/publication remain a separate owner-authorized action.
- Track preparation and publication evidence in docs/RELEASE-1.0.0.md.

## Acceptance gates {#acceptance}
- SDK behavior is verified directly with Kotlin tests and real Docker. Dashboard UI, HTTP/WebSocket routes, forms, HTMX and fullscreen behavior are outside library release gates; the sample may be smoke-tested independently.
- Kotlin SDK integration tests validate creating a container with ports and a persistent volume, starting it, opening a terminal, observing logs/stats, recreating it with changed configuration, and deleting the container while retaining the data unless volume deletion was explicitly requested.
- An application-level Compose integration can use the supported SDK operations to inspect and manage its single-host resources; any external Compose dependency or unsupported operation is documented.
- Negative scenarios cover missing resources, registry failures, malformed/partial responses, connection loss, daemon restart, consumer failure, and cancellation.
- Streaming consumers receive data promptly; stopping a consumer or closing a session releases the associated connection. Repeated connect/disconnect tests must not show accumulating connections or jobs.
- Supported Docker versions and JVM/Linux X64/NodeJS environments are documented and tested in CI for every PR. Docker API 1.51 remains the baseline until its foundational contract is explicitly revised.
- Public compatibility checks and migration notes cover any breaking changes before 1.0.0; post-1.0 compatibility policy is documented before the stable release.
- Release validation includes successful build/test/publication and resolution of the published artifacts from Maven Central.

## Deprecation cleanup {#maintenance.deprecations}
- Before 1.0.0, audit and resolve deprecation warnings from maintained Kotlin code, Gradle/build plugins, and CI actions.
- Start with deprecated `ByteReadChannel.readUTF8Line` calls; preserve framing, EOF, malformed-input, and cancellation behavior when migrating.
- Track warnings from generated code or external dependencies separately and fix their generator/dependency source where possible. Do not hide warnings with blanket suppression.
- The RC cleanup is complete; retain warning-as-error checks for stable preparation and future maintenance.

## Deferred expansion {#deferred}
The missing-domain exploration in `spec://io.github.limebeck.kmp-docker-client/specs/ipc/FEAT-001.md#phases` is deferred behind this goal. It must not displace the single-host readiness work unless the project owner revises the priority.

### macOS and Windows release {#deferred.desktop-platforms}
The owner selected macOS and Windows support for one release on 2026-09-13. The milestone targets 2.0.0 and requires JVM and Kotlin/Native support for both operating systems. The release date remains open.

- Establish the supported CPU/OS matrix, including macOS Apple Silicon/Intel and Windows native target availability, before implementation. Any target limitation must be explicit in the release scope.
- Support local Docker Desktop connections: Unix domain sockets on macOS and Windows named pipes for native Windows processes. WSL2 support alone does not satisfy Windows support.
- Share connection configuration and lifecycle semantics across ordinary HTTP requests and duplex exec/attach transport; preserve cancellation and bounded resource cleanup.
- Port the dashboard and its launch/configuration handling, and document Docker endpoint selection on each OS.
- Require Kotlin SDK integration tests against real Docker on each OS/runtime combination: container lifecycle and retained volumes, image progress/errors, logs/stats/events, terminal UTF-8/resize, disconnect/cancellation and repeated session cleanup.
- Add platform CI, ABI validation and publication/consumer checks for all new native artifacts. Compilation alone is not platform acceptance.
- Distinguish running the client on Windows from managing Windows containers. Decide and document Windows-container coverage separately; do not infer it from Docker Desktop Linux-container tests.

#### Main-library desktop integration {#deferred.desktop-platforms.integration}
On 2026-09-17 the owner requested integrating desktop support into the main library,
including platform defaults, before their own runtime feedback. The SDK now targets
macOS ARM64 and Windows X64 Native, with JVM and Node adapters on both systems.
Default endpoint resolution, explicit overrides and local transport behavior follow
`spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-000.md#runtime.endpoints`.
The dashboard shares these defaults and supports JVM and the desktop Native targets.
On 2026-12-13 the owner approved retiring Intel macOS Native for Kotlin 2.5.0.
Intel Macs retain JVM and Node.js SDK tests and both JVM samples.

OS-fixture CI exercises the public SDK on Windows and both Mac architectures, including
HTTP, diagnostics, streaming logs and concurrent UTF-8 exec I/O with repeated cancellation.
Real Docker Desktop acceptance and native publication/consumption remain separate gates;
cross-compilation alone does not complete the milestone. See `docs/DESKTOP.md` for both
fixture and real-daemon commands. The version follows
`spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-002.md#publish.development`.

### Diagnostics integration with existing API extensions {#deferred.api-extensions}
API extensions already exist through extension properties and the public api() delegate with ApiCacheHolder/ApiDelegate; built-in API groups use the same mechanism. Preserve this mechanism and its existing usage patterns. The work here is to integrate safe diagnostics with extensions, not to introduce a replacement extension framework. Release number and date remain unassigned.

- Design a way for existing API extensions to supply safe operation metadata, including route templates, without adding their routes to a central SDK allowlist.
- Apply this metadata consistently to ordinary HTTP and exec/attach failures while retaining existing request, serialization, typed-error, cancellation and ownership contracts.
- Define the trust boundary: extension-supplied templates must not contain credentials, actual resource identifiers or query values. Keep `/{unknown}` when safe metadata is absent; do not fall back to exposing raw paths.
- Extend the existing extension example to demonstrate diagnostic metadata. Validate that an external API group receives useful error context without core route changes, and test sensitive-data exclusion and cancellation.
- Preserve compatibility with existing extensions that do not supply metadata; document the opt-in integration and check public API compatibility.

Related contract: `spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-001.md#errors.context`.

### Phased Compose integration {#deferred.compose}
On 2026-09-15 the owner selected both existing-project management and compose.yaml lifecycle support, delivered incrementally. Stage 1 is assigned to the owner-authorized 1.1.0 release on 2026-09-15. The owner requested a version bump on 2026-09-15; the additive existing-container control stage targets 1.2.0. CLI/file-lifecycle release numbers and dates remain unassigned. Compose remains an integration layer above the Engine APIs, consistent with #boundary. At the owner’s request, stage 1 is packaged inside lib; a future CLI backend can remain a separate module. The sequence below does not change other accepted milestones or the current platform baseline.

#### Existing-project discovery {#deferred.compose.discovery}
- Project-specific reads, logs and controls request an exact project label filter and check membership locally. Reuse inspections for log framing and expose the same pass through `getProjectSnapshot` for dashboard details.
- Introduce a Compose integration package inside lib using the existing DockerClient and its configured endpoint. Discover projects and services from Compose labels, including stopped containers; expose replicas, individual container states and health without implying that a project is healthy merely because containers are running.
- Distinguish one-off containers and resources with incomplete labels. Do not infer membership from container names or trust labels containing local file paths as permission to open files.
- Provide project/service inspection and multiplexed logs with service, container and stdout/stderr identity. Preserve bounded streaming, cancellation and client ownership.
- Acceptance: Kotlin tests on supported targets with a real disposable Compose project, stopped/scaled services, one-off containers, unrelated containers and stream cleanup. Document that projects with no remaining labeled resources cannot be discovered through Engine alone.

Stage 1 implementation uses the `dev.limebeck.libs.docker.compose` package inside `lib` and `DockerClient.compose`, with container-backed discovery, nullable project/service lookup and cold multiplexed logs. Network/volume-only projects are not discovered. Missing project/service labels remain explicit unassigned containers; invalid replica/one-off labels remain unknown. Discovery returns SDK error Results without losing context; log collection propagates failures and cancels sibling streams. The owner selected multi-service logs: services is a nullable set of exact names; null selects all project containers, an empty set produces an empty flow without Docker requests, and blank names are invalid. Copy the selection on API invocation. Provide a single-service String overload delegating to the set-based method with identical options and validation. Log selection defaults to at most 64 streams, rejecting larger selections before opening logs. Usage and limitations: docs/COMPOSE.md. This stage does not assign a release version or add mutation/UI operations.

#### Existing-resource controls and dashboard {#deferred.compose.controls}
The owner requested dashboard integration of the read-only stage 1 API on 2026-09-15: project/service views, replica state/health, existing container links and multi-service history/live logs. The owner authorized the next existing-container control stage on 2026-09-15.
The owner subsequently requested a project-page layout based on a supplied reference: summary cards, service table, search/status filtering and resource tabs. Counts and metadata reflect observed Docker resources; the view does not imply desired YAML scale or open label-supplied filesystem paths.
- Add explicit start/stop/restart operations for existing project/service containers, reporting per-container results and partial failures. These controls do not promise Compose dependency ordering, readiness or reconciliation.
- Add dashboard project/service views, state and logs, followed by these controls. Reuse existing resource details and terminal support.
- Acceptance: project isolation, partial failure reporting, cancellation, preserved volumes and dashboard smoke checks. Do not expose these controls as compose up/down.

The existing-container controls use the same package and client endpoint as discovery. Provide
start/stop/restart with nullable exact service sets and a single-service String overload. Empty
sets perform no requests; missing matches return an empty report. Default to confirmed regular
replicas; includeOneOff explicitly includes one-offs and unknown metadata. Complete discovery
before sequential mutations, retain per-container HTTP failures and continue the batch. Start/stop
HTTP 304 means the requested state is already satisfied and is accepted as success. Transport or
decoding exceptions and cancellation propagate and stop later requests without rollback; an
in-flight request may already have changed Docker. Stop/restart accept a per-container timeout
in seconds (null: daemon default, -1: indefinite, 0: immediate, positive: grace period).
The dashboard exposes project and service controls with confirmation and a result table, excludes
one-offs, and uses a 10-second stop/restart grace period. These controls are part of version 1.2.0.

#### Compose file lifecycle {#deferred.compose.cli}
- Add an optional backend invoking an installed Docker Compose CLI for config validation, up, down, pull and build. Delegate interpolation, file merging, profiles, dependencies and recreation to Compose.
- Require explicit trusted project directory, file list, project name and profile selection. Align the CLI Docker endpoint with the selected SDK endpoint; reject unsupported connection configurations rather than silently using another Docker context.
- Implement process adapters for the supported JVM, NodeJS and Linux X64 runtimes. Pass argument arrays without shell interpolation; specify working directory and environment handling, executable/version checks, bounded output, exit failures and cancellation/process cleanup. CLI credentials are a separate contract from the SDK in-memory auth map and must be documented.
- Preserve volumes by default; volume removal must be explicit. Document partial resource changes after failure or cancellation; do not imply transactional rollback.
- Acceptance: real-Compose integration tests for each supported runtime covering up/down, pull/build, profiles, multiple files, endpoint isolation, missing CLI, invalid configuration, nonzero exits, cancellation and retained data. Pin and document the tested Compose compatibility range.

#### Compose file lifecycle in dashboard {#deferred.compose.dashboard}
- Expose configured trusted Compose projects and CLI operations with progress and actionable failures after the backend passes its acceptance checks.
- Keep discovery-only projects usable without source files; require explicit source configuration before enabling file-based operations. Do not promise reconstruction of compose.yaml from Engine metadata.
- Acceptance: dashboard smoke tests for progress, failures, unavailable CLI/source files and explicit destructive options; SDK and backend integration gates remain independent of UI checks.

## Changelog {#changelog}
- 2026-12-13: assigned the desktop milestone to 2.0.0, retaining real Docker Desktop acceptance and publication checks.
- 2026-12-13: adopted Kotlin 2.5.0, retained Intel macOS JVM and Node.js checks, and limited macOS Native to Apple Silicon.
- 2026-09-15: owner selected nullable service-set log filtering plus a single-service String overload; empty sets perform no Docker requests.
- 2026-09-15: owner requested moving stage 1 Compose into lib and using filter/map for discovery; separate CLI backend remains a future option.
- 2026-09-15: owner selected phased Compose support for both existing projects and compose.yaml lifecycle; recorded integration stages and acceptance gates.
- 2026-09-15: owner clarified that API extensions already exist; plan diagnostic integration with them instead of a new extension mechanism.
- 2026-09-13: owner requested stable preparation and a user guide integrated with Dokka.
- 2026-09-13: owner clarified that SDK releases require library integration tests, not dashboard application acceptance.
- 2026-09-13: owner selected a future release combining macOS and Windows support on both JVM and Kotlin/Native.
- 2026-09-12: owner requested all remaining RC preparation; resumed and validated isolated daemon restart, without restarting the host daemon.
- 2026-09-12: owner deferred daemon-restart work and requested the remaining compatibility and release-readiness work first.
- 2026-09-12: owner consolidated remaining work into one 1.0.0-rc release, implemented step by step.
- 2026-09-11: accepted the single-host management-panel goal and corresponding 1.0.0 readiness gates.
