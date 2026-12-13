# Release 2.0.0

## Upgrade from 1.3.0

This major version changes how the SDK selects a Docker daemon and how callers match
`ConnectionConfig` subtypes. See the [migration examples](USAGE.md#migrating-from-1x)
and [image and Compose changes](COMPATIBILITY.md#migration-notes-for-image-and-compose-operations).
The Docker Engine API stays at **1.51**.

- Kotlin 2.5.0 and Ktor 3.6.2 build the SDK for JVM 17+, Node.js and Native on Linux X64,
  macOS ARM64 and Windows X64. Intel Macs use JVM or Node.js.
- The client supports local Windows named pipes and platform-specific Unix socket defaults.
- Tagged pushes select one tag. Archive downloads stream to the caller. Project snapshots
  reuse Compose container inspections.

## Release checks

- Require the final [MR #16](https://github.com/LimeBeck/kmp-docker-client/pull/16) revision
  to pass the four Docker/JDK jobs and three desktop jobs, including ABI checks, compiled
  guide examples, Dokka, Swarm, Compose and isolated daemon recovery.
- Record [real Docker Desktop results](DESKTOP.md#platform-checks) on Windows and macOS
  for each supported runtime. The OS fixture tests cover sockets and pipes only.
- For an authorized publication, merge the validated tree and create the immutable
  `v2.0.0` tag once. Verify Docs CI and Release CI, including the macOS publication job.
- Verify independent Maven resolution of the root, JVM, JS, Linux X64, macOS ARM64 and
  Windows X64 variants. Check the Linux X64 dashboard artifact before attaching it to
  the GitHub release.

Contracts include `spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-002.md#publish`
and `spec://io.github.limebeck.kmp-docker-client/specs/ipc/FEAT-002.md#deferred.desktop-platforms`.
