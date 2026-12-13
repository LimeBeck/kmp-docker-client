package dev.limebeck.libs.docker.client.utils

import dev.limebeck.libs.docker.client.diagnostics.*
import dev.limebeck.libs.docker.client.DockerClient
import dev.limebeck.libs.docker.client.model.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlin.contracts.ExperimentalContracts

data class HijackHandshake(
    val status: Int,
    val leftover: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as HijackHandshake

        if (status != other.status) return false
        if (!leftover.contentEquals(other.leftover)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = status
        result = 31 * result + leftover.contentHashCode()
        return result
    }
}

fun buildHttpHeader(
    method: HttpMethod,
    path: String,
    parameters: Parameters = Parameters.Empty,
    headers: Map<String, String> = emptyMap()
) = buildString {
    val url = listOfNotNull(path, parameters.formUrlEncode().takeIf { it.isNotEmpty() }).joinToString("?")
    append("${method.value} $url HTTP/1.1\r\n")
    headers.forEach { (k, v) ->
        append("$k: $v\r\n")
    }
    append("\r\n")
}

@OptIn(ExperimentalContracts::class)
val HijackHandshake.isError: Boolean
    get() = status != 101 && status != 200

internal const val MAX_HIJACK_HEADER_BYTES = 64 * 1024

suspend fun readHttp11Headers(channel: ByteReadChannel): HijackHandshake {
    val header = ByteArray(MAX_HIJACK_HEADER_BYTES)
    var size = 0
    var suffix = 0
    while (size < header.size) {
        val n = channel.readAvailable(header, size, minOf(8192, header.size - size))
        if (n < 0) error("EOF while reading HTTP headers")
        val end = size + n
        while (size < end) {
            suffix = (suffix shl 8) or (header[size++].toInt() and 0xff)
            if (suffix == 0x0d0a0d0a) {
                val statusLine = header.decodeToString(0, size).substringBefore("\r\n")
                val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                    ?: error("Bad HTTP status line: $statusLine")
                DockerClient.logger.debug("Hijack response: HTTP $status")
                return HijackHandshake(status, header.copyOfRange(size, end))
            }
        }
    }
    error("Docker hijack headers exceed $MAX_HIJACK_HEADER_BYTES bytes")
}

internal suspend fun <T> withPrefixedChannel(
    leftover: ByteArray,
    upstream: ByteReadChannel,
    block: suspend (ByteReadChannel) -> T
): T = coroutineScope {
    if (leftover.isEmpty()) return@coroutineScope block(upstream)
    val out = ByteChannel(autoFlush = true)
    val forwarder = launch {
        try {
            out.writeFully(leftover)
            upstream.copyTo(out)
            out.close(upstream.closedCause)
        } catch (error: Throwable) {
            out.close(error)
        }
    }
    try {
        block(out)
    } finally {
        forwarder.cancel()
        out.cancel()
    }
}

suspend fun DockerClient.createInteractiveSession(
    tty: Boolean,
    method: HttpMethod,
    path: String,
    parameters: Parameters = Parameters.Empty,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray? = null
): Result<ExecSession, ErrorResponse> = coroutineScope {
    val conn = try { openRawConnection() } catch (failure: Exception) {
        throw failure.withDockerContext(operationContext(method.value, path, DockerFailureStage.CONNECT))
    }

    val headers = buildHttpHeader(
        method = method,
        path = apiPath(path),
        parameters = parameters,
        headers = headers + buildMap {
            body?.let { set("Content-Length", body.size.toString()) }
        }
    )

    try {
        conn.write.writeFully(headers.encodeToByteArray())
        body?.let { conn.write.writeFully(it) }
        conn.write.flush()

        DockerClient.logger.debug("Send hijack request: ${operationContext(method.value, path, DockerFailureStage.HANDSHAKE)}")

        val hs = readHttp11Headers(conn.read)

        if (hs.isError) {
            conn.close()
            return@coroutineScope ErrorResponse("Docker hijack failed: HTTP ${hs.status}").asError()
                .withOperationContext(operationContext(method.value, path, DockerFailureStage.HANDSHAKE, hs.status))
        }

        DockerClient.logger.debug("Connection hjacked")

        val incomingFlow: Flow<LogLine> = flow {
            withPrefixedChannel(hs.leftover, conn.read) { channel ->
                channel.readLogLines(tty) { emit(it) }
            }
        }
        val chunks: Flow<OutputChunk> = flow {
            withPrefixedChannel(hs.leftover, conn.read) { channel ->
                channel.readOutputChunks(tty) { emit(it) }
            }
        }

        val session = ExecSession(incomingFlow, tty, conn, chunks).also {
            it.operationContext = operationContext(method.value, path, DockerFailureStage.HANDSHAKE, hs.status)
        }

        return@coroutineScope session.asSuccess()
    } catch (t: Throwable) {
        runCatching { conn.close() }.exceptionOrNull()?.let { cleanup ->
            if (cleanup !== t) t.addSuppressed(cleanup)
        }
        if (t is CancellationException) throw t
        throw t.withDockerContext(operationContext(method.value, path, DockerFailureStage.HANDSHAKE))
    }
}
