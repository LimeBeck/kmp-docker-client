package dev.limebeck.libs.docker.client

internal actual fun dockerOperatingSystem(): String = System.getProperty("os.name").lowercase().let {
    when { it.startsWith("windows") -> "windows"; it.contains("mac") -> "macos"; else -> "linux" }
}
internal actual fun dockerEnvironment(name: String): String? = System.getenv(name)
    ?: if (name == "HOME") System.getProperty("user.home") else null
internal actual fun dockerPathExists(path: String): Boolean = java.nio.file.Files.exists(java.nio.file.Path.of(path))
