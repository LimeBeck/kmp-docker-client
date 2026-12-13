package dev.limebeck.libs.docker.client

import dev.limebeck.libs.docker.client.api.containers
import dev.limebeck.libs.docker.client.dsl.ApiCacheHolder
import dev.limebeck.libs.docker.client.dsl.api
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-001.md#api.groups */
class ApiCacheTest {
    private object First { val ApiCacheHolder.group by api { _: ApiCacheHolder -> "one" } }
    private object Second { val ApiCacheHolder.group by api { _: ApiCacheHolder -> 2 } }
    private val calls = AtomicInteger()
    private val DockerClient.extension by api { client: DockerClient ->
        calls.incrementAndGet()
        client.containers
        Any()
    }

    @Test fun namesDoNotCollideOnClientsOrExternalHolders() {
        DockerClient().use { client ->
            val external = object : ApiCacheHolder { override val apiCache = mutableMapOf<Any, Any>() }
            for (holder in listOf(client, external)) {
                assertEquals("one", with(First) { holder.group })
                assertEquals(2, with(Second) { holder.group })
            }
        }
    }

    @Test fun concurrentFirstAccessIsAtomicAndFactoriesCanUseOtherGroups() {
        DockerClient().use { client ->
            val workers = Executors.newFixedThreadPool(8)
            try {
                val ready = CyclicBarrier(8)
                val futures = List(8) { workers.submit<Any> { ready.await(5, TimeUnit.SECONDS); client.extension } }
                futures.forEach { assertSame(it.get(5, TimeUnit.SECONDS), client.extension) }
                assertEquals(1, calls.get())
            } finally {
                workers.shutdownNow()
            }
        }
    }
}
