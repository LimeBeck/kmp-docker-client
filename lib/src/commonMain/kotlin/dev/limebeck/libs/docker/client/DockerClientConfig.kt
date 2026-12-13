package dev.limebeck.libs.docker.client

import kotlinx.serialization.json.Json

/**
 * Settings shared by a Docker client and its API groups.
 *
 * @property json JSON codec; defaults tolerate unknown fields and omitted explicit nulls.
 * @property connectionConfig Docker endpoint; defaults to DOCKER_HOST or the platform's local Docker endpoint.
 * @property auth Mutable registry-address-to-credentials map used by image pull/push. Kept in memory only;
 * callers must coordinate concurrent mutations. Docker CLI credential helpers are not read.
 */
data class DockerClientConfig(
    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    },
    val connectionConfig: ConnectionConfig = ConnectionConfig.default(),
    val auth: MutableMap<String, Auth> = mutableMapOf(),
) {
    /**
     * Local daemon transports. Docker contexts are not read. Explicit configuration overrides DOCKER_HOST.
     */
    sealed interface ConnectionConfig {
        companion object {
            /** Resolve DOCKER_HOST, then the platform's local endpoint. No connection is attempted. */
            fun default(): ConnectionConfig = defaultConnection()

            /** Parse a unix:// or local npipe:// endpoint, absolute Unix path or Win32 pipe path. */
            fun fromEndpoint(endpoint: String): ConnectionConfig = parseEndpoint(endpoint)
        }
        /**
         * Unix socket endpoint.
         * @param socketPath Filesystem path accessible to the calling process.
         */
        data class SocketConnection(val socketPath: String) : ConnectionConfig {
            init { require(socketPath.startsWith('/') && '\u0000' !in socketPath) { "An absolute Unix socket path is required" } }
        }

        /** Local Windows byte-mode named pipe. JVM, Node.js and Windows Native are supported. */
        data class NamedPipeConnection(val pipePath: String = "\\\\.\\pipe\\docker_engine") : ConnectionConfig {
            init { validatePipePath(pipePath) }
        }
    }

    /**
     * In-memory registry authentication, separate from permission to access the Docker daemon.
     */
    sealed interface Auth {
        /**
         * Registry username/password pair. Its string representation masks credentials.
         * @property username Registry account name.
         * @property password Registry password or access token used as a password.
         */
        data class Credentials(val username: String, val password: String) : Auth {
            override fun toString(): String =
                "Credentials(username=${username.take(3)}***, password=***)"
        }

        /**
         * Registry identity token returned by Docker authentication.
         * @property token Secret identity token; excluded from the string representation.
         */
        data class Token(val token: String) : Auth {
            override fun toString(): String = "Token(token=***)"
        }
    }
}
