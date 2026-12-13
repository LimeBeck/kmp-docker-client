# Windows and macOS

The SDK uses local Docker endpoints on JVM, Node.js and Kotlin/Native. Native targets are
`linuxX64`, `macosArm64` and `mingwX64`. Intel Macs support JVM and Node.js.
Windows ARM64 Native and browser JavaScript
are not targets. Running the client on Windows does not imply support for Windows-container
workflows; the desktop tests use Docker Desktop's Linux-container mode and Engine API 1.51.

## Default connection

```kotlin
DockerClient().use { docker ->
    println(docker.diagnoseConnection())
}
```

Import `dev.limebeck.libs.docker.client.DockerClient` and
`dev.limebeck.libs.docker.client.diagnostics.diagnoseConnection`, and call this from a coroutine.
The endpoint is resolved once when `DockerClientConfig` is constructed:

1. An explicit `connectionConfig` wins.
2. Otherwise a nonblank `DOCKER_HOST` wins.
3. Otherwise use the local platform default below.

| Host OS | Default |
| --- | --- |
| Windows | `\\.\pipe\docker_engine` |
| macOS | `$HOME/.docker/run/docker.sock`; `/var/run/docker.sock` if only the latter exists |
| Linux | Existing `$XDG_RUNTIME_DIR/docker.sock`; otherwise `/var/run/docker.sock` |

If neither macOS path exists, retain the user Docker Desktop path (or `/var/run/docker.sock`
when HOME is unavailable). The SDK does not start Docker, change permissions, inspect Docker
contexts or silently switch endpoints after a connection failure. Docker Desktop must be running.

## Explicit endpoints

```kotlin
val config = DockerClientConfig(
    connectionConfig = DockerClientConfig.ConnectionConfig.fromEndpoint(
        "npipe:////./pipe/dockerDesktopLinuxEngine"
    )
)
val docker = DockerClient(config)
```

`fromEndpoint` also accepts `unix:///absolute/path`, an absolute Unix path and a local Win32
pipe path. `SocketConnection(path)` remains available; `NamedPipeConnection()` selects the
standard Windows pipe. A raw pipe string in Kotlin is `"""\\.\pipe\docker_engine"""`.

Use `docker context inspect --format '{{.Endpoints.docker.Host}}'` to find the CLI context's
endpoint and pass it explicitly if it differs from the default. TCP/TLS, SSH and remote named
pipes are rejected. An unsupported `DOCKER_HOST` causes an error instead of connecting to a
different daemon. Explicit config can override it.

HTTP calls and exec/attach share the endpoint. Unix HTTP uses CIO. Named-pipe HTTP uses a
Ktor engine with streaming uploads/downloads, chunked framing and one connection per request;
it never opens a local TCP proxy or automatically retries mutations. JVM Windows uses JNA;
Native Windows uses WinAPI. Node uses `net` pipes. For a finite socket timeout, a successful
read or write resets the idle timer, including uploads awaiting a response. Pipe cancellation retains native buffers
until the OS completes I/O. Stop collectors and close sessions before closing the client.

## Build and run the dashboard

Run from the repository root with JDK 17+. The dashboard defaults to the same endpoint as the
SDK, port 8080 and `127.0.0.1`. Open `http://127.0.0.1:8080/host`.

Windows (PowerShell):

```powershell
./gradlew.bat :sample:htmxDashboard:jvmRun
# Or a standalone Windows x64 executable:
./gradlew.bat :sample:htmxDashboard:linkDebugExecutableMingwX64
./sample/htmxDashboard/build/bin/mingwX64/debugExecutable/htmxDashboard.exe
```

macOS Apple Silicon:

```bash
./gradlew :sample:htmxDashboard:linkDebugExecutableMacosArm64
./sample/htmxDashboard/build/bin/macosArm64/debugExecutable/htmxDashboard.kexe
```

On Intel Macs run the samples on the JVM. [Kotlin 2.5.0](https://kotlinlang.org/docs/whatsnew25.html)
no longer compiles Native executables for Intel macOS.

```bash
./gradlew :sample:htmxDashboard:jvmRun
./gradlew :sample:terminalApp:jvmRun
```

Both dashboard arguments are optional: `[docker-endpoint] [http-port]`. For example:

```powershell
./sample/htmxDashboard/build/bin/mingwX64/debugExecutable/htmxDashboard.exe 'npipe:////./pipe/docker_engine' 8081
```

## Platform checks

The scripts exercise the **main SDK**, including JSON requests, diagnostics, live logs, UTF-8
exec with simultaneous input/output and repeated cancellation/close. They run on JVM and
Node.js on every host and also on Native for Windows x64, Apple Silicon and Linux x64.
The fixture requires Python 3. Windows uses PowerShell 7.

Without Docker (a real OS socket/pipe, with scripted daemon responses):

```powershell
./scripts/test-desktop.ps1
```

```bash
bash scripts/test-desktop.sh
```

With real Docker Desktop:

```powershell
./scripts/test-desktop.ps1 -Docker -Endpoint 'npipe:////./pipe/docker_engine'
```

```bash
bash scripts/test-desktop.sh --docker "unix://$HOME/.docker/run/docker.sock"
```

The Docker mode pulls Alpine, creates one labeled container without networking, and removes
that exact container on exit. Existing containers and volumes are untouched. It requires a
Linux-container daemon supporting API 1.51. The scripts fail rather than silently skip if the
endpoint or fixture is unavailable.

The Desktop SDK workflow checks the OS fixture and builds the JVM samples on Windows x64,
macOS ARM64 and Intel macOS. It also builds the Native dashboard on Windows x64 and
Apple Silicon. Real Docker Desktop feedback is a separate acceptance step.
Compilation and mocked daemon responses alone do not establish Docker Desktop compatibility.

## Compatibility

The existing `DockerClientConfig` constructor signature and `SocketConnection` remain intact.
`SocketConnection` validates that its path is absolute and contains no NUL characters.
`NamedPipeConnection` is a new sealed-interface subtype: exhaustive `when` expressions over
`ConnectionConfig` need a branch for it. Default endpoint selection is a behavioral change:
set `connectionConfig` explicitly to retain a particular socket regardless of environment.
The fixed API version, error Results and independent ownership of terminal sessions are unchanged.

Contract: `spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-000.md#runtime.endpoints`.
