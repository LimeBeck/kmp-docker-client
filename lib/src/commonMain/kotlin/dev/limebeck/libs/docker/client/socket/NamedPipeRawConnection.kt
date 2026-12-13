package dev.limebeck.libs.docker.client.socket

import dev.limebeck.libs.docker.client.dockerOperatingSystem
import dev.limebeck.libs.docker.client.validatePipePath
import dev.limebeck.libs.docker.client.socket.pipe.connectNamedPipe
import io.ktor.utils.io.*
import kotlinx.coroutines.*

internal suspend fun openRawConnectionNamedPipe(path: String): DockerRawConnection {
    validatePipePath(path)
    check(dockerOperatingSystem() == "windows") { "Windows named pipes require a Windows host" }
    return platformNamedPipeConnection(path)
}

internal expect suspend fun platformNamedPipeConnection(path: String): DockerRawConnection

internal suspend fun openManagedNamedPipe(path: String): DockerRawConnection {
    val pipe = connectNamedPipe(path)
    val input = ByteChannel(autoFlush = true)
    val output = ByteChannel(autoFlush = true)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val closed = CompletableDeferred<Unit>()
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { withContext(NonCancellable) { pipe.close() } }
    }
    scope.launch {
        try {
            while (isActive) input.writeFully(pipe.read() ?: break)
        } catch (failure: Throwable) { input.close(failure) } finally { input.close() }
    }
    scope.launch {
        val buffer = ByteArray(8192)
        try {
            while (isActive) {
                val size = output.readAvailable(buffer)
                if (size < 0) break
                if (size > 0) pipe.write(buffer.copyOf(size))
            }
        } catch (failure: Throwable) {
            output.close(failure)
            input.close(failure)
        }
    }
    return object : DockerRawConnection {
        override val read: ByteReadChannel = input
        override val write: ByteWriteChannel = output
        override fun close() {
            if (!closed.complete(Unit)) return
            input.cancel()
            output.close()
            scope.cancel()
        }
    }
}
