package dev.limebeck.libs.docker.client

import dev.limebeck.libs.docker.client.DockerClientConfig.ConnectionConfig
import kotlin.test.*

class DefaultConnectionTest {
    @Test fun platformDefaults() {
        assertEquals(ConnectionConfig.NamedPipeConnection(), choose("windows"))
        assertEquals(ConnectionConfig.SocketConnection("/var/run/docker.sock"), choose("linux"))
        assertEquals(ConnectionConfig.SocketConnection("/Users/test/.docker/run/docker.sock"), choose("macos", home = "/Users/test"))
    }
    @Test fun macDesktopAndFallback() {
        assertEquals(ConnectionConfig.SocketConnection("/Users/test/.docker/run/docker.sock"), choose("macos", "/Users/test", files = setOf("/Users/test/.docker/run/docker.sock", "/var/run/docker.sock")))
        assertEquals(ConnectionConfig.SocketConnection("/var/run/docker.sock"), choose("macos", "/Users/test", files = setOf("/var/run/docker.sock")))
    }
    @Test fun rootlessSocketOnlyWhenPresent() {
        assertEquals(ConnectionConfig.SocketConnection("/run/user/1000/docker.sock"), choose("linux", runtime = "/run/user/1000", files = setOf("/run/user/1000/docker.sock")))
        assertEquals(ConnectionConfig.SocketConnection("/var/run/docker.sock"), choose("linux", runtime = "/run/user/1000"))
    }
    @Test fun explicitEnvironmentHasPriorityAndInvalidHostFails() {
        assertEquals(ConnectionConfig.SocketConnection("/tmp/docker.sock"), choose("macos", "/Users/test", host = "unix:///tmp/docker.sock"))
        assertEquals(ConnectionConfig.NamedPipeConnection("\\\\.\\pipe\\dockerDesktopLinuxEngine"), choose("windows", host = "npipe:////./pipe/dockerDesktopLinuxEngine"))
        assertFailsWith<IllegalArgumentException> { choose("windows", host = "tcp://localhost:2375") }
    }
    @Test fun endpointParsingAndValidation() {
        assertEquals(ConnectionConfig.SocketConnection("/tmp/a b.sock"), ConnectionConfig.fromEndpoint("unix:///tmp/a b.sock"))
        assertEquals(ConnectionConfig.NamedPipeConnection(), ConnectionConfig.fromEndpoint("\\\\.\\pipe\\docker_engine"))
        listOf("unix://relative", "npipe://server/pipe/test", "npipe:////./pipe/", "ssh://host", "", "unix:///tmp/\u0000bad").forEach {
            assertFailsWith<IllegalArgumentException> { ConnectionConfig.fromEndpoint(it) }
        }
    }
    private fun choose(os: String, home: String? = null, runtime: String? = null, host: String? = null, files: Set<String> = emptySet()) =
        chooseDefaultConnection(os, home, runtime, host, files::contains)
}
