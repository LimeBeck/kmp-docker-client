package dev.limebeck.libs.docker.client.api

import dev.limebeck.libs.docker.client.DockerClient
import dev.limebeck.libs.docker.client.model.ErrorResponse
import dev.limebeck.libs.docker.client.model.Result
import dev.limebeck.libs.docker.client.model.asSuccess
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.prepareGet
import io.ktor.utils.io.ByteReadChannel

// HttpStatement.body hands ownership of the streaming channel to the caller.
// execute { ... } would close it on return, while client.get saves the entire tar.
internal suspend fun DockerClient.archive(
    path: String,
    configure: HttpRequestBuilder.() -> Unit = {},
): Result<ByteReadChannel, ErrorResponse> = try {
    client.prepareGet(apiPath(path)) {
        applyStreamConfig()
        expectSuccess = true
        configure()
    }.body<ByteReadChannel>().asSuccess()
} catch (error: ResponseException) {
    error.response.errorResult()
}
