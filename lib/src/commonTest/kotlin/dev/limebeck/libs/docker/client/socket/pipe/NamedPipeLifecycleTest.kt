@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.limebeck.libs.docker.client.socket.pipe

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class NamedPipeLifecycleTest {
    @Test fun pendingReadDoesNotBlockWriting() = runTest {
        val events = mutableListOf<String>()
        val reading = PendingRead(events)
        val pipe = NamedPipeTransport(object : PipeDriver {
            override fun read() = reading
            override fun write(bytes: ByteArray): PipeOperation = object : PipeOperation {
                override fun poll(): Int = bytes.size.also { events.add("written") }
                override fun bytes(count: Int): ByteArray = error("unused")
                override fun cancel() = error("already complete")
                override fun release() {}
            }
            override fun cancelAll() {}
            override fun close() {}
        })
        val job = launch { pipe.read() }
        runCurrent()
        withTimeout(50) { pipe.write(byteArrayOf(1)) }
        assertEquals(listOf("written"), events)
        job.cancelAndJoin()
        pipe.close()
    }

    @Test fun pendingWriteCancellationAlsoDrainsBeforeFree() = runTest {
        val events = mutableListOf<String>()
        val operation = PendingRead(events)
        val pipe = NamedPipeTransport(object : PipeDriver {
            override fun read(): PipeOperation = error("unused")
            override fun write(bytes: ByteArray) = operation
            override fun cancelAll() { events.add("cancelAll") }
            override fun close() { events.add("close") }
        })
        val writing = launch { pipe.write(byteArrayOf(1, 2, 3)) }
        runCurrent()
        writing.cancelAndJoin()
        pipe.close()
        assertEquals(listOf("cancel", "completed", "release", "cancelAll", "close"), events)
    }

    @Test fun cancellationWaitsForKernelCompletionBeforeRelease() = runTest {
        val events = mutableListOf<String>()
        val operation = PendingRead(events)
        val pipe = NamedPipeTransport(driver(operation, events))
        val reading = launch { pipe.read() }
        runCurrent()
        reading.cancelAndJoin()
        pipe.close()
        pipe.close()
        assertEquals(listOf("cancel", "completed", "release", "cancelAll", "close"), events)
    }

    @Test fun closeCancelsConcurrentReadAndWaitsBeforeHandleRelease() = runTest {
        val events = mutableListOf<String>()
        val operation = PendingRead(events)
        val pipe = NamedPipeTransport(driver(operation, events))
        val reading = launch { assertFailsWith<IllegalStateException> { pipe.read() } }
        runCurrent()
        pipe.close()
        reading.join()
        assertEquals(listOf("cancelAll", "cancel", "completed", "release", "close"), events)
        assertFailsWith<IllegalStateException> { pipe.read() }
    }

    @Test fun partialWritesPreserveBytes() = runTest {
        val received = mutableListOf<Byte>()
        val pipe = NamedPipeTransport(object : PipeDriver {
            override fun read(): PipeOperation = error("unused")
            override fun write(bytes: ByteArray): PipeOperation = object : PipeOperation {
                override fun poll(): Int = minOf(2, bytes.size).also { received.addAll(bytes.take(it)) }
                override fun bytes(count: Int): ByteArray = error("unused")
                override fun cancel() = error("already completed")
                override fun release() {}
            }
            override fun cancelAll() {}
            override fun close() {}
        })
        val input = "UTF8-привет".encodeToByteArray()
        pipe.write(input)
        pipe.close()
        assertContentEquals(input, received.toByteArray())
    }

    private class PendingRead(private val events: MutableList<String>) : PipeOperation {
        private var cancelled = false
        private var remaining = 2
        override fun poll(): Int? {
            if (!cancelled || remaining-- > 0) return null
            events.add("completed")
            error("ERROR_OPERATION_ABORTED")
        }
        override fun bytes(count: Int): ByteArray = error("unused")
        override fun cancel() { events.add("cancel"); cancelled = true }
        override fun release() { events.add("release") }
    }

    private fun driver(operation: PipeOperation, events: MutableList<String>) = object : PipeDriver {
        override fun read() = operation
        override fun write(bytes: ByteArray): PipeOperation = error("unused")
        override fun cancelAll() { events.add("cancelAll"); if ("completed" !in events) operation.cancel() }
        override fun close() { events.add("close") }
    }
}
