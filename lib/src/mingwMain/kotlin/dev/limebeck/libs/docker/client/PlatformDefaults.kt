@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package dev.limebeck.libs.docker.client
import kotlinx.cinterop.toKString
internal actual fun dockerOperatingSystem(): String = "windows"
internal actual fun dockerEnvironment(name: String): String? = platform.posix.getenv(name)?.toKString()
internal actual fun dockerPathExists(path: String): Boolean = platform.posix.access(path, 0) == 0
