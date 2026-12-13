package dev.limebeck.libs.docker.client.socket
actual suspend fun openRawConnectionUnix(path: String): DockerRawConnection =
    throw UnsupportedOperationException("Use NamedPipeConnection for Docker Desktop on Windows")
