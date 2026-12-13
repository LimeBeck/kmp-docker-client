@file:OptIn(io.ktor.utils.io.InternalAPI::class)

package dev.limebeck.libs.docker.client.socket

import dev.limebeck.libs.docker.client.DockerClientConfig.ConnectionConfig
import io.ktor.client.engine.*
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.*
import io.ktor.client.plugins.sse.SSECapability
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.cio.*
import io.ktor.http.content.*
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlinx.io.EOFException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.TimeSource

internal class DockerEngineFactory(private val endpoint: ConnectionConfig) : HttpClientEngineFactory<HttpClientEngineConfig> {
    override fun create(block: HttpClientEngineConfig.() -> Unit): HttpClientEngine = when (endpoint) {
        is ConnectionConfig.SocketConnection -> CIO.create { block() }
        is ConnectionConfig.NamedPipeConnection -> LocalHttpEngine(HttpClientEngineConfig().apply(block)) {
            openRawConnectionNamedPipe(endpoint.pipePath)
        }
    }
}

/** One connection per request. No TCP listener, proxy, retry or replay of mutations. */
internal class LocalHttpEngine(
    override val config: HttpClientEngineConfig = HttpClientEngineConfig(),
    private val connect: suspend () -> DockerRawConnection,
) : HttpClientEngineBase("docker-local") {
    override val supportedCapabilities: Set<HttpClientEngineCapability<out Any>> = setOf(HttpTimeoutCapability, SSECapability)

    override fun close() {
        coroutineContext.cancel()
        super.close()
    }

    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val context = callContext()
        val scope = CoroutineScope(context)
        val settings = data.getCapabilityOrNull(HttpTimeoutCapability)
        var acquired: DockerRawConnection? = null
        val connection = try {
            timed(settings?.connectTimeoutMillis ?: 5_000, { ConnectTimeoutException(data, it) }) {
                connect().also { acquired = it }
            }
        } catch (failure: Throwable) {
            acquired?.close()
            throw failure
        }
        context[Job]!!.invokeOnCompletion { connection.close() }
        val activity = SocketActivity(settings?.socketTimeoutMillis, data)
        val input = ByteChannel(autoFlush = true)
        val receiver = scope.launch {
            val buffer = ByteArray(8192)
            try {
                while (true) {
                    val count = activity.io { connection.read.readAvailable(buffer) }
                    if (count < 0) break
                    if (count > 0) input.writeFully(buffer, 0, count)
                }
            } catch (failure: Throwable) { input.close(failure) } finally { input.close() }
        }
        try {
            val time = GMTDate()
            val headers = HeadersBuilder().apply { mergeHeaders(data.headers, data.body) { name, value -> append(name, value) } }
            val body = unwrap(data.body)
            val hasBody = body !is OutgoingContent.NoContent
            val length = headers[HttpHeaders.ContentLength]?.toLongOrNull()
            require(headers[HttpHeaders.ContentLength] == null || length != null && length >= 0) { "Invalid Content-Length" }
            require(headers[HttpHeaders.TransferEncoding] == null || headers[HttpHeaders.TransferEncoding].equals("chunked", true)) { "Unsupported Transfer-Encoding" }
            require(length == null || headers[HttpHeaders.TransferEncoding] == null) { "Ambiguous request framing" }
            val chunked = hasBody && length == null
            headers.remove(HttpHeaders.Connection)
            headers.remove(HttpHeaders.Expect) // Send immediately; never wait for 100-continue or replay a body.
            headers.remove(HttpHeaders.TransferEncoding)
            headers.append(HttpHeaders.Connection, "close")
            if (headers[HttpHeaders.Host] == null) headers.append(HttpHeaders.Host, "localhost")
            if (chunked) headers.append(HttpHeaders.TransferEncoding, "chunked")
            val builder = RequestResponseBuilder()
            try {
                builder.requestLine(data.method, data.url.fullPath, "HTTP/1.1")
                headers.build().forEach { name, values -> values.forEach { builder.headerLine(name, it) } }
                builder.emptyLine()
                activity.io {
                    connection.write.writePacket(builder.build())
                    connection.write.flush()
                }
            } finally { builder.release() }
            val upload = scope.launch {
                sendBody(body, length, chunked, connection.write, activity)
            }
            var informational = 0
            var raw = parseResponse(input) ?: throw EOFException("Docker closed before HTTP response")
            while (raw.status in 100..199 && raw.status != 101) {
                raw.release()
                check(++informational <= 8) { "Too many informational HTTP responses" }
                raw = parseResponse(input) ?: throw EOFException("Missing final HTTP response")
            }
            try {
                check(raw.status != 101) { "Use the raw exec/attach API for HTTP upgrades" }
                val status = HttpStatusCode(raw.status, raw.statusText.toString())
                val responseHeaders = HeadersBuilder().apply {
                    for (offset in raw.headers.offsets()) append(raw.headers.nameAtOffset(offset).toString(), raw.headers.valueAtOffset(offset).toString())
                }.build()
                val version = HttpProtocolVersion.parse(raw.version)
                val responseBody = ByteChannel(autoFlush = true)
                scope.launch {
                    try {
                        if (data.method != HttpMethod.Head && status.value !in listOf(204, 304)) {
                            receiveBody(input, responseBody, responseHeaders)
                        }
                    } catch (failure: Throwable) { responseBody.close(failure) } finally {
                        responseBody.close()
                        upload.cancel()
                        receiver.cancel()
                        connection.close()
                    }
                }
                val adapted = data.attributes.getOrNull(ResponseAdapterAttributeKey)
                    ?.adapt(data, status, responseHeaders, responseBody, data.body, context) ?: responseBody
                return HttpResponseData(status, time, responseHeaders, version, adapted, context)
            } finally { raw.release() }
        } catch (failure: Throwable) {
            receiver.cancel()
            connection.close()
            throw failure
        }
    }
}

