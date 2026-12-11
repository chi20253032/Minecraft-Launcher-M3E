package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.api.ApiException
import io.github.m3e.launcher.api.LoaderMeta
import io.github.m3e.launcher.api.MojangApi
import io.github.m3e.launcher.model.AppJson
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.zip.ZipFile

data class ResolvedVersion(
    val id: String,
    val json: JsonObject,
    val clientJar: File,
    val classpath: List<File>,
    val nativesDir: File,
    val assetIndex: String,
    val gameAssetsDir: File,
    val java: File,
    val loggingArg: String?,
)

/** Installs vanilla Minecraft and mod loaders from their official sources. */
class GameInstaller(
    private val storage: Storage,
    private val mojang: MojangApi,
    private val loaders: LoaderMeta,
    private val downloader: Downloader,
    private val java: JavaManager,
) {
    /** Ensures everything for [inst] is present. Returns the (possibly updated) instance and resolved version. */
    /**
     * @param repair re-verify every file by SHA-1 and re-download broken ones. Otherwise files are
     *   hash-checked only on the first launch of a version and size-checked afterwards.
     */
    suspend fun install(inst: Instance, repair: Boolean = false, onProgress: (Progress) -> Unit): Pair<Instance, ResolvedVersion> = withContext(Dispatchers.IO) {
        onProgress(Progress(tr("バージョン情報を取得中")))
        ensureVanillaJson(inst.mcVersion)

        val versionId = when (inst.loader) {
            LoaderType.VANILLA -> inst.mcVersion
            LoaderType.FABRIC, LoaderType.QUILT -> installProfileLoader(inst)
            LoaderType.FORGE, LoaderType.NEOFORGE -> installForgeLike(inst, onProgress)
        }
        val updated = inst.copy(installedVersionId = versionId)
        if (repair) File(storage.versions, "$versionId/.verified").delete()
        updated to resolve(versionId, onProgress)
    }

    /** Vanilla server jar URL + SHA-1 and the Java runtime component for [mc]. */
    suspend fun serverInfo(mc: String): Triple<String, String?, String> {
        val json = AppJson.parseToJsonElement(ensureVanillaJson(mc).readText()) as JsonObject
        val server = json.obj("downloads")?.obj("server") ?: throw ApiException(tr("{0} にはサーバーがありません", mc))
        return Triple(server.str("url")!!, server.str("sha1"), javaComponent(json))
    }

    private suspend fun ensureVanillaJson(mc: String): File {
        val f = File(storage.versions, "$mc/$mc.json")
        if (f.isFile) return f
        val entry = mojang.manifest().versions.firstOrNull { it.id == mc } ?: mojang.manifest(force = true).versions.firstOrNull { it.id == mc }
            ?: throw ApiException(tr("バージョン {0} が見つかりません", mc))
        downloader.download(DownloadTask(entry.url, f, entry.sha1.ifBlank { null }))
        return f
    }

    private suspend fun installProfileLoader(inst: Instance): String {
        // Reuse the installed profile so launching works offline.
        inst.installedVersionId?.let { id -> if (inst.loaderVersion != null && File(storage.versions, "$id/$id.json").isFile) return id }
        val version = inst.loaderVersion ?: loaders.loaderVersions(inst.loader, inst.mcVersion).firstOrNull()
            ?: throw ApiException(tr("{0} は {1} に対応していません", inst.loader.displayName, inst.mcVersion))
        val profile = loaders.profileJson(inst.loader, inst.mcVersion, version)
        val id = profile.str("id")!!
        val f = File(storage.versions, "$id/$id.json")
        f.parentFile.mkdirs()
        f.writeText(AppJson.encodeToString(JsonObject.serializer(), profile))
        return id
    }

    /** Runs the official Forge/NeoForge installer headlessly against our launcher directory. */
    private suspend fun installForgeLike(inst: Instance, onProgress: (Progress) -> Unit): String {
        inst.installedVersionId?.let { if (File(storage.versions, "$it/$it.json").isFile) return it }
        val version = inst.loaderVersion ?: loaders.loaderVersions(inst.loader, inst.mcVersion).firstOrNull()
            ?: throw ApiException(tr("{0} は {1} に対応していません", inst.loader.displayName, inst.mcVersion))

        // Installer needs the vanilla client and a launcher_profiles.json in the target directory.
        resolve(inst.mcVersion, onProgress)
        val profiles = File(storage.root, "launcher_profiles.json")
        if (!profiles.exists()) profiles.writeText("""{"profiles":{},"selectedProfile":"","clientToken":"","authenticationDatabase":{}}""")

        val installer = File(storage.cache, "installers/${inst.loader.name.lowercase()}-${inst.mcVersion}-$version-installer.jar")
        onProgress(Progress(tr("{0} インストーラを取得中", inst.loader.displayName)))
        downloader.download(DownloadTask(loaders.installerUrl(inst.loader, inst.mcVersion, version), installer))

        val vanillaJson = AppJson.parseToJsonElement(File(storage.versions, "${inst.mcVersion}/${inst.mcVersion}.json").readText()) as JsonObject
        val javaExe = java.ensureRuntime(javaComponent(vanillaJson), onProgress).let { exe ->
            File(exe.parentFile, if (Platform.os == Os.WINDOWS) "java.exe" else "java").takeIf { it.isFile } ?: exe
        }
        val before = storage.versions.list().orEmpty().toSet()
        onProgress(Progress(tr("{0} をインストール中 (数分かかります)", inst.loader.displayName)))
        val proc = ProcessBuilder(javaExe.path, "-jar", installer.path, "--installClient", storage.root.path)
            .directory(storage.cache).redirectErrorStream(true).start()
        val log = proc.inputStream.bufferedReader().readText()
        val code = proc.waitFor()
        File(storage.cache, "installers/last-install.log").writeText(log)
        if (code != 0) throw ApiException(tr("{0} のインストールに失敗しました (exit {1})。cache/installers/last-install.log を確認してください", inst.loader.displayName, code))

        val created = storage.versions.list().orEmpty().toSet() - before
        val candidates = created.ifEmpty { storage.versions.list().orEmpty().toSet() }
        return candidates.firstOrNull { it.contains(version) && File(storage.versions, "$it/$it.json").isFile }
            ?: throw ApiException(tr("インストールされたバージョンが見つかりません"))
    }

    /** Loads the full (merged) version JSON and downloads client, libraries, natives, assets and Java. */
    suspend fun resolve(versionId: String, onProgress: (Progress) -> Unit): ResolvedVersion {
        val json = loadMerged(versionId)
        val verifiedMarker = File(storage.versions, "$versionId/.verified")
        val fullCheck = !verifiedMarker.isFile
        val jarId = json.str("jar") ?: versionId
        val clientJar = File(storage.versions, "$jarId/$jarId.jar")
        val client = json.obj("downloads")?.obj("client")
        val tasks = mutableListOf<DownloadTask>()
        if (client != null) tasks += DownloadTask(client.str("url")!!, clientJar, client.str("sha1"))

        val libs = resolveLibraries(json, storage.libraries)
        tasks += libs.mapNotNull { it.task }

        // Logging config (also patches log4j for old versions)
        val logging = json.obj("logging")?.obj("client")
        var loggingArg: String? = null
        logging?.obj("file")?.let { f ->
            val target = File(storage.assets, "log_configs/${f.str("id")}")
            tasks += DownloadTask(f.str("url")!!, target, f.str("sha1"))
            loggingArg = logging.str("argument")?.replace("\${path}", target.path)
        }
        downloader.downloadAll(tr("ライブラリ"), tasks, fullCheck, onProgress)

        val (assetId, gameAssets) = installAssets(json, fullCheck, onProgress)
        val nativesDir = File(storage.versions, "$versionId/natives")
        extractNatives(libs.filter { it.isNative }, nativesDir)

        val javaExe = java.ensureRuntime(javaComponent(json), onProgress)
        if (fullCheck) verifiedMarker.writeText(System.currentTimeMillis().toString())
        val seen = HashSet<String>()
        val classpath = libs.filter { it.onClasspath }
            .filter { it.file.isFile && seen.add(it.file.absolutePath) }
            .map { it.file } + clientJar
        return ResolvedVersion(versionId, json, clientJar, classpath, nativesDir, assetId, gameAssets, javaExe, loggingArg)
    }

    fun javaComponent(json: JsonObject): String = json.obj("javaVersion")?.str("component") ?: "jre-legacy"

    private fun loadMerged(id: String, depth: Int = 0): JsonObject {
        val f = File(storage.versions, "$id/$id.json")
        if (!f.isFile) throw ApiException(tr("バージョン JSON がありません: {0}", id))
        val json = AppJson.parseToJsonElement(f.readText()) as JsonObject
        val parent = json.str("inheritsFrom") ?: return json
        require(depth < 5) { tr("inheritsFrom が深すぎます") }
        return mergeVersionJson(loadMerged(parent, depth + 1), json)
    }

    private suspend fun installAssets(json: JsonObject, fullCheck: Boolean, onProgress: (Progress) -> Unit): Pair<String, File> {
        val idx = json.obj("assetIndex") ?: return "legacy" to storage.assets
        val id = idx.str("id")!!
        val indexFile = File(storage.assets, "indexes/$id.json")
        downloader.download(DownloadTask(idx.str("url")!!, indexFile, idx.str("sha1")))
        val index = AppJson.parseToJsonElement(indexFile.readText()) as JsonObject
        val objects = index.obj("objects")!!
        val tasks = objects.map { (_, v) ->
            v as JsonObject
            val hash = v.str("hash")!!
            DownloadTask("https://resources.download.minecraft.net/${hash.take(2)}/$hash", File(storage.assets, "objects/${hash.take(2)}/$hash"),
                hash, v["size"]!!.jsonPrimitive.int.toLong())
        }
        downloader.downloadAll(tr("アセット"), tasks, fullCheck, onProgress)

        val virtual = (index["virtual"] as? JsonPrimitive)?.content == "true" || (index["map_to_resources"] as? JsonPrimitive)?.content == "true"
        if (!virtual) return id to storage.assets
        val vdir = File(storage.assets, "virtual/$id")
        for ((path, v) in objects) {
            val hash = (v as JsonObject).str("hash")!!
            val dst = File(vdir, path)
            if (!dst.isFile) File(storage.assets, "objects/${hash.take(2)}/$hash").copyTo(dst, overwrite = true)
        }
        return id to vdir
    }

    private fun extractNatives(natives: List<LibraryFile>, dir: File) {
        dir.mkdirs()
        for (lib in natives) {
            if (!lib.file.isFile) continue
            ZipFile(lib.file).use { zip ->
                for (e in zip.entries()) {
                    if (e.isDirectory || e.name.startsWith("META-INF") || lib.extractExclude.any { e.name.startsWith(it) }) continue
                    val name = e.name.substringAfterLast('/')
                    if (!(name.endsWith(".so") || name.endsWith(".dll") || name.endsWith(".dylib") || name.endsWith(".jnilib"))) continue
                    val out = File(dir, name)
                    if (out.isFile && out.length() == e.size) continue
                    zip.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
                }
            }
        }
    }
}
