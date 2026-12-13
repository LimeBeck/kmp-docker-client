package dev.limebeck.libs.docker.client

@JsModule("node:process")
@JsNonModule
private external object Process { val platform: String; val env: dynamic }
@JsModule("node:fs")
@JsNonModule
private external object Fs { fun existsSync(path: String): Boolean }
@JsModule("node:os")
@JsNonModule
private external object Os { fun homedir(): String }
internal actual fun dockerOperatingSystem(): String = when (Process.platform) { "win32" -> "windows"; "darwin" -> "macos"; else -> "linux" }
internal actual fun dockerEnvironment(name: String): String? = (Process.env[name] as? String) ?: if (name == "HOME") Os.homedir() else null
internal actual fun dockerPathExists(path: String): Boolean = Fs.existsSync(path)
