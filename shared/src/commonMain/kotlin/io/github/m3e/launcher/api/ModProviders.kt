package io.github.m3e.launcher.api

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.model.LoaderType
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class ContentKind(val modrinth: String, val curseForgeClass: Int, val folder: String, val labelKey: String) {
    MOD("mod", 6, "mods", "Mod"),
    MODPACK("modpack", 4471, "", "Modpack"),
    RESOURCEPACK("resourcepack", 12, "resourcepacks", "リソースパック"),
    SHADER("shader", 6552, "shaderpacks", "シェーダー"),
    DATAPACK("datapack", 6945, "datapacks", "データパック");

    val label: String get() = tr(labelKey)
}

data class ProjectHit(
    val provider: String,
    val id: String,
    val slug: String,
    val title: String,
    val description: String,
    val author: String,
    val iconUrl: String?,
    val downloads: Long,
    val pageUrl: String,
)

data class Dependency(val projectId: String, val versionId: String?, val required: Boolean, val incompatible: Boolean = false)

data class ProjectFile(
    val provider: String,
    val projectId: String,
    val versionId: String,
    val name: String,
    val fileName: String,
    /** null => author disallows third-party distribution; must be downloaded manually. */
    val url: String?,
    val sha1: String?,
    val gameVersions: List<String>,
    val loaders: List<String>,
    val dependencies: List<Dependency>,
    val manualUrl: String? = null,
    /** "release", "beta" or "alpha". */
    val channel: String = "release",
    /** Markdown/plain changelog when the provider includes it in version lists (Modrinth). */
    val changelog: String? = null,
    /** Modrinth server_side support: "required", "optional", "unsupported" or null. */
    val serverSide: String? = null,
)

/** Long description and pictures for the project detail page. */
data class ProjectDetails(
    val body: String,
    val gallery: List<String>,
    val categories: List<String> = emptyList(),
    val sourceUrl: String? = null,
    val issuesUrl: String? = null,
    val serverSide: String? = null,
)

/** Chooses which version to recommend and which ones count as test builds. */
object VersionPicker {
    private val preReleaseMc = Regex("""(-rc|-pre|-snapshot|snapshot|^\d{2}w\d{2}[a-z])""", RegexOption.IGNORE_CASE)

    /** Beta/alpha builds, and builds made for a Minecraft pre-release / release candidate / snapshot. */
    fun isTestBuild(f: ProjectFile): Boolean =
        f.channel != "release" || f.gameVersions.any { preReleaseMc.containsMatchIn(it) }

    /**
     * Newest stable build for exactly [mc] (lists from the APIs are newest first).
     * Falls back to the newest stable build, then to the newest build of any kind.
     */
    fun recommended(files: List<ProjectFile>, mc: String?): ProjectFile? =
        files.firstOrNull { !isTestBuild(it) && (mc == null || mc in it.gameVersions) }
            ?: files.firstOrNull { !isTestBuild(it) }
            ?: files.firstOrNull()
}

interface ModProvider {
    val id: String
    val available: Boolean
    suspend fun search(query: String, kind: ContentKind, mc: String?, loader: LoaderType?, offset: Int = 0): List<ProjectHit>
    suspend fun versions(projectId: String, mc: String?, loader: LoaderType?, kind: ContentKind = ContentKind.MOD): List<ProjectFile>
    suspend fun project(projectId: String): ProjectHit?
    suspend fun details(projectId: String): ProjectDetails? = null
    suspend fun changelog(file: ProjectFile): String? = file.changelog
}

// ---------------------------------------------------------------- Modrinth

class ModrinthApi(private val http: HttpClient) : ModProvider {
    override val id = "modrinth"
    override val available = true
    private val base = "https://api.modrinth.com/v2"

