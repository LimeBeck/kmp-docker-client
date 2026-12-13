package dev.limebeck.libs.docker.client

import dev.limebeck.libs.docker.client.api.*
import dev.limebeck.libs.docker.client.diagnostics.*
import dev.limebeck.libs.docker.client.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.collect
import kotlin.test.*

/** Opt-in only: scripts supply DOCKER_HOST and an owned, disposable Linux fixture container. */
class DesktopTransportTest {
    @Test fun sdkPingLogsAndDuplexExec() = runTest(timeout = 90.seconds) { withContext(Dispatchers.Default) {
        val fixture = requireNotNull(dockerEnvironment("KMP_DESKTOP_CONTAINER")) { "Run the desktop fixture script" }
        require(fixture.matches(Regex("[a-f0-9]{12,64}")))
        withTimeout(60_000) {
            DockerClient().use { client ->
                assertEquals(ConnectionProblem.NONE, client.diagnoseConnection().problem)
                repeat(5) {
                    val logsReady = CompletableDeferred<Unit>()
                    val logs = launch {
                        client.containers.getLogs(fixture, ContainerLogsParameters(follow = true)).getOrThrow().collect {
                            if (it.line.contains("spike-ready")) logsReady.complete(Unit)
                        }
                    }
                    logsReady.await()
                    delay(50)
                    logs.cancelAndJoin()
                    val exec = client.containers.execCreate(fixture, ExecConfig(
                        attachStdin = true, attachStdout = true, attachStderr = true, tty = true,
                        cmd = listOf("sh", "-c", "stty -echo; printf 'spike-exec-ready\\n'; while IFS= read -r line; do printf 'spike-reply:%s\\n' \"\$line\"; done"),
                    )).getOrThrow()
                    client.exec.startInteractive(exec.id).getOrThrow().use { session ->
                        val ready = CompletableDeferred<Unit>()
                        val echoed = CompletableDeferred<Unit>()
                        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                            // Keep bytes across chunks; UTF-8 need not align with transport reads.
                            val bytes = mutableListOf<Byte>()
                            session.incomingChunks.collect { chunk ->
                                bytes.addAll(chunk.bytes.toList())
                                check(bytes.size <= 65536)
                                val text = bytes.toByteArray().decodeToString()
                                if (text.contains("spike-exec-ready")) ready.complete(Unit)
                                if (text.contains("spike-reply:UTF8-привет")) echoed.complete(Unit)
                            }
                        }
                        ready.await()
                        session.send("UTF8-привет\n")
                        echoed.await()
                        delay(50)
                        collector.cancelAndJoin()
                    }
                }
            }
        }
    } }
}
