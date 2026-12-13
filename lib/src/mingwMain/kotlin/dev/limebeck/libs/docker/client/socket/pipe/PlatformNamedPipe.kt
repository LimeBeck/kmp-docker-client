@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.limebeck.libs.docker.client.socket.pipe

import kotlinx.cinterop.*
import kotlinx.coroutines.delay
import platform.windows.*

internal actual suspend fun connectNamedPipe(path: String): Transport {
    while (true) {
        val (handle, error) = memScoped {
            val opened = CreateFileW(path.wcstr.ptr, GENERIC_READ or GENERIC_WRITE.toUInt(), 0u, null, OPEN_EXISTING.toUInt(), FILE_FLAG_OVERLAPPED.toUInt(), null)
            opened to if (opened == null || opened == INVALID_HANDLE_VALUE) GetLastError() else 0u
        }
        if (handle != null && handle != INVALID_HANDLE_VALUE) return NamedPipeTransport(NativePipeDriver(handle))
        check(error == ERROR_PIPE_BUSY.toUInt()) { "CreateFileW failed: Win32 $error" }
        delay(10)
    }
}

private class NativePipeDriver(private val handle: HANDLE) : PipeDriver {
    override fun read(): PipeOperation = Operation(null)
    override fun write(bytes: ByteArray): PipeOperation = Operation(bytes)
    override fun cancelAll() { CancelIoEx(handle, null) }
    override fun close() { check(CloseHandle(handle) != 0) { "CloseHandle failed" } }

    private inner class Operation(private val output: ByteArray?) : PipeOperation {
        private val buffer = nativeHeap.allocArray<ByteVar>(output?.size ?: 8192)
        private val transferred = nativeHeap.alloc<DWORDVar>()
        private val overlapped = nativeHeap.alloc<OVERLAPPED>()
        private var event: HANDLE? = null
        private var initialError = 0u

        init {
            try {
                platform.posix.memset(overlapped.ptr, 0, sizeOf<OVERLAPPED>().convert())
                transferred.value = 0u
                event = checkNotNull(CreateEventW(null, 1, 0, null)) { "CreateEventW failed" }
                overlapped.hEvent = event
                val started = if (output == null) {
                    ReadFile(handle, buffer, 8192u, transferred.ptr, overlapped.ptr)
                } else {
                    output.forEachIndexed { index, byte -> buffer[index] = byte }
                    WriteFile(handle, buffer, output.size.toUInt(), transferred.ptr, overlapped.ptr)
                }
                if (started == 0) initialError = GetLastError()
            } catch (failure: Throwable) { release(); throw failure }
        }

        override fun poll(): Int? {
            if (initialError != 0u && initialError != ERROR_IO_PENDING.toUInt()) return result(initialError)
            if (GetOverlappedResult(handle, overlapped.ptr, transferred.ptr, 0) != 0) {
                val count = transferred.value.toInt()
                return if (output == null && count == 0) -1 else count
            }
            return result(GetLastError())
        }

        private fun result(error: UInt): Int? = when {
            error == ERROR_IO_INCOMPLETE.toUInt() -> null
            output == null && (error == ERROR_BROKEN_PIPE.toUInt() || error == ERROR_PIPE_NOT_CONNECTED.toUInt()) -> -1
            else -> error("Pipe I/O failed: Win32 $error")
        }

        override fun bytes(count: Int): ByteArray = buffer.readBytes(count)
        override fun cancel() { CancelIoEx(handle, overlapped.ptr) }
        override fun release() {
            event?.let { CloseHandle(it) }
            nativeHeap.free(overlapped)
            nativeHeap.free(transferred)
            nativeHeap.free(buffer)
        }
    }
}
