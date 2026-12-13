package dev.limebeck.libs.docker.client

import dev.limebeck.libs.docker.client.DockerClientConfig.ConnectionConfig

internal expect fun dockerOperatingSystem(): String
internal expect fun dockerEnvironment(name: String): String?
internal expect fun dockerPathExists(path: String): Boolean

internal fun defaultConnection(): ConnectionConfig = chooseDefaultConnection(
    dockerOperatingSystem(), dockerEnvironment("HOME"), dockerEnvironment("XDG_RUNTIME_DIR"),
    dockerEnvironment("DOCKER_HOST"), ::dockerPathExists,
)

internal fun chooseDefaultConnection(
    os: String, home: String?, runtimeDirectory: String?, host: String?, exists: (String) -> Boolean,
): ConnectionConfig {
    if (!host.isNullOrBlank()) return parseEndpoint(host)
    if (os == "windows") return ConnectionConfig.NamedPipeConnection()
    if (os == "macos" && !home.isNullOrBlank()) {
        val desktop = "${home.trimEnd('/')}/.docker/run/docker.sock"
        if (exists(desktop) || !exists("/var/run/docker.sock")) return ConnectionConfig.SocketConnection(desktop)
    }
    if (os == "linux" && !runtimeDirectory.isNullOrBlank()) {
        val rootless = "${runtimeDirectory.trimEnd('/')}/docker.sock"
        if (exists(rootless)) return ConnectionConfig.SocketConnection(rootless)
    }
    return ConnectionConfig.SocketConnection("/var/run/docker.sock")
}

internal fun parseEndpoint(endpoint: String): ConnectionConfig = when {
    endpoint.startsWith("unix://") -> ConnectionConfig.SocketConnection(endpoint.removePrefix("unix://"))
    endpoint.startsWith("npipe:////./pipe/") -> ConnectionConfig.NamedPipeConnection(
        "\\\\.\\pipe\\" + endpoint.removePrefix("npipe:////./pipe/"),
    )
    endpoint.startsWith("\\\\.\\pipe\\") -> ConnectionConfig.NamedPipeConnection(endpoint)
    endpoint.startsWith('/') && !endpoint.startsWith("//") -> ConnectionConfig.SocketConnection(endpoint)
    else -> throw IllegalArgumentException("Unsupported Docker endpoint: use unix:// or a local npipe:// endpoint; TCP/TLS and SSH are not supported")
}

internal fun validatePipePath(path: String) {
    require(path.startsWith("\\\\.\\pipe\\")) { "Only local Windows named pipes are supported" }
    val name = path.removePrefix("\\\\.\\pipe\\")
    require(name.isNotEmpty() && name.all { it.isLetterOrDigit() || it in "_.-" }) { "Invalid local Windows pipe name" }
}