    @Serializable private data class SearchRes(val hits: List<Hit>)
    @Serializable private data class Hit(
        @SerialName("project_id") val projectId: String, val slug: String, val title: String,
        val description: String = "", val author: String = "", @SerialName("icon_url") val iconUrl: String? = null,
        val downloads: Long = 0, @SerialName("project_type") val projectType: String = "mod",
    )
    @Serializable private data class Project(
        val id: String, val slug: String, val title: String, val description: String = "",
        @SerialName("icon_url") val iconUrl: String? = null, val downloads: Long = 0,
        @SerialName("project_type") val projectType: String = "mod",
        val body: String = "", val gallery: List<Gallery> = emptyList(), val categories: List<String> = emptyList(),
        @SerialName("source_url") val sourceUrl: String? = null, @SerialName("issues_url") val issuesUrl: String? = null,
        @SerialName("server_side") val serverSide: String? = null,
    )
    @Serializable private data class Gallery(val url: String, val featured: Boolean = false)
    @Serializable data class Version(
        val id: String, @SerialName("project_id") val projectId: String, val name: String = "",
        @SerialName("version_number") val versionNumber: String = "",
        @SerialName("game_versions") val gameVersions: List<String> = emptyList(),
        val loaders: List<String> = emptyList(), val files: List<VFile> = emptyList(),
        val dependencies: List<Dep> = emptyList(),
        @SerialName("version_type") val versionType: String = "release",
        val changelog: String? = null,
    )
    @Serializable data class VFile(val url: String, val filename: String, val primary: Boolean = false, val hashes: Map<String, String> = emptyMap())
    @Serializable data class Dep(
        @SerialName("project_id") val projectId: String? = null, @SerialName("version_id") val versionId: String? = null,
        @SerialName("dependency_type") val type: String = "required",
    )

    override suspend fun search(query: String, kind: ContentKind, mc: String?, loader: LoaderType?, offset: Int): List<ProjectHit> {
        val facets = buildList {
            add("[\"project_type:${kind.modrinth}\"]")
            if (mc != null && kind != ContentKind.MODPACK) add("[\"versions:$mc\"]")
            if (loader?.modrinthId != null && (kind == ContentKind.MOD || kind == ContentKind.MODPACK)) add("[\"categories:${loader.modrinthId}\"]")
        }.joinToString(",", "[", "]")
        val res: SearchRes = http.get("$base/search") {
            parameter("query", query)
            parameter("facets", facets)
            parameter("index", if (query.isBlank()) "downloads" else "relevance")
            parameter("limit", 30)
            parameter("offset", offset)
        }.body()
        return res.hits.map {
            ProjectHit(id, it.projectId, it.slug, it.title, it.description, it.author, it.iconUrl, it.downloads,
                "https://modrinth.com/${it.projectType}/${it.slug}")
        }
    }

    override suspend fun project(projectId: String): ProjectHit? {
        val res = http.get("$base/project/$projectId")
        if (!res.status.isSuccess()) return null
        val p = res.body<Project>()
        return ProjectHit(id, p.id, p.slug, p.title, p.description, "", p.iconUrl, p.downloads, "https://modrinth.com/${p.projectType}/${p.slug}")
    }

    override suspend fun details(projectId: String): ProjectDetails? {
        val res = http.get("$base/project/$projectId")
        if (!res.status.isSuccess()) return null
        val p = res.body<Project>()
        return ProjectDetails(p.body, p.gallery.sortedByDescending { it.featured }.map { it.url }, p.categories, p.sourceUrl, p.issuesUrl, p.serverSide)
    }

    /** project id -> server_side value, for building server packs. */
    suspend fun serverSides(projectIds: List<String>): Map<String, String> {
        if (projectIds.isEmpty()) return emptyMap()
        val out = HashMap<String, String>()
        for (chunk in projectIds.chunked(100)) {
            val res = http.get("$base/projects") { parameter("ids", chunk.joinToString(",", "[", "]") { "\"$it\"" }) }
            if (res.status.isSuccess()) res.body<List<Project>>().forEach { p -> p.serverSide?.let { out[p.id] = it } }
        }
        return out
    }

