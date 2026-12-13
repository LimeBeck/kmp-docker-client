package dev.limebeck.libs.docker.client.socket.pipe

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface Transport {
    /** null is EOF; non-null results must contain at least one byte. */
    suspend fun read(): ByteArray?
    suspend fun write(bytes: ByteArray)
    suspend fun close()
}

internal expect suspend fun connectNamedPipe(path: String): Transport

/** Native buffers and OVERLAPPED remain owned until terminal completion, including cancellation. */
internal interface PipeOperation {
    /** null means pending, -1 means read EOF; any exception means terminal I/O failure. */
    fun poll(): Int?
    fun bytes(count: Int): ByteArray
    fun cancel()
    fun release()
}

internal interface PipeDriver {
    fun read(): PipeOperation
    fun write(bytes: ByteArray): PipeOperation
    fun cancelAll()
    fun close()
}

internal suspend fun PipeOperation.await(): Int {
    var completed = false
    try {
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = try { poll() } catch (failure: Exception) {
                completed = true
                throw failure
            }
            if (count != null) {
                completed = true
                return count
            }
            delay(2)
        }
    } finally {
        if (!completed) withContext(NonCancellable) {
            cancel()
            // CancelIoEx is a request, not completion. Never free a kernel-owned buffer early.
            while (try { poll() == null } catch (_: Exception) { false }) delay(2)
        }
    }
}

internal class NamedPipeTransport(private val driver: PipeDriver) : Transport {
    private val state = Mutex()
    private val reader = Mutex()
    private val writer = Mutex()
    private var closed = false
    private var released = false

    override suspend fun read(): ByteArray? = reader.withLock {
        val operation = state.withLock { check(!closed); driver.read() }
        try {
            val count = operation.await()
            if (count < 0) null else {
                check(count > 0) { "Empty pipe read" }
                operation.bytes(count)
            }
        } finally { operation.release() }
    }

    override suspend fun write(bytes: ByteArray) = writer.withLock {
        var offset = 0
        while (offset < bytes.size) {
            val remaining = bytes.copyOfRange(offset, minOf(bytes.size, offset + 8192))
            val operation = state.withLock { check(!closed); driver.write(remaining) }
            try {
                val count = operation.await()
                check(count in 1..remaining.size) { "Invalid pipe write length" }
                offset += count
            } finally { operation.release() }
        }
    }

    override suspend fun close() = withContext(NonCancellable) {
        state.withLock {
            if (!closed) {
                closed = true
                driver.cancelAll()
            }
        }
        // No handle reuse while an outstanding read/write still refers to this handle.
        reader.withLock { writer.withLock { state.withLock {
            if (!released) {
                released = true
                driver.close()
            }
        } } }
    }
}
