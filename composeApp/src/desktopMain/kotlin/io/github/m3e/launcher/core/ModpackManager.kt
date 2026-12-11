package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.api.ApiException
import io.github.m3e.launcher.api.CurseForgeApi
import io.github.m3e.launcher.api.ProjectFile
import io.github.m3e.launcher.model.AppJson
import io.github.m3e.launcher.model.InstalledContent
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** @param files paths (relative to the game dir) that came from the pack, to replace them on update. */
data class ModpackImport(val instance: Instance, val manual: List<ProjectFile>, val files: List<String> = emptyList())

/** Imports/exports Modrinth (.mrpack) and CurseForge (manifest.json zip) modpacks. */
class ModpackManager(
    private val storage: Storage,
    private val downloader: Downloader,
    private val curseForge: () -> CurseForgeApi,
) {
    /** @param into update this instance in place (pack update) instead of creating a new one. */
    suspend fun import(zip: File, nameOverride: String? = null, into: Instance? = null, onProgress: (Progress) -> Unit): ModpackImport = withContext(Dispatchers.IO) {
        ZipFile(zip).use { z ->
            when {
                z.getEntry("modrinth.index.json") != null -> importMrpack(z, nameOverride, into, onProgress)
                z.getEntry("manifest.json") != null -> importCurseForge(z, nameOverride, into, onProgress)
                else -> throw ApiException(tr("対応していない Modpack 形式です"))
            }
        }
    }

    private suspend fun importMrpack(z: ZipFile, nameOverride: String?, into: Instance?, onProgress: (Progress) -> Unit): ModpackImport {
        val index = AppJson.parseToJsonElement(z.getInputStream(z.getEntry("modrinth.index.json")).reader().readText()) as JsonObject
        val deps = index.obj("dependencies")!!
        val mc = deps.str("minecraft")!!
        val (loader, lv) = when {
            deps.str("fabric-loader") != null -> LoaderType.FABRIC to deps.str("fabric-loader")
            deps.str("quilt-loader") != null -> LoaderType.QUILT to deps.str("quilt-loader")
            deps.str("neoforge") != null -> LoaderType.NEOFORGE to deps.str("neoforge")
            deps.str("forge") != null -> LoaderType.FORGE to deps.str("forge")
            else -> LoaderType.VANILLA to null
        }
        val name = nameOverride ?: index.str("name") ?: "Modpack"
        val inst = into?.copy(mcVersion = mc, loader = loader, loaderVersion = lv, installedVersionId = null)?.also(storage::saveInstance)
            ?: newInstance(name, mc, loader, lv, "Modrinth Modpack")
        val gameDir = storage.gameDir(inst)
        val tasks = index.arr("files").orEmpty().mapNotNull { e ->
            e as JsonObject
            if (e.obj("env")?.str("client") == "unsupported") return@mapNotNull null
            val path = e.str("path")!!
            val target = File(gameDir, path).canonicalFile
            require(target.path.startsWith(gameDir.canonicalPath)) { tr("不正なパス: {0}", path) }
            DownloadTask(e.arr("downloads")!!.first().jsonPrimitive.content, target, e.obj("hashes")?.str("sha1"))
        }
        downloader.downloadAll(tr("Modpack のファイル"), tasks, onProgress = onProgress)
        val overrides = extractOverrides(z, listOf("overrides/", "client-overrides/"), gameDir, keepUserFiles = into != null)
        return ModpackImport(inst, emptyList(), tasks.map { it.target.relativeTo(gameDir.canonicalFile).invariantSeparatorsPath } + overrides)
    }

    private suspend fun importCurseForge(z: ZipFile, nameOverride: String?, into: Instance?, onProgress: (Progress) -> Unit): ModpackImport {
        val manifest = AppJson.parseToJsonElement(z.getInputStream(z.getEntry("manifest.json")).reader().readText()) as JsonObject
        val mcObj = manifest.obj("minecraft")!!
        val mc = mcObj.str("version")!!
        val primary = (mcObj.arr("modLoaders").orEmpty().firstOrNull { ((it as JsonObject)["primary"] as? JsonPrimitive)?.content == "true" }
            ?: mcObj.arr("modLoaders").orEmpty().firstOrNull()) as JsonObject?
        val (loader, lv) = parseCfLoader(primary?.str("id"), mc)
        val inst = into?.copy(mcVersion = mc, loader = loader, loaderVersion = lv, installedVersionId = null)?.also(storage::saveInstance)
            ?: newInstance(nameOverride ?: manifest.str("name") ?: "Modpack", mc, loader, lv, "CurseForge Modpack")
        val gameDir = storage.gameDir(inst)

        val cf = curseForge()
        val ids = manifest.arr("files").orEmpty().map { (it as JsonObject)["fileID"]!!.jsonPrimitive.long }
        val manual = mutableListOf<ProjectFile>()
        val packFiles = mutableListOf<String>()
        if (ids.isNotEmpty()) {
            if (!cf.available) throw ApiException(tr("CurseForge の Modpack には API キーが必要です"))
            val files = cf.files(ids)
            val idx = mutableMapOf<String, InstalledContent>()
            val tasks = files.mapNotNull { f ->
                val folder = when {
                    f.fileName.endsWith(".zip") && f.loaders.isEmpty() -> "resourcepacks"
                    else -> "mods"
                }
                if (f.url == null) { manual += f; null }
                else {
                    idx["$folder/${f.fileName}"] = InstalledContent(f.fileName, "curseforge", f.projectId, f.versionId, f.fileName, f.name, f.sha1, folder)
                    DownloadTask(f.url!!, File(gameDir, "$folder/${f.fileName}"), f.sha1)
                }
            }
            downloader.downloadAll(tr("Modpack のファイル"), tasks, onProgress = onProgress)
            val indexFile = File(storage.instanceDir(inst.id), "content.json")
            val ser = MapSerializer(String.serializer(), InstalledContent.serializer())
            val old = if (into != null) runCatching { AppJson.decodeFromString(ser, indexFile.readText()) }.getOrDefault(emptyMap()) else emptyMap()
            indexFile.writeText(AppJson.encodeToString(ser, old + idx))
            packFiles += idx.keys + manual.map { "mods/${it.fileName}" }
        }
        packFiles += extractOverrides(z, listOf((manifest.str("overrides") ?: "overrides") + "/"), gameDir, keepUserFiles = into != null)
        return ModpackImport(inst, manual, packFiles)
    }

    /** Exports an instance as a Modrinth .mrpack (files known to Modrinth are referenced, others go into overrides). */
    suspend fun exportMrpack(inst: Instance, index: Map<String, InstalledContent>, modrinthUrls: Map<String, String>, out: File) = withContext(Dispatchers.IO) {
        val gameDir = storage.gameDir(inst)
        val referenced = mutableSetOf<String>()
        val files = buildJsonArray {
            for (path in index.keys) {
                val url = modrinthUrls[path] ?: continue
                val f = File(gameDir, path); if (!f.isFile) continue
                referenced += path
                add(buildJsonObject {
                    put("path", path)
                    putJsonObject("hashes") { put("sha1", f.sha1()); put("sha512", f.sha512()) }
                    putJsonObject("env") { put("client", "required"); put("server", "required") }
                    put("downloads", JsonArray(listOf(JsonPrimitive(url))))
                    put("fileSize", f.length())
                })
            }
        }
        val json = buildJsonObject {
            put("formatVersion", 1); put("game", "minecraft"); put("versionId", "1.0.0"); put("name", inst.name)
            put("files", files)
            putJsonObject("dependencies") {
                put("minecraft", inst.mcVersion)
                val key = when (inst.loader) {
                    LoaderType.FABRIC -> "fabric-loader"; LoaderType.QUILT -> "quilt-loader"
                    LoaderType.FORGE -> "forge"; LoaderType.NEOFORGE -> "neoforge"; LoaderType.VANILLA -> null
                }
                if (key != null && inst.loaderVersion != null) put(key, inst.loaderVersion)
            }
        }
        ZipOutputStream(out.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("modrinth.index.json")); zos.write(AppJson.encodeToString(JsonObject.serializer(), json).toByteArray()); zos.closeEntry()
            for (sub in listOf("mods", "config", "resourcepacks", "shaderpacks", "options.txt", "kubejs", "defaultconfigs")) {
                val root = File(gameDir, sub)
                root.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = f.relativeTo(gameDir).invariantSeparatorsPath
                    if (rel in referenced) return@forEach
                    zos.putNextEntry(ZipEntry("overrides/$rel")); f.inputStream().use { it.copyTo(zos) }; zos.closeEntry()
                }
            }
        }
    }

    /**
     * Extracts overrides; returns the written paths. On a pack update ([keepUserFiles]) existing files outside
     * mods/ (configs the player changed, options.txt) are kept.
     */
    private fun extractOverrides(z: ZipFile, prefixes: List<String>, gameDir: File, keepUserFiles: Boolean = false): List<String> {
        val written = mutableListOf<String>()
        for (e in z.entries()) {
            val prefix = prefixes.firstOrNull { e.name.startsWith(it) } ?: continue
            if (e.isDirectory) continue
            val rel = e.name.removePrefix(prefix)
            val target = File(gameDir, rel).canonicalFile
            if (!target.path.startsWith(gameDir.canonicalPath)) continue // zip-slip guard
            written += rel
            if (keepUserFiles && target.exists() && !rel.startsWith("mods/")) continue
            target.parentFile.mkdirs()
            z.getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        return written
    }

    /** Deletes the files the previous pack version installed (user-added mods stay). */
    fun removePackFiles(inst: Instance, files: List<String>) {
        val gameDir = storage.gameDir(inst)
        for (rel in files) {
            if (!(rel.startsWith("mods/") || rel.startsWith("resourcepacks/") || rel.startsWith("shaderpacks/"))) continue
            val f = File(gameDir, rel).canonicalFile
            if (f.path.startsWith(gameDir.canonicalPath)) { f.delete(); File(f.path + ".disabled").delete() }
        }
    }

    /** CurseForge-format export: CurseForge mods are referenced in manifest.json, everything else goes into overrides. */
    suspend fun exportCurseForge(inst: Instance, index: Map<String, InstalledContent>, out: File) = withContext(Dispatchers.IO) {
        val gameDir = storage.gameDir(inst)
        val cfEntries = index.filter { (path, m) -> m.provider == "curseforge" && File(gameDir, path).isFile }
        val loaderId = when (inst.loader) {
            LoaderType.FABRIC -> "fabric-${inst.loaderVersion}"; LoaderType.QUILT -> "quilt-${inst.loaderVersion}"
            LoaderType.FORGE -> "forge-${inst.loaderVersion}"; LoaderType.NEOFORGE -> "neoforge-${inst.loaderVersion}"; LoaderType.VANILLA -> null
        }
        val manifest = buildJsonObject {
            putJsonObject("minecraft") {
                put("version", inst.mcVersion)
                put("modLoaders", buildJsonArray { if (loaderId != null) add(buildJsonObject { put("id", loaderId); put("primary", true) }) })
            }
            put("manifestType", "minecraftModpack"); put("manifestVersion", 1)
            put("name", inst.name); put("version", "1.0.0"); put("author", ""); put("overrides", "overrides")
            put("files", buildJsonArray {
                cfEntries.values.forEach { m -> add(buildJsonObject { put("projectID", m.projectId.toLong()); put("fileID", m.versionId.toLong()); put("required", true) }) }
            })
        }
        ZipOutputStream(out.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json")); zos.write(AppJson.encodeToString(JsonObject.serializer(), manifest).toByteArray()); zos.closeEntry()
            writeOverrides(zos, gameDir, cfEntries.keys, "overrides/")
        }
    }

    /**
     * Server pack: server-side mods (client-only mods from Modrinth's server_side=unsupported are left out),
     * configs and a short README on how to start it.
     */
    suspend fun exportServerPack(inst: Instance, index: Map<String, InstalledContent>, clientOnly: Set<String>, out: File) = withContext(Dispatchers.IO) {
        val gameDir = storage.gameDir(inst)
        ZipOutputStream(out.outputStream()).use { zos ->
            File(gameDir, "mods").listFiles { f -> f.name.endsWith(".jar") }.orEmpty().forEach { f ->
                val meta = index["mods/${f.name}"]
                if (meta != null && meta.projectId in clientOnly) return@forEach
                zos.putNextEntry(ZipEntry("mods/${f.name}")); f.inputStream().use { it.copyTo(zos) }; zos.closeEntry()
            }
            for (sub in listOf("config", "defaultconfigs", "kubejs")) {
                File(gameDir, sub).walkTopDown().filter { it.isFile }.forEach { f ->
                    zos.putNextEntry(ZipEntry(f.relativeTo(gameDir).invariantSeparatorsPath)); f.inputStream().use { it.copyTo(zos) }; zos.closeEntry()
                }
            }
            zos.putNextEntry(ZipEntry("README.txt"))
            zos.write(("${inst.name} server pack\nMinecraft ${inst.mcVersion}, ${inst.loader.displayName} ${inst.loaderVersion.orEmpty()}\n\n" +
                "Install the ${inst.loader.displayName} server for this version, copy these folders next to it and start it.\n" +
                "M3E Launcher can also run it for you: instance > Server.\n").toByteArray())
            zos.closeEntry()
        }
    }

    private fun writeOverrides(zos: ZipOutputStream, gameDir: File, referenced: Set<String>, prefix: String) {
        for (sub in listOf("mods", "config", "resourcepacks", "shaderpacks", "options.txt", "kubejs", "defaultconfigs")) {
            File(gameDir, sub).walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(gameDir).invariantSeparatorsPath
                if (rel in referenced) return@forEach
                zos.putNextEntry(ZipEntry(prefix + rel)); f.inputStream().use { it.copyTo(zos) }; zos.closeEntry()
            }
        }
    }

    private fun newInstance(name: String, mc: String, loader: LoaderType, lv: String?, from: String): Instance {
        val inst = Instance(storage.newInstanceId(name), name, mc, loader, lv, createdAt = System.currentTimeMillis(), importedFrom = from)
        storage.saveInstance(inst)
        return inst
    }

    companion object {
        /** "forge-47.2.0", "neoforge-21.1.77", "fabric-0.15.11", "quilt-0.26.0" */
        fun parseCfLoader(id: String?, mc: String): Pair<LoaderType, String?> {
            if (id == null) return LoaderType.VANILLA to null
            val v = id.substringAfter('-')
            return when {
                id.startsWith("neoforge") -> LoaderType.NEOFORGE to v.removePrefix("$mc-")
                id.startsWith("forge") -> LoaderType.FORGE to v
                id.startsWith("fabric") -> LoaderType.FABRIC to v
                id.startsWith("quilt") -> LoaderType.QUILT to v
                else -> LoaderType.VANILLA to null
            }
        }
    }
}

fun File.sha512(): String = inputStream().use { input ->
    val md = java.security.MessageDigest.getInstance("SHA-512")
    val buf = ByteArray(64 * 1024)
    while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    md.digest().joinToString("") { "%02x".format(it) }
}