private fun unwrap(body: OutgoingContent): OutgoingContent = if (body is OutgoingContent.ContentWrapper) unwrap(body.delegate()) else body

private suspend fun sendBody(body: OutgoingContent, length: Long?, chunked: Boolean, output: ByteWriteChannel, activity: SocketActivity) = coroutineScope {
    if (body is OutgoingContent.NoContent) return@coroutineScope
    val source = when (body) {
        is OutgoingContent.ByteArrayContent -> ByteReadChannel(body.bytes())
        is OutgoingContent.ReadChannelContent -> body.readFrom()
        is OutgoingContent.WriteChannelContent -> {
            val channel = ByteChannel(autoFlush = true)
            launch { try { body.writeTo(channel) } catch (failure: Throwable) { channel.close(failure); throw failure } finally { channel.close() } }
            channel
        }
        else -> error("Unsupported Docker request body")
    }
    val buffer = ByteArray(8192)
    var sent = 0L
    try {
        while (true) {
            val count = source.readAvailable(buffer)
            if (count < 0) break
            if (count == 0) continue
            sent += count
            check(length == null || sent <= length) { "Request exceeds Content-Length" }
            activity.io {
                if (chunked) output.writeStringUtf8("${count.toString(16)}\r\n")
                output.writeFully(buffer, 0, count)
                if (chunked) output.writeStringUtf8("\r\n")
                output.flush()
            }
        }
        source.closedCause?.let { throw it }
        check(length == null || sent == length) { "Truncated request body" }
        if (chunked) activity.io { output.writeStringUtf8("0\r\n\r\n"); output.flush() }
    } finally { source.cancel() }
}

private suspend fun receiveBody(input: ByteReadChannel, output: ByteWriteChannel, headers: Headers) {
    val lengths = headers.getAll(HttpHeaders.ContentLength)
    val encodings = headers.getAll(HttpHeaders.TransferEncoding)
    require(lengths == null || lengths.size == 1) { "Duplicate Content-Length" }
    require(encodings == null || encodings.size == 1 && encodings.single().equals("chunked", true)) { "Unsupported Transfer-Encoding" }
    require(lengths == null || encodings == null) { "Ambiguous response framing" }
    if (encodings != null) {
        while (true) {
            val text = strictLine(input).substringBefore(';')
            require(text.isNotEmpty() && text.all { it in "0123456789abcdefABCDEF" }) { "Invalid HTTP chunk" }
            val size = text.toLongOrNull(16) ?: error("HTTP chunk size overflow")
            if (size == 0L) {
                var trailerSize = 0
                while (true) {
                    val trailer = strictLine(input)
                    trailerSize += trailer.length + 2
                    check(trailerSize <= 32768) { "HTTP trailers too large" }
                    if (trailer.isEmpty()) return
                }
            }
            copyExact(input, output, size)
            check(strictLine(input).isEmpty()) { "Invalid chunk terminator" }
        }
    }
    if (lengths != null) {
        val length = lengths.single().toLongOrNull()
        require(length != null && length >= 0) { "Invalid Content-Length" }
        copyExact(input, output, length)
    } else input.copyTo(output)
}

private suspend fun copyExact(input: ByteReadChannel, output: ByteWriteChannel, length: Long) {
    if (input.copyTo(output, length) != length) throw EOFException("Truncated Docker HTTP body")
    output.flush()
}

private suspend fun strictLine(input: ByteReadChannel): String {
    val text = StringBuilder()
    while (true) {
        val byte = input.readByte().toInt() and 255
        if (byte == 13) {
            check(input.readByte() == 10.toByte()) { "Invalid HTTP CRLF" }
            return text.toString()
        }
        check(byte != 10 && text.length < 8192) { "Invalid or oversized HTTP framing line" }
        text.append(byte.toChar())
    }
}

// A daemon may wait for the complete upload before sending any response. A pending
// read and a pending write therefore share an idle deadline, not independent timers.
private class SocketActivity(private val timeout: Long?, private val request: HttpRequestData) {
    private val lastProgress = MutableStateFlow(TimeSource.Monotonic.markNow())

    suspend fun <T> io(block: suspend () -> T): T {
        if (timeout == null || timeout == HttpTimeoutConfig.INFINITE_TIMEOUT_MS) return block()
        return coroutineScope {
            // Do not charge consumer backpressure before this operation started.
            val started = TimeSource.Monotonic.markNow()
            val watchdog = launch {
                while (true) {
                    val idle = minOf(started.elapsedNow(), lastProgress.value.elapsedNow())
                    val remaining = timeout - idle.inWholeMilliseconds
                    if (remaining <= 0) throw SocketTimeoutException(request, null)
                    delay(remaining)
                }
            }
            try {
                block().also { lastProgress.value = TimeSource.Monotonic.markNow() }
            } finally {
                watchdog.cancel()
            }
        }
    }
}

private suspend fun <T> timed(timeout: Long?, failure: (Throwable?) -> Exception, block: suspend () -> T): T {
    if (timeout == null || timeout == HttpTimeoutConfig.INFINITE_TIMEOUT_MS) return block()
    val result = withTimeoutOrNull(timeout) { TimedResult(block()) } ?: throw failure(null)
    return result.value
}
private class TimedResult<T>(val value: T)
