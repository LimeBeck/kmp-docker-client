package dev.limebeck.libs.docker.client.socket.pipe
internal actual suspend fun connectNamedPipe(path: String): Transport =
    throw UnsupportedOperationException("Native named-pipe driver requires Windows")
