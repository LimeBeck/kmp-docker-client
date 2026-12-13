@file:OptIn(io.ktor.utils.io.InternalAPI::class)

package dev.limebeck.libs.docker.client.dsl

import io.ktor.utils.io.locks.reentrantLock
import io.ktor.utils.io.locks.withLock

import kotlin.jvm.JvmName
import kotlin.reflect.KProperty

interface ApiCacheHolder {
    val apiCache: MutableMap<Any, Any>
}

internal class ClientApiCache : MutableMap<Any, Any> by mutableMapOf() {
    val lock = reentrantLock()
}

// Third-party holders can still supply a plain mutable map.
private val externalCacheLock = reentrantLock()

class ApiDelegate<T : Any, R : ApiCacheHolder>(val factory: (R) -> T) {
    @Suppress("UNCHECKED_CAST")
    operator fun getValue(thisRef: R, property: KProperty<*>): T {
        val cache = thisRef.apiCache
        val lock = (cache as? ClientApiCache)?.lock ?: externalCacheLock
        return lock.withLock {
            // The delegate is unique to the extension declaration, even across same-name imports.
            cache.getOrPut(this) { factory(thisRef) } as T
        }
    }
}

fun <T : Any, R : ApiCacheHolder> api(factory: (R) -> T) =
    ApiDelegate(factory)

typealias ApiFactory<T, R> = (R) -> T

@JvmName("apiDelegateExtension")
fun <T : Any, R : ApiCacheHolder> ApiFactory<T, R>.api() =
    ApiDelegate(this)
