package dev.limebeck.libs.docker.client.socket.pipe

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import kotlinx.coroutines.delay

internal actual suspend fun connectNamedPipe(path: String): Transport {
    check(Platform.isWindows()) { "Named pipes require Windows; use unix:// on Linux/macOS" }
    while (true) {
        val handle = Windows.api.CreateFileW(WString(path), 0xC0000000.toInt(), 0, null, 3, 0x40000000, null)
        if (handle != null && Pointer.nativeValue(handle) != -1L) return NamedPipeTransport(JvmPipeDriver(handle))
        val error = Native.getLastError()
        check(error == 231) { "CreateFileW failed: Win32 $error" }
        delay(10)
    }
}

// Pointer buffers are intentional: JNA byte[] marshalling does not retain memory for pending I/O.
internal interface WinApi : StdCallLibrary {
    fun CreateFileW(name: WString, access: Int, share: Int, security: Pointer?, creation: Int, flags: Int, template: Pointer?): Pointer?
    fun CreateEventW(security: Pointer?, manualReset: Int, initialState: Int, name: WString?): Pointer?
    fun ReadFile(handle: Pointer, buffer: Pointer, size: Int, transferred: Pointer, overlapped: Pointer): Int
    fun WriteFile(handle: Pointer, buffer: Pointer, size: Int, transferred: Pointer, overlapped: Pointer): Int
    fun GetOverlappedResult(handle: Pointer, overlapped: Pointer, transferred: Pointer, wait: Int): Int
    fun CancelIoEx(handle: Pointer, overlapped: Pointer?): Int
    fun CloseHandle(handle: Pointer): Int
}

internal object Windows {
    val api: WinApi by lazy { Native.load("kernel32", WinApi::class.java) }
}

private class JvmPipeDriver(private val handle: Pointer) : PipeDriver {
    override fun read(): PipeOperation = Operation(null)
    override fun write(bytes: ByteArray): PipeOperation = Operation(bytes)
    override fun cancelAll() { Windows.api.CancelIoEx(handle, null) }
    override fun close() { check(Windows.api.CloseHandle(handle) != 0) { "CloseHandle failed" } }

    private inner class Operation(private val output: ByteArray?) : PipeOperation {
        private val buffer = Memory((output?.size ?: 8192).toLong())
        private val transferred = Memory(4)
        private val overlapped = Memory((Native.POINTER_SIZE * 3 + 8).toLong())
        private var event: Pointer? = null
        private var initialError = 0

        init {
            try {
                overlapped.clear()
                transferred.clear()
                event = checkNotNull(Windows.api.CreateEventW(null, 1, 0, null)) { "CreateEventW failed" }
                overlapped.setPointer((Native.POINTER_SIZE * 2 + 8).toLong(), event)
                val started = if (output == null) {
                    Windows.api.ReadFile(handle, buffer, 8192, transferred, overlapped)
                } else {
                    buffer.write(0, output, 0, output.size)
                    Windows.api.WriteFile(handle, buffer, output.size, transferred, overlapped)
                }
                if (started == 0) initialError = Native.getLastError()
            } catch (failure: Throwable) { release(); throw failure }
        }

        override fun poll(): Int? {
            if (initialError != 0 && initialError != 997) return result(initialError)
            if (Windows.api.GetOverlappedResult(handle, overlapped, transferred, 0) != 0) {
                val count = transferred.getInt(0)
                return if (output == null && count == 0) -1 else count
            }
            return result(Native.getLastError())
        }

        private fun result(error: Int): Int? = when {
            error == 996 -> null
            output == null && error in listOf(109, 233) -> -1
            else -> error("Pipe I/O failed: Win32 $error")
        }

        override fun bytes(count: Int): ByteArray = buffer.getByteArray(0, count)
        override fun cancel() { Windows.api.CancelIoEx(handle, overlapped) }
        override fun release() {
            event?.let { Windows.api.CloseHandle(it) }
            overlapped.close()
            transferred.close()
            buffer.close()
        }
    }
}
