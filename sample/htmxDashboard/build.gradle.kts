@file:OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)

plugins {
    alias(libs.plugins.multiplatform)
}

kotlin {
    @Suppress("DEPRECATION") // Retain Intel macOS alongside Apple Silicon.
    val desktops = listOf(linuxX64(), macosArm64(), macosX64(), mingwX64())
    desktops.forEach { target -> target.binaries.executable {
        entryPoint = "main"
        if (buildType == org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE) {
            binaryOption("smallBinary", "true")
        }
    } }
    jvm {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
        mainRun { mainClass = "MainKt" }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":lib"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.websockets)
            implementation(libs.ktor.server.html.builder)
            implementation(libs.kotlinx.html)
        }
    }
}