    override suspend fun versions(projectId: String, mc: String?, loader: LoaderType?, kind: ContentKind): List<ProjectFile> {
        val list: List<Version> = http.get("$base/project/$projectId/version") {
            if (mc != null) parameter("game_versions", "[\"$mc\"]")
            if (loader?.modrinthId != null && kind == ContentKind.MOD) parameter("loaders", "[\"${loader.modrinthId}\"]")
        }.body()
        return list.mapNotNull { it.toFile() }
    }

    suspend fun version(versionId: String): ProjectFile? {
        val res = http.get("$base/version/$versionId")
        return if (res.status.isSuccess()) res.body<Version>().toFile() else null
    }

    /** sha1 -> matching version for installed files. */
    suspend fun identify(sha1s: List<String>): Map<String, ProjectFile> {
        if (sha1s.isEmpty()) return emptyMap()
        val res = http.post("$base/version_files") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("hashes", JsonArray(sha1s.map(::JsonPrimitive))); put("algorithm", "sha1") })
        }
        if (!res.status.isSuccess()) return emptyMap()
        return res.body<Map<String, Version>>().mapNotNull { (k, v) -> v.toFile()?.let { k to it } }.toMap()
    }

    /** sha1 -> latest compatible version. */
    suspend fun latestFor(sha1s: List<String>, mc: String, loader: LoaderType): Map<String, ProjectFile> {
        if (sha1s.isEmpty()) return emptyMap()
        val res = http.post("$base/version_files/update") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("hashes", JsonArray(sha1s.map(::JsonPrimitive)))
                put("algorithm", "sha1")
                put("game_versions", JsonArray(listOf(JsonPrimitive(mc))))
                loader.modrinthId?.let { put("loaders", JsonArray(listOf(JsonPrimitive(it)))) }
            })
        }
        if (!res.status.isSuccess()) return emptyMap()
        return res.body<Map<String, Version>>().mapNotNull { (k, v) -> v.toFile()?.let { k to it } }.toMap()
    }

    private fun Version.toFile(): ProjectFile? {
        val f = files.firstOrNull { it.primary } ?: files.firstOrNull() ?: return null
        return ProjectFile(
            provider = "modrinth", projectId = projectId, versionId = id,
            name = name.ifBlank { versionNumber }, fileName = f.filename, url = f.url, sha1 = f.hashes["sha1"],
            gameVersions = gameVersions, loaders = loaders,
            dependencies = dependencies.filter { it.projectId != null }.map {
                Dependency(it.projectId!!, it.versionId, it.type == "required", it.type == "incompatible")
            },
            channel = versionType,
            changelog = changelog,
        )
    }
}

// ---------------------------------------------------------------- CurseForge

class CurseForgeApi(private val http: HttpClient, private val apiKey: String) : ModProvider {
    override val id = "curseforge"
    override val available get() = apiKey.isNotBlank()
    private val base = "https://api.curseforge.com/v1"

    @Serializable private data class Wrap<T>(val data: T)
    @Serializable private data class CfMod(
        val id: Long, val slug: String = "", val name: String, val summary: String = "",
        val downloadCount: Double = 0.0, val authors: List<Author> = emptyList(), val logo: Logo? = null,
        val links: Links? = null,
    )
    @Serializable private data class Author(val name: String)
    @Serializable private data class Shot(val url: String)
    @Serializable private data class CfModFull(val screenshots: List<Shot> = emptyList(), val links: Links? = null)
    @Serializable private data class Logo(val thumbnailUrl: String? = null)
    @Serializable private data class Links(val websiteUrl: String? = null, val sourceUrl: String? = null, val issuesUrl: String? = null)
    @Serializable data class CfFile(
        val id: Long, val modId: Long, val displayName: String = "", val fileName: String,
        val downloadUrl: String? = null, val hashes: List<Hash> = emptyList(),
        val gameVersions: List<String> = emptyList(), val dependencies: List<CfDep> = emptyList(),
        /** 1 = release, 2 = beta, 3 = alpha */
        val releaseType: Int = 1,
    )
    @Serializable data class Hash(val value: String, val algo: Int)
    @Serializable data class CfDep(val modId: Long, val relationType: Int)

