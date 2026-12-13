import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.openapi.generator)
    alias(libs.plugins.dokka)
}

val schemaFilePath = "$rootDir/specs/v1.51.yaml"
val generatedOpenApiDir = layout.buildDirectory.dir("generated/openapi")

val usageGuide = rootProject.layout.projectDirectory.file("docs/USAGE.md")
val guideSamplesDir = layout.buildDirectory.dir("generated/guideSamples")
val generateGuideSamples = tasks.register("generateGuideSamples") {
    inputs.file(usageGuide)
    outputs.dir(guideSamplesDir)
    doLast {
        val snippets = Regex("<!-- compile-sample -->\\s*```kotlin\\s*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
            .findAll(usageGuide.asFile.readText()).map { it.groupValues[1] }.toList()
        check(snippets.isNotEmpty()) { "No compilable samples found in docs/USAGE.md" }
        val output = guideSamplesDir.get().file("UsageGuideSamples.kt").asFile
        output.parentFile.mkdirs()
        output.writeText("package dev.limebeck.libs.docker.guide\n\n" + snippets.joinToString("\n"))
    }
}

// Only the disposable fixture harness enables these real-Docker tests.
val fixtureProject = providers.gradleProperty("composeFixtureProject")
val fixtureSources = layout.buildDirectory.dir("generated/composeFixture")
val generateComposeFixture = tasks.register("generateComposeFixture") {
    inputs.property("projectName", fixtureProject.orElse(""))
    outputs.dir(fixtureSources)
    doLast {
        val name = fixtureProject.get()
        require(name.matches(Regex("[a-z0-9][a-z0-9_-]+")))
        fixtureSources.get().file("FixtureProject.kt").asFile.apply {
            parentFile.mkdirs()
            writeText("package dev.limebeck.libs.docker.compose\ninternal const val FIXTURE_PROJECT = \"$name\"\n")
        }
    }
}

// Enabled only by scripts/with-swarm-fixture.sh against a disposable manager.
val swarmFixtureSocket = providers.gradleProperty("swarmFixtureSocket")
val swarmFixtureSources = layout.buildDirectory.dir("generated/swarmFixture")
val generateSwarmFixture = tasks.register("generateSwarmFixture") {
    inputs.property("socket", swarmFixtureSocket.orElse(""))
    outputs.dir(swarmFixtureSources)
    doLast {
        val socket = swarmFixtureSocket.get()
        require(socket.matches(Regex("/tmp/kmp-rc\\.[A-Za-z0-9]+/docker\\.sock")))
        swarmFixtureSources.get().file("SwarmFixture.kt").asFile.apply {
            parentFile.mkdirs()
            writeText("package dev.limebeck.libs.docker.client.api\ninternal const val SWARM_SOCKET = \"$socket\"\n")
        }
    }
}

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {
        keepLocallyUnsupportedTargets.set(true)
    }

    linuxX64()
    macosArm64()
    // Intel macOS remains in the requested desktop matrix despite upstream target deprecation.
    @Suppress("DEPRECATION")
    macosX64()
    mingwX64()

    js {
        nodejs {
            testTask {
                useMocha {
                    timeout = "30s"
                }
            }
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generatedOpenApiDir.map { it.dir("src/main/kotlin") })
            dependencies {
                implementation(kotlin("stdlib")) // Required
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.datetime)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.cio)
                implementation("io.ktor:ktor-http-cio:${libs.versions.ktor.get()}")
                implementation(libs.ktor.client.logging)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.client.serialization)
                implementation(libs.ktor.serialization.json)
            }

        }
        commonTest {
            if (providers.gradleProperty("desktopTests").isPresent) kotlin.srcDir("src/desktopTest/kotlin")
            if (swarmFixtureSocket.isPresent) {
                kotlin.srcDir("src/swarmTest/kotlin")
                kotlin.srcDir(generateSwarmFixture.map { swarmFixtureSources.get() })
            }
            if (fixtureProject.isPresent) {
                kotlin.srcDir("src/composeTest/kotlin")
                kotlin.srcDir(generateComposeFixture.map { fixtureSources.get() })
            }
            kotlin.srcDir(generateGuideSamples.map { guideSamplesDir.get() })
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        if (swarmFixtureSocket.isPresent) jvmTest { kotlin.srcDir("src/swarmJvmTest/kotlin") }
        jvmTest.dependencies {
            implementation(libs.logback)
        }
        jvmMain.dependencies { implementation("net.java.dev.jna:jna:5.14.0") }
    }

    //https://kotlinlang.org/docs/native-objc-interop.html#export-of-kdoc-comments-to-generated-objective-c-headers
    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget> {
        compilations["main"].compileTaskProvider.configure {
            compilerOptions {
                freeCompilerArgs.add("-Xexport-kdoc")
            }
        }
    }
}

tasks.withType<org.gradle.api.tasks.testing.AbstractTestTask>().configureEach {
    if (providers.gradleProperty("desktopTests").isPresent) {
        inputs.property("desktopEndpoint", providers.environmentVariable("DOCKER_HOST").orElse(""))
        inputs.property("desktopContainer", providers.environmentVariable("KMP_DESKTOP_CONTAINER").orElse(""))
    }
}

tasks.withType<KotlinCompilationTask<*>>().configureEach {
    dependsOn("openApiGenerate")
}

