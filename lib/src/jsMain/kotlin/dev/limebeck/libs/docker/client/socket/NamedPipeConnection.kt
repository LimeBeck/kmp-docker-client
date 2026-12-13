package dev.limebeck.libs.docker.client.socket
internal actual suspend fun platformNamedPipeConnection(path: String): DockerRawConnection = openRawConnectionUnix(path)
