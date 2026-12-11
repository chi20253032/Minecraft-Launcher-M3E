package io.github.m3e.launcher.api

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.model.LoaderType
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Version lists and profile JSONs for the mod loaders. */
class LoaderMeta(private val http: HttpClient) {

    suspend fun loaderVersions(loader: LoaderType, mc: String): List<String> = when (loader) {
        LoaderType.VANILLA -> emptyList()
        LoaderType.FABRIC -> metaVersions("https://meta.fabricmc.net/v2/versions/loader/$mc")
        LoaderType.QUILT -> metaVersions("https://meta.quiltmc.org/v3/versions/loader/$mc")
        LoaderType.FORGE -> mavenVersions("https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml")
            .filter { it.startsWith("$mc-") }.map { it.removePrefix("$mc-") }.reversed()
        LoaderType.NEOFORGE -> mavenVersions("https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml")
            .filter { neoForgeMcVersion(it) == mc }.reversed()
    }

    private suspend fun metaVersions(url: String): List<String> {
        val res = http.get(url)
        if (!res.status.isSuccess()) return emptyList()
        return res.body<JsonArray>().map { it.jsonObject["loader"]!!.jsonObject["version"]!!.jsonPrimitive.content }
    }

    private suspend fun mavenVersions(url: String): List<String> {
        val res = http.get(url)
        if (!res.status.isSuccess()) throw ApiException(tr("Maven メタデータの取得に失敗しました: {0}", url))
        return Regex("<version>([^<]+)</version>").findAll(res.bodyAsText()).map { it.groupValues[1] }.toList()
    }

    /** Fabric/Quilt provide a launcher profile that inherits from the vanilla version. */
    suspend fun profileJson(loader: LoaderType, mc: String, version: String): JsonObject {
        val url = when (loader) {
            LoaderType.FABRIC -> "https://meta.fabricmc.net/v2/versions/loader/$mc/$version/profile/json"
            LoaderType.QUILT -> "https://meta.quiltmc.org/v3/versions/loader/$mc/$version/profile/json"
            else -> error("profileJson is only for Fabric/Quilt")
        }
        val res = http.get(url)
        if (!res.status.isSuccess()) throw ApiException(tr("{0} のプロファイル取得に失敗しました", loader.displayName))
        return res.body()
    }

    fun installerUrl(loader: LoaderType, mc: String, version: String): String = when (loader) {
        LoaderType.FORGE -> "https://maven.minecraftforge.net/net/minecraftforge/forge/$mc-$version/forge-$mc-$version-installer.jar"
        LoaderType.NEOFORGE -> "https://maven.neoforged.net/releases/net/neoforged/neoforge/$version/neoforge-$version-installer.jar"
        else -> error("installerUrl is only for Forge/NeoForge")
    }

    companion object {
        /** NeoForge "21.1.77" -> "1.21.1", "21.0.10" -> "1.21". */
        fun neoForgeMcVersion(v: String): String? {
            val p = v.split('.')
            if (p.size < 2 || p[0].toIntOrNull() == null) return null
            return if (p[1] == "0") "1.${p[0]}" else "1.${p[0]}.${p[1]}"
        }
    }
}
