package io.github.m3e.launcher.api

import io.github.m3e.launcher.model.AppJson
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json

const val USER_AGENT = "M3ELauncher/1.0.0"

fun HttpClientConfig<*>.launcherDefaults() {
    expectSuccess = false
    install(ContentNegotiation) { json(AppJson) }
    install(HttpTimeout) {
        connectTimeoutMillis = 20_000
        socketTimeoutMillis = 60_000
    }
    defaultRequest { headers.append(HttpHeaders.UserAgent, USER_AGENT) }
}

fun createHttpClient(): HttpClient = HttpClient { launcherDefaults() }

class ApiException(message: String, val code: Int = 0) : Exception(message)