tasks.named("jsSourcesJar") {
    dependsOn("openApiGenerate")
}

tasks.named("dokkaGeneratePublicationHtml") {
    dependsOn("openApiGenerate", "compileTestKotlinJvm")
}

tasks.named("jvmSourcesJar") {
    dependsOn("openApiGenerate")
}

tasks.named("sourcesJar") {
    dependsOn("openApiGenerate")
}

tasks.named("linuxX64SourcesJar") {
    dependsOn("openApiGenerate")
}

listOf("macosArm64SourcesJar", "macosX64SourcesJar", "mingwX64SourcesJar").forEach { name ->
    tasks.named(name) { dependsOn("openApiGenerate") }
}

openApiGenerate {
    generatorName.set("kotlin")
    inputSpec.set(schemaFilePath)
    outputDir.set(generatedOpenApiDir)
    apiPackage.set("dev.limebeck.libs.docker.api")
    modelPackage.set("dev.limebeck.libs.docker.client.model")
    ignoreFileOverride.set("$rootDir/.openapi-generator-ignore")

    globalProperties.set(
        mapOf(
            "models" to "", // Generate models

            // DISABLE JUNK:
            "apis" to "false",   // Do not generate API
            "supportingFiles" to "false", // Do not generate supporting files (ApiClient etc.)
            "modelDocs" to "false", // Do not generate model docs (markdown)
            "apiDocs" to "false",   // Do not generate API docs (markdown)
            "modelTests" to "false", // Do not generate model tests
            "apiTests" to "false"    // Do not generate API tests
        )
    )

    typeMappings.set(mapOf(
        "object" to "JsonObject",
        "AnyType" to "JsonElement",
        "integer+uint64" to "kotlin.ULong",
        "integer+uint32" to "kotlin.UInt"
    ))

    importMappings.set(mapOf(
        "JsonObject" to "kotlinx.serialization.json.JsonObject",
        "JsonElement" to "kotlinx.serialization.json.JsonElement"
    ))

    configOptions.set(
        mapOf(
            // THIS PARAMETER ENABLES KTOR
            "library" to "multiplatform",
            "dateLibrary" to "kotlinx-datetime",
            "useCoroutines" to "true",

            // Optional: do not generate infrastructure classes if you want your own setup
            "omitGradlePluginVersions" to "true",
            "omitGradleWrapper" to "true",
            "enumPropertyNaming" to "UPPERCASE"
        )
    )
}

// Fix for @SerialName(value = "Ports") val ports: kotlin.collections.Map<kotlin.String, kotlin.collections.List<PortBinding>>? = null
tasks.named("openApiGenerate") {
    doLast {
        val genDir = generatedOpenApiDir.get().asFile

        fileTree(genDir).matching { include("**/*.kt") }.forEach { file ->
            val content = file.readText()

            if (content.contains("List<PortBinding>>")) {
                val fixedContent = content.replace(
                    "List<PortBinding>>",
                    "List<PortBinding>?>"
                )
                file.writeText(fixedContent)
                println("🩹 [PATCH] Fix Nullability in PortMap for file: ${file.name}")
            }
        }
    }
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    coordinates("dev.limebeck.libs", "docker-client", project.version.toString())

    pom {
        url.set("https://github.com/LimeBeck/kmp-docker-client")
        name.set("docker-client")
        description.set("Kotlin Multiplatform Client for Docker")
        developers {
            developer {
                id.set("LimeBeck")
                name.set("Anatoly Nechay-Gumen")
                email.set("mail@limebeck.dev")
            }
        }
        licenses {
            license {
                name.set("MIT license")
                url.set("https://github.com/LimeBeck/kmp-docker-client/blob/master/LICENSE")
                distribution.set("repo")
            }
        }
        scm {
            connection.set("scm:git:git://github.com/LimeBeck/kmp-docker-client.git")
            developerConnection.set("scm:git:ssh://github.com/LimeBeck/kmp-docker-client.git")
            url.set("https://github.com/LimeBeck/kmp-docker-client")
        }
    }
}

dokka {
    moduleName.set("Kotlin Multiplatform Client for Docker")

    dokkaPublications.html {
        suppressInheritedMembers.set(true)
        failOnWarning.set(true)
    }

    dokkaSourceSets.named("commonMain") {
        includes.from(usageGuide)
        samples.from(guideSamplesDir)
    }

    pluginsConfiguration.html {
        footerMessage.set("(c) LimeBeck.Dev")
    }
}

// Explicit opt-in: this task only targets the disposable daemon supplied by the harness.
val standardJvmTest = tasks.named<Test>("jvmTest") {
    exclude("**/DaemonRestartAcceptanceTest*")
}
tasks.register<Test>("daemonRestartTest") {
    group = "verification"
    description = "Verify recovery against the isolated daemon from scripts/with-isolated-docker.sh"
    dependsOn("jvmTestClasses")
    testClassesDirs = standardJvmTest.get().testClassesDirs
    classpath = standardJvmTest.get().classpath
    include("**/DaemonRestartAcceptanceTest*")
    outputs.upToDateWhen { false }
    doFirst {
        require(!System.getenv("RC_DOCKER_SOCKET").isNullOrBlank()) {
            "Run through scripts/with-isolated-docker.sh; never restart the host daemon"
        }
    }
}
