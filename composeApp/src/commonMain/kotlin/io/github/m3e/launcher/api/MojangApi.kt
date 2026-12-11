package io.github.m3e.launcher.api

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class VersionManifest(val latest: Latest, val versions: List<Entry>) {
    @Serializable data class Latest(val release: String, val snapshot: String)
    @Serializable data class Entry(val id: String, val type: String, val url: String, val releaseTime: String = "", val sha1: String = "")
}

class MojangApi(private val http: HttpClient) {
    private var cached: VersionManifest? = null

    suspend fun manifest(force: Boolean = false): VersionManifest {
        if (!force) cached?.let { return it }
        return http.get("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json").body<VersionManifest>().also { cached = it }
    }

    suspend fun versionJson(url: String): JsonObject = http.get(url).body()

    suspend fun javaRuntimeIndex(): JsonObject =
        http.get("https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json").body()
}