    private fun HttpRequestBuilder.auth() {
        if (apiKey.isBlank()) throw ApiException(tr("CurseForge API キーが未設定です。設定画面で入力してください"))
        header("x-api-key", apiKey)
    }

    override suspend fun search(query: String, kind: ContentKind, mc: String?, loader: LoaderType?, offset: Int): List<ProjectHit> {
        val res: Wrap<List<CfMod>> = http.get("$base/mods/search") {
            auth()
            parameter("gameId", 432)
            parameter("classId", kind.curseForgeClass)
            parameter("searchFilter", query)
            if (mc != null && kind != ContentKind.MODPACK) parameter("gameVersion", mc)
            if (loader != null && loader != LoaderType.VANILLA && kind == ContentKind.MOD) parameter("modLoaderType", loader.curseForgeId)
            parameter("sortField", if (query.isBlank()) 6 else 2)
            parameter("sortOrder", "desc")
            parameter("index", offset)
            parameter("pageSize", 30)
        }.body()
        return res.data.map { it.toHit() }
    }

    override suspend fun project(projectId: String): ProjectHit? {
        val res = http.get("$base/mods/$projectId") { auth() }
        return if (res.status.isSuccess()) res.body<Wrap<CfMod>>().data.toHit() else null
    }

    override suspend fun details(projectId: String): ProjectDetails? {
        val desc = http.get("$base/mods/$projectId/description") { auth() }
        if (!desc.status.isSuccess()) return null
        val html = desc.body<Wrap<String>>().data
        val mod = runCatching { http.get("$base/mods/$projectId") { auth() }.body<Wrap<CfModFull>>().data }.getOrNull()
        return ProjectDetails(htmlToText(html), mod?.screenshots?.map { it.url }.orEmpty(), sourceUrl = mod?.links?.sourceUrl, issuesUrl = mod?.links?.issuesUrl)
    }

    override suspend fun changelog(file: ProjectFile): String? {
        val res = http.get("$base/mods/${file.projectId}/files/${file.versionId}/changelog") { auth() }
        return if (res.status.isSuccess()) htmlToText(res.body<Wrap<String>>().data) else null
    }

    private fun CfMod.toHit() = ProjectHit(
        "curseforge", id.toString(), slug, name, summary, authors.firstOrNull()?.name.orEmpty(),
        logo?.thumbnailUrl, downloadCount.toLong(), links?.websiteUrl ?: "https://www.curseforge.com/minecraft/mc-mods/$slug",
    )

    override suspend fun versions(projectId: String, mc: String?, loader: LoaderType?, kind: ContentKind): List<ProjectFile> {
        val res: Wrap<List<CfFile>> = http.get("$base/mods/$projectId/files") {
            auth()
            if (mc != null) parameter("gameVersion", mc)
            if (loader != null && loader != LoaderType.VANILLA && kind == ContentKind.MOD) parameter("modLoaderType", loader.curseForgeId)
            parameter("pageSize", 50)
        }.body()
        val page = project(projectId)?.pageUrl
        return res.data.map { it.toFile(page) }
    }

    suspend fun file(modId: Long, fileId: Long): ProjectFile {
        val f = http.get("$base/mods/$modId/files/$fileId") { auth() }.body<Wrap<CfFile>>().data
        return f.toFile(project(modId.toString())?.pageUrl)
    }

