package dev.limebeck.libs.docker.client

import dev.limebeck.libs.docker.client.socket.LocalHttpEngine
import dev.limebeck.libs.docker.client.socket.openRawConnectionUnix
import io.ktor.client.HttpClient
import io.ktor.client.engine.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlin.test.*

/** Runs the Windows HTTP engine over a real Unix byte stream, independently of WinAPI. */
class LocalHttpEngineTest {
    private suspend fun peer(reply: DockerReply, block: suspend (HttpClient, MockDockerDaemon) -> Unit) {
        MockDockerDaemon(listOf(reply)).use { daemon ->
            val factory = object : HttpClientEngineFactory<HttpClientEngineConfig> {
                override fun create(block: HttpClientEngineConfig.() -> Unit): HttpClientEngine =
                    LocalHttpEngine(HttpClientEngineConfig().apply(block)) { openRawConnectionUnix(daemon.path.toString()) }
            }
            HttpClient(factory) { install(HttpTimeout) }.use { client ->
                withTimeout(5000) { block(client, daemon) }
                daemon.checkHealthy()
            }
        }
    }
    @Test fun fixedBodyAndHeaders() = runBlocking {
        peer(DockerReply("ok")) { client, daemon ->
            assertEquals("ok", client.post("http://localhost/v1.51/test?q=1") {
                header("X-Registry-Auth", "opaque")
                setBody("hello")
            }.bodyAsText())
            assertEquals("hello", daemon.requests.single().body)
            assertEquals("opaque", daemon.requests.single().headers["x-registry-auth"])
            assertEquals("POST /v1.51/test?q=1 HTTP/1.1", daemon.requests.single().line)
        }
    }
    @Test fun streamingUploadUsesChunkedFraming() = runBlocking {
        peer(DockerReply("ok")) { client, daemon ->
            assertEquals("ok", client.post("http://localhost/upload") {
                setBody(object : OutgoingContent.WriteChannelContent() {
                    override suspend fun writeTo(channel: ByteWriteChannel) {
                        repeat(20) { channel.writeStringUtf8("привет"); channel.flush() }
                    }
                })
            }.bodyAsText())
            assertEquals("chunked", daemon.requests.single().headers["transfer-encoding"])
            assertEquals("привет".repeat(20), daemon.requests.single().body)
        }
    }
    @Test fun decodesChunksAndTrailers() = runBlocking {
        peer(DockerReply("3\r\nabc\r\n2\r\nde\r\n0\r\nX-Test: yes\r\n\r\n", headers = mapOf("Transfer-Encoding" to "chunked"))) { client, _ ->
            assertEquals("abcde", client.get("http://localhost/logs").bodyAsText())
        }
    }
    @Test fun truncatedContentLengthFails() = runBlocking {
        peer(DockerReply("short", declaredLength = 20)) { client, _ ->
            assertFails { client.get("http://localhost/logs").bodyAsText() }
        }
    }
    @Test fun truncatedChunkAndMissingTerminatorFail() = runBlocking {
        for (body in listOf("5\r\nabc", "3\r\nabc\r\n")) {
            peer(DockerReply(body, headers = mapOf("Transfer-Encoding" to "chunked"))) { client, _ ->
                assertFails { client.get("http://localhost/logs").bodyAsText() }
            }
        }
    }
    @Test fun headDoesNotWaitForBody() = runBlocking {
        peer(DockerReply(status = "404 Not Found", declaredLength = 100, keepOpen = true)) { client, _ ->
            assertEquals(HttpStatusCode.NotFound, client.head("http://localhost/missing").status)
        }
    }
    @Test fun continuedUploadProgressKeepsThePendingReadAlive() = runBlocking {
        peer(DockerReply("ok")) { client, daemon ->
            val response = client.post("http://localhost/upload") {
                timeout { socketTimeoutMillis = 400 }
                setBody(object : OutgoingContent.WriteChannelContent() {
                    override suspend fun writeTo(channel: ByteWriteChannel) {
                        repeat(10) {
                            channel.writeStringUtf8("data")
                            channel.flush()
                            delay(80)
                        }
                    }
                })
            }
            assertEquals("ok", response.bodyAsText())
            assertEquals("data".repeat(10), daemon.requests.single().body)
        }
    }

    @Test fun idleSocketTimeoutClosesPeer() = runBlocking {
        peer(DockerReply(keepOpen = true, sendResponse = false)) { client, daemon ->
            val failure = assertFails { client.get("http://localhost/ping") { timeout { socketTimeoutMillis = 100 } } }
            assertTrue(generateSequence(failure) { it.cause }.any { it is io.ktor.client.network.sockets.SocketTimeoutException })
            while (!daemon.peerClosed.get()) delay(10)
        }
    }
    @Test fun cancellationClosesIdleStream() = runBlocking {
        peer(DockerReply(keepOpen = true, headers = mapOf("Transfer-Encoding" to "chunked"))) { client, daemon ->
            val collector = launch { client.prepareGet("http://localhost/events").execute { it.bodyAsChannel().readByte() } }
            while (!daemon.responseSent.get()) delay(10)
            collector.cancelAndJoin()
            while (!daemon.peerClosed.get()) delay(10)
        }
    }
}
