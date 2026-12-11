package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.api.ApiException
import io.github.m3e.launcher.api.ContentKind
import io.github.m3e.launcher.api.CurseForgeApi
import io.github.m3e.launcher.api.ModProvider
import io.github.m3e.launcher.api.ModrinthApi
import io.github.m3e.launcher.api.ProjectFile
import io.github.m3e.launcher.model.AppJson
import io.github.m3e.launcher.model.InstalledContent
import io.github.m3e.launcher.model.Instance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

data class LocalContent(
    val file: File,
    val folder: String,
    val enabled: Boolean,
    val meta: InstalledContent?,
) {
    val displayName get() = meta?.title ?: file.name.removeSuffix(".disabled")
    val baseName get() = file.name.removeSuffix(".disabled")
}

data class InstallResult(val installed: List<ProjectFile>, val manual: List<ProjectFile>, val warnings: List<String>)

data class UpdateInfo(val content: LocalContent, val latest: ProjectFile)

class ModManager(
    private val storage: Storage,
    private val downloader: Downloader,
    val modrinth: ModrinthApi,
    private val curseForge: () -> CurseForgeApi,
) {
    fun provider(id: String): ModProvider = if (id == "curseforge") curseForge() else modrinth

    private fun indexFile(inst: Instance) = File(storage.instanceDir(inst.id), "content.json")
    private val indexSer = MapSerializer(String.serializer(), InstalledContent.serializer())

    fun index(inst: Instance): MutableMap<String, InstalledContent> =
        indexFile(inst).takeIf { it.isFile }?.let { runCatching { AppJson.decodeFromString(indexSer, it.readText()).toMutableMap() }.getOrNull() }
            ?: mutableMapOf()

    private fun saveIndex(inst: Instance, map: Map<String, InstalledContent>) =
        indexFile(inst).writeText(AppJson.encodeToString(indexSer, map))

    fun list(inst: Instance, kind: ContentKind): List<LocalContent> {
        val dir = File(storage.gameDir(inst), kind.folder)
        val idx = index(inst)
        return dir.listFiles().orEmpty().filter { it.isFile && !it.name.startsWith(".") }
            .map { f -> val base = f.name.removeSuffix(".disabled"); LocalContent(f, kind.folder, !f.name.endsWith(".disabled"), idx["${kind.folder}/$base"]) }
            .sortedBy { it.displayName.lowercase() }
    }

    /** Installs a file plus all of its required dependencies (resolved for the instance's version and loader). */
    suspend fun install(inst: Instance, file: ProjectFile, kind: ContentKind, title: String): InstallResult = withContext(Dispatchers.IO) {
        val installed = mutableListOf<ProjectFile>()
        val manual = mutableListOf<ProjectFile>()
        val warnings = mutableListOf<String>()
        val idx = index(inst)
        val presentProjects = idx.values.map { it.provider to it.projectId }.toMutableSet()
        val queue = ArrayDeque(listOf(file to title))
        while (queue.isNotEmpty()) {
            val (f, t) = queue.removeFirst()
            if ((f.provider to f.projectId) in presentProjects && f !== file) continue
            presentProjects += f.provider to f.projectId
            for (dep in f.dependencies) {
                if (dep.incompatible) {
                    if (idx.values.any { it.projectId == dep.projectId }) warnings += tr("{0} は導入済みの Mod ({1}) と互換性がありません", t, dep.projectId)
                    continue
                }
                if (!dep.required || (f.provider to dep.projectId) in presentProjects) continue
                val p = provider(f.provider)
                val depFile = (if (dep.versionId != null && p is ModrinthApi) p.version(dep.versionId) else null)
                    ?: p.versions(dep.projectId, inst.mcVersion, inst.loader, ContentKind.MOD).firstOrNull()
                val depTitle = p.project(dep.projectId)?.title ?: dep.projectId
                if (depFile == null) warnings += tr("{0} の前提 Mod「{1}」に対応するバージョンが見つかりません", t, depTitle)
                else queue += depFile to depTitle
            }
            if (f.url == null) { manual += f; continue }
            val folder = if (f === file) kind.folder else ContentKind.MOD.folder
            // remove older versions of the same project
            idx.entries.filter { it.value.provider == f.provider && it.value.projectId == f.projectId }.forEach { e ->
                File(storage.gameDir(inst), e.key).delete(); File(storage.gameDir(inst), e.key + ".disabled").delete(); idx.remove(e.key)
            }
            val target = File(storage.gameDir(inst), "$folder/${f.fileName}")
            downloader.download(DownloadTask(f.url, target, f.sha1))
            idx["$folder/${f.fileName}"] = InstalledContent(f.fileName, f.provider, f.projectId, f.versionId, t, f.name, f.sha1, folder)
            installed += f
        }
        saveIndex(inst, idx)
        InstallResult(installed, manual, warnings)
    }

    fun setEnabled(inst: Instance, c: LocalContent, enabled: Boolean) {
        val target = File(c.file.parentFile, if (enabled) c.baseName else c.baseName + ".disabled")
        c.file.renameTo(target)
    }

    fun delete(inst: Instance, c: LocalContent) {
        c.file.delete()
        val idx = index(inst); idx.remove("${c.folder}/${c.baseName}"); saveIndex(inst, idx)
    }

    /** Matches files that have no metadata (e.g. imported from another launcher) against Modrinth and CurseForge. */
    suspend fun identify(inst: Instance): Int = withContext(Dispatchers.IO) {
        val idx = index(inst)
        val unknown = ContentKind.entries.filter { it.folder.isNotEmpty() }.flatMap { list(inst, it) }.filter { it.meta == null }
        if (unknown.isEmpty()) return@withContext 0
        val bySha = unknown.associateBy { it.file.sha1() }
        var count = 0
        for ((sha, pf) in modrinth.identify(bySha.keys.toList())) {
            val c = bySha[sha] ?: continue
            idx["${c.folder}/${c.baseName}"] = InstalledContent(c.baseName, "modrinth", pf.projectId, pf.versionId,
                modrinth.project(pf.projectId)?.title ?: c.baseName, pf.name, sha, c.folder)
            count++
        }
        val cf = curseForge()
        if (cf.available) {
            val rest = unknown.filter { "${it.folder}/${it.baseName}" !in idx }
            val byFp = rest.associateBy { CurseForgeApi.fingerprint(it.file.readBytes()) }
            runCatching { cf.identify(byFp.keys.toList()) }.getOrDefault(emptyMap()).forEach { (fp, pf) ->
                val c = byFp[fp] ?: return@forEach
                idx["${c.folder}/${c.baseName}"] = InstalledContent(c.baseName, "curseforge", pf.projectId, pf.versionId,
                    runCatching { cf.project(pf.projectId)?.title }.getOrNull() ?: c.baseName, pf.name, pf.sha1, c.folder)
                count++
            }
        }
        saveIndex(inst, idx)
        count
    }

    suspend fun checkUpdates(inst: Instance): List<UpdateInfo> = withContext(Dispatchers.IO) {
        val mods = list(inst, ContentKind.MOD).filter { it.meta != null }
        val out = mutableListOf<UpdateInfo>()
        val mr = mods.filter { it.meta!!.provider == "modrinth" }.associateBy { it.meta!!.sha1 ?: it.file.sha1() }
        for ((sha, latest) in modrinth.latestFor(mr.keys.toList(), inst.mcVersion, inst.loader)) {
            val c = mr[sha] ?: continue
            if (latest.versionId != c.meta!!.versionId) out += UpdateInfo(c, latest)
        }
        val cf = curseForge()
        if (cf.available) for (c in mods.filter { it.meta!!.provider == "curseforge" }) {
            val latest = runCatching { cf.versions(c.meta!!.projectId, inst.mcVersion, inst.loader).firstOrNull() }.getOrNull() ?: continue
            if (latest.versionId != c.meta!!.versionId) out += UpdateInfo(c, latest)
        }
        out
    }

    suspend fun applyUpdate(inst: Instance, u: UpdateInfo): InstallResult =
        install(inst, u.latest.copy(dependencies = emptyList()), ContentKind.MOD, u.content.displayName)
}

