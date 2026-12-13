# PROP-000: Foundational Decisions and Invariants {#root}

Status: ACTIVE  
Module URI: `spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-000.md`

## Immutable priorities (read first) {#invariants}
1. Human intent priority: Human > Specs > Tests > Code.
2. Client must remain Kotlin Multiplatform-first (`commonMain` source of truth).
3. Docker API interaction must preserve explicit `Result<Success, ErrorResponse>` contract.
4. Network transport baseline is Unix domain socket.

## Runtime architecture {#runtime}
- Main entrypoint is `DockerClient` with configurable JSON and connection settings.
- API version prefix is fixed at `1.51` unless explicitly revised in spec.
- All built-in HTTP and raw hijack requests must use the `/v1.51/` path prefix through the same path builder.
- Unix HTTP transport uses Ktor CIO client + unix socket capability integration. Windows named-pipe HTTP uses a local Ktor engine over the same byte transport as exec/attach, with one connection per request and no automatic mutation replay.

### Local endpoint selection {#runtime.endpoints}
The owner authorized integration into the main SDK on 2026-09-17, before desktop runtime feedback.
- Explicit ConnectionConfig takes precedence over environment/defaults. Otherwise use nonblank DOCKER_HOST, then platform defaults. Docker contexts are not read.
- Support unix:// endpoints, absolute Unix paths, local npipe:////./pipe/name endpoints and local Win32 pipe paths. Reject TCP/TLS, SSH and remote named pipes without falling back to another daemon.
- Windows defaults to `\\.\pipe\docker_engine`. macOS prefers `$HOME/.docker/run/docker.sock` when present; use `/var/run/docker.sock` if only that path exists, otherwise retain the user Desktop path for useful diagnostics. Linux prefers an existing `$XDG_RUNTIME_DIR/docker.sock`, otherwise `/var/run/docker.sock`.
- Resolve the endpoint once in DockerClientConfig; HTTP and raw connections share it. No background endpoint switching.
- Named-pipe I/O supports concurrent reads/writes and cancellation; native buffers and handles remain allocated until pending operations complete. HTTP uploads/responses remain streaming and bounded; explicit request/connect/socket timeouts must be honored.
- For named-pipe HTTP, successful reads or writes reset a finite socket idle deadline. A pending response read must allow a progressing upload.

## Serialization contract {#serialization}
- JSON parser defaults must tolerate daemon/schema drift:
  - `ignoreUnknownKeys = true`
  - `explicitNulls = false`
  - `coerceInputValues = true`
- Parse behavior:
  - HTTP 2xx => decode as success payload type
  - non-2xx => decode as `ErrorResponse`
- Missing or malformed error bodies, including HEAD responses, must fall back to an `ErrorResponse` containing the HTTP status.

## Auth contract {#auth}
- Registry auth shall be cached in `DockerClientConfig.auth`.
- Supported auth modes:
  - credentials (username/password)
  - identity token
- Registry server resolution should try canonical and fallback forms.

### HTTP logging {#auth.logging}
- HTTP logging must not record request or response bodies.
- Registry auth/config and HTTP authorization headers must be masked, including when DEBUG logging is enabled.
- Auth endpoint exchanges must be excluded from HTTP logging.

## Dashboard sample exposure {#samples.dashboard}
- The dashboard sample must bind to `127.0.0.1` by default.
- Container tables must wrap long names/image references and keep status/actions reachable using local horizontal scrolling on narrow screens.
- Remote access is not provided by the sample; adding it requires an explicit authenticated HTTP/WebSocket design.

## Platform support baseline {#platforms}
- JVM
- Linux X64
- NodeJS
- Desktop Native targets include macOS ARM64 and Windows X64. JVM and NodeJS use the local OS transport, including Unix sockets on Intel macOS. Windows-container behavior is a separate acceptance concern. Desktop runtime evidence is tracked under FEAT-002 and WAL.

## Non-goals (current phase) {#nongoals}
- TCP/TLS daemon connection support in core config.
- Non-Docker OCI runtime abstractions.

## Changelog {#changelog}
- 2026-12-13: owner approved Kotlin 2.5.0 and retiring Intel macOS Native while retaining JVM and NodeJS.
- 2026-09-11: clarified versioned requests, error-body fallbacks, safe logging, and dashboard binding after review.
- 2026-03-07: initial foundational spec created from existing implementation.