    suspend fun files(fileIds: List<Long>): List<ProjectFile> {
        if (fileIds.isEmpty()) return emptyList()
        val res: Wrap<List<CfFile>> = http.post("$base/mods/files") {
            auth()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("fileIds", JsonArray(fileIds.map(::JsonPrimitive))) })
        }.body()
        return res.data.map { it.toFile("https://www.curseforge.com/projects/${it.modId}") }
    }

    /** CurseForge murmur2 fingerprint -> matching file. */
    suspend fun identify(fingerprints: List<Long>): Map<Long, ProjectFile> {
        if (fingerprints.isEmpty() || !available) return emptyMap()
        val res = http.post("$base/fingerprints/432") {
            auth()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("fingerprints", JsonArray(fingerprints.map(::JsonPrimitive))) })
        }
        if (!res.status.isSuccess()) return emptyMap()
        val obj = res.body<JsonObject>()
        val matches = (obj["data"] as? JsonObject)?.get("exactMatches") as? JsonArray ?: return emptyMap()
        val out = mutableMapOf<Long, ProjectFile>()
        for (m in matches) {
            m as JsonObject
            val file = io.github.m3e.launcher.model.AppJson.decodeFromJsonElement(CfFile.serializer(), m["file"]!!)
            val fp = ((m["file"] as JsonObject)["fileFingerprint"] as? JsonPrimitive)?.content?.toLongOrNull() ?: continue
            out[fp] = file.toFile(null)
        }
        return out
    }

    private fun CfFile.toFile(page: String?): ProjectFile {
        val loaders = gameVersions.map { it.lowercase() }.filter { it in setOf("forge", "fabric", "quilt", "neoforge") }
        return ProjectFile(
            provider = "curseforge", projectId = modId.toString(), versionId = id.toString(),
            name = displayName.ifBlank { fileName }, fileName = fileName, url = downloadUrl,
            sha1 = hashes.firstOrNull { it.algo == 1 }?.value,
            gameVersions = gameVersions.filter { it.firstOrNull()?.isDigit() == true }, loaders = loaders,
            dependencies = dependencies.filter { it.relationType == 3 || it.relationType == 5 }
                .map { Dependency(it.modId.toString(), null, it.relationType == 3, it.relationType == 5) },
            manualUrl = page?.let { "$it/files/$id" },
            channel = when (releaseType) { 2 -> "beta"; 3 -> "alpha"; else -> "release" },
        )
    }

    companion object {
        /** CurseForge's fingerprint: MurmurHash2 (seed 1) over the file with whitespace bytes removed. */
        fun fingerprint(bytes: ByteArray): Long {
            val filtered = ByteArray(bytes.size)
            var n = 0
            for (b in bytes) if (b != 9.toByte() && b != 10.toByte() && b != 13.toByte() && b != 32.toByte()) filtered[n++] = b
            return murmur2(filtered, n, 1).toLong() and 0xFFFFFFFFL
        }

        private fun murmur2(data: ByteArray, length: Int, seed: Int): Int {
            val m = 0x5bd1e995
            val r = 24
            var h = seed xor length
            var i = 0
            while (length - i >= 4) {
                var k = (data[i].toInt() and 0xff) or ((data[i + 1].toInt() and 0xff) shl 8) or
                    ((data[i + 2].toInt() and 0xff) shl 16) or ((data[i + 3].toInt() and 0xff) shl 24)
                k *= m; k = k xor (k ushr r); k *= m
                h *= m; h = h xor k
                i += 4
            }
            when (length - i) {
                3 -> { h = h xor ((data[i + 2].toInt() and 0xff) shl 16); h = h xor ((data[i + 1].toInt() and 0xff) shl 8); h = h xor (data[i].toInt() and 0xff); h *= m }
                2 -> { h = h xor ((data[i + 1].toInt() and 0xff) shl 8); h = h xor (data[i].toInt() and 0xff); h *= m }
                1 -> { h = h xor (data[i].toInt() and 0xff); h *= m }
            }
            h = h xor (h ushr 13); h *= m; h = h xor (h ushr 15)
            return h
        }
    }
}

/** Very small HTML to plain-text conversion for CurseForge descriptions and changelogs. */
fun htmlToText(html: String): String = html
    .replace(Regex("(?i)<br\\s*/?>|</p>|</li>|</h[1-6]>|</div>"), "\n")
    .replace(Regex("(?i)<li[^>]*>"), "• ")
    .replace(Regex("<[^>]+>"), "")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
    .lines().map { it.trim() }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
