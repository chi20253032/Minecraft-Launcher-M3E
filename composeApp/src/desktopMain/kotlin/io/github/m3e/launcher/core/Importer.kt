package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.model.AppJson
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

enum class SourceLauncher(val labelKey: String) {
    OFFICIAL("公式ランチャー"), PRISM("Prism Launcher"), MULTIMC("MultiMC"), CURSEFORGE("CurseForge App"),
    MODRINTH("Modrinth App"), ATLAUNCHER("ATLauncher"), GDLAUNCHER("GDLauncher");

    val label: String get() = tr(labelKey)
}

data class ImportCandidate(
    val source: SourceLauncher,
    val name: String,
    val mcVersion: String?,
    val loader: LoaderType,
    val loaderVersion: String?,
    val gameDir: File,
    val modCount: Int,
    val sizeBytes: Long,
)

/**
 * Detects instances of other launchers and copies (or links) them into this launcher.
 * Account tokens are intentionally never imported: users sign in again with Microsoft.
 */
class Importer(private val storage: Storage) {
    private val home = Platform.home
    private val data = Platform.dataHome

    fun defaultRoots(source: SourceLauncher): List<File> = when (source) {
        SourceLauncher.OFFICIAL -> listOf(
            when (Platform.os) { Os.WINDOWS -> File(data, ".minecraft"); Os.MAC -> File(data, "minecraft"); Os.LINUX -> File(home, ".minecraft") },
        )
        SourceLauncher.PRISM -> listOf(File(data, "PrismLauncher"), File(home, ".var/app/org.prismlauncher.PrismLauncher/data/PrismLauncher"))
        SourceLauncher.MULTIMC -> listOf(File(home, "MultiMC"), File(data, "multimc"), File(home, "Applications/MultiMC.app/Data"))
        SourceLauncher.CURSEFORGE -> listOf(File(home, "curseforge/minecraft"), File(home, "Documents/curseforge/minecraft"))
        SourceLauncher.MODRINTH -> listOf(File(data, "com.modrinth.theseus"), File(data, "ModrinthApp"))
        SourceLauncher.ATLAUNCHER -> listOf(File(data, "ATLauncher"), File(home, ".atlauncher"), File(home, "ATLauncher"))
        SourceLauncher.GDLAUNCHER -> listOf(File(data, "gdlauncher_next"), File(data, "gdlauncher_carbon/data"))
    }

    suspend fun scanAll(extraRoots: Map<SourceLauncher, File> = emptyMap()): List<ImportCandidate> = withContext(Dispatchers.IO) {
        SourceLauncher.entries.flatMap { src ->
            val roots = listOfNotNull(extraRoots[src]) + defaultRoots(src)
            roots.filter { it.isDirectory }.flatMap { root -> runCatching { scan(src, root) }.getOrDefault(emptyList()) }
        }.distinctBy { it.gameDir.canonicalPath }
    }

    fun scan(src: SourceLauncher, root: File): List<ImportCandidate> = when (src) {
        SourceLauncher.OFFICIAL -> scanOfficial(root)
        SourceLauncher.PRISM, SourceLauncher.MULTIMC -> scanMultiMcLike(src, root)
        SourceLauncher.CURSEFORGE -> scanCurseForge(root)
        SourceLauncher.MODRINTH -> scanModrinth(root)
        SourceLauncher.ATLAUNCHER -> scanAtLauncher(root)
        SourceLauncher.GDLAUNCHER -> scanGd(root)
    }

    private fun scanOfficial(root: File): List<ImportCandidate> {
        val f = File(root, "launcher_profiles.json"); if (!f.isFile) return emptyList()
        val profiles = (AppJson.parseToJsonElement(f.readText()) as JsonObject).obj("profiles") ?: return emptyList()
        val versions = File(root, "versions")
        return profiles.values.mapNotNull { p ->
            p as JsonObject
            val last = p.str("lastVersionId") ?: return@mapNotNull null
            val mc = when (last) {
                "latest-release", "latest-snapshot" -> null
                else -> versionBase(File(versions, "$last/$last.json")) ?: last
            }
            val (loader, lv) = detectLoaderFromVersionId(last)
            val gameDir = p.str("gameDir")?.let(::File) ?: root
            val name = p.str("name")?.takeIf { it.isNotBlank() } ?: when (p.str("type")) { "latest-release" -> tr("最新リリース"); "latest-snapshot" -> tr("最新スナップショット"); else -> last }
            candidate(SourceLauncher.OFFICIAL, name, mc, loader, lv, gameDir)
        }
    }

    private fun versionBase(json: File): String? = runCatching {
        val o = AppJson.parseToJsonElement(json.readText()) as JsonObject
        o.str("inheritsFrom") ?: o.str("id")
    }.getOrNull()

    private fun scanMultiMcLike(src: SourceLauncher, root: File): List<ImportCandidate> {
        val dir = File(root, "instances")
        return dir.listFiles().orEmpty().filter { File(it, "instance.cfg").isFile }.map { d ->
            val cfg = File(d, "instance.cfg").readLines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
            var mc: String? = null; var loader = LoaderType.VANILLA; var lv: String? = null
            File(d, "mmc-pack.json").takeIf { it.isFile }?.let { pack ->
                for (c in (AppJson.parseToJsonElement(pack.readText()) as JsonObject).arr("components").orEmpty()) {
                    c as JsonObject
                    val v = c.str("version")
                    when (c.str("uid")) {
                        "net.minecraft" -> mc = v
                        "net.fabricmc.fabric-loader" -> { loader = LoaderType.FABRIC; lv = v }
                        "org.quiltmc.quilt-loader" -> { loader = LoaderType.QUILT; lv = v }
                        "net.minecraftforge" -> { loader = LoaderType.FORGE; lv = v }
                        "net.neoforged" -> { loader = LoaderType.NEOFORGE; lv = v }
                    }
                }
            }
            val gameDir = listOf(".minecraft", "minecraft").map { File(d, it) }.firstOrNull { it.isDirectory } ?: File(d, ".minecraft")
            candidate(src, cfg["name"] ?: d.name, mc ?: cfg["IntendedVersion"], loader, lv, gameDir)
        }
    }

    private fun scanCurseForge(root: File): List<ImportCandidate> =
        File(root, "Instances").listFiles().orEmpty().filter { File(it, "minecraftinstance.json").isFile }.map { d ->
            val o = AppJson.parseToJsonElement(File(d, "minecraftinstance.json").readText()) as JsonObject
            val mc = o.str("gameVersion")
            val (loader, lv) = ModpackManager.parseCfLoader(o.obj("baseModLoader")?.str("name"), mc ?: "")
            candidate(SourceLauncher.CURSEFORGE, o.str("name") ?: d.name, mc, loader, lv, d)
        }

    private fun scanModrinth(root: File): List<ImportCandidate> {
        val profilesDir = File(root, "profiles")
        val fromDb = File(root, "app.db").takeIf { it.isFile }?.let { db ->
            runCatching {
                Class.forName("org.sqlite.JDBC")
                DriverManager.getConnection("jdbc:sqlite:${db.path}?open_mode=1").use { c ->
                    c.createStatement().executeQuery("SELECT path, name, game_version, mod_loader, mod_loader_version FROM profiles").use { rs ->
                        buildList {
                            while (rs.next()) {
                                val loader = loaderFromName(rs.getString(4))
                                add(candidate(SourceLauncher.MODRINTH, rs.getString(2), rs.getString(3), loader, rs.getString(5), File(profilesDir, rs.getString(1))))
                            }
                        }
                    }
                }
            }.getOrNull()
        }
        if (!fromDb.isNullOrEmpty()) return fromDb
        // Older Modrinth App: profiles/<name>/profile.json
        return profilesDir.listFiles().orEmpty().filter { it.isDirectory }.map { d ->
            val pj = File(d, "profile.json").takeIf { it.isFile }?.let { AppJson.parseToJsonElement(it.readText()) as JsonObject }
            val meta = pj?.obj("metadata")
            val lvObj = meta?.get("loader_version") as? JsonObject
            candidate(SourceLauncher.MODRINTH, meta?.str("name") ?: d.name, meta?.str("game_version"), loaderFromName(meta?.str("loader")), lvObj?.str("id"), d)
        }
    }

    private fun scanAtLauncher(root: File): List<ImportCandidate> =
        File(root, "instances").listFiles().orEmpty().filter { File(it, "instance.json").isFile }.map { d ->
            val o = AppJson.parseToJsonElement(File(d, "instance.json").readText()) as JsonObject
            val l = o.obj("launcher")
            val lvo = l?.obj("loaderVersion")
            candidate(SourceLauncher.ATLAUNCHER, l?.str("name") ?: d.name, o.str("id"), loaderFromName(lvo?.str("type")), lvo?.str("version"), d)
        }

    private fun scanGd(root: File): List<ImportCandidate> =
        File(root, "instances").listFiles().orEmpty().filter { File(it, "config.json").isFile }.map { d ->
            val o = AppJson.parseToJsonElement(File(d, "config.json").readText()) as JsonObject
            val l = o.obj("loader")
            candidate(SourceLauncher.GDLAUNCHER, o.str("name") ?: d.name, l?.str("mcVersion"), loaderFromName(l?.str("loaderType")), l?.str("loaderVersion"), d)
        }

    private fun candidate(src: SourceLauncher, name: String, mc: String?, loader: LoaderType, lv: String?, gameDir: File): ImportCandidate {
        val mods = File(gameDir, "mods").listFiles().orEmpty().count { it.name.endsWith(".jar") || it.name.endsWith(".jar.disabled") }
        return ImportCandidate(src, name, mc, loader, lv?.let { normalizeLoaderVersion(loader, mc, it) }, gameDir, mods, quickSize(gameDir))
    }

    private fun quickSize(dir: File): Long = runCatching {
        dir.walkTopDown().maxDepth(4).filter { it.isFile }.take(20000).sumOf { it.length() }
    }.getOrDefault(0)

    /** Copies (or symlinks) the game directory into a new instance. */
    suspend fun import(c: ImportCandidate, mcVersionOverride: String?, link: Boolean): Instance = withContext(Dispatchers.IO) {
        val mc = mcVersionOverride ?: c.mcVersion ?: error(tr("Minecraft のバージョンを指定してください"))
        val inst = Instance(storage.newInstanceId(c.name), c.name, mc, c.loader, c.loaderVersion,
            createdAt = System.currentTimeMillis(), importedFrom = c.source.labelKey)
        storage.saveInstance(inst)
        val target = File(storage.instanceDir(inst.id), "minecraft")
        target.deleteRecursively()
        if (link && Platform.os != Os.WINDOWS) {
            Files.createSymbolicLink(target.toPath(), c.gameDir.toPath())
        } else {
            val skip = setOf("versions", "libraries", "assets", "runtime", "launcher_accounts.json", "launcher_profiles.json",
                "launcher_msa_credentials.bin", "launcher_accounts_microsoft_store.json", "logs", "crash-reports", ".fabric", "webcache2")
            c.gameDir.listFiles().orEmpty().filter { it.name !in skip }.forEach { it.copyRecursively(File(target, it.name), overwrite = true) }
        }
        inst
    }

    private fun loaderFromName(n: String?): LoaderType = when (n?.lowercase()) {
        "fabric" -> LoaderType.FABRIC; "quilt" -> LoaderType.QUILT; "forge" -> LoaderType.FORGE; "neoforge" -> LoaderType.NEOFORGE
        else -> LoaderType.VANILLA
    }

    companion object {
        fun detectLoaderFromVersionId(id: String): Pair<LoaderType, String?> = when {
            id.startsWith("fabric-loader-") -> LoaderType.FABRIC to id.removePrefix("fabric-loader-").substringBefore('-')
            id.startsWith("quilt-loader-") -> LoaderType.QUILT to id.removePrefix("quilt-loader-").substringBefore('-')
            id.startsWith("neoforge-") -> LoaderType.NEOFORGE to id.removePrefix("neoforge-")
            id.contains("-forge-") -> LoaderType.FORGE to id.substringAfter("-forge-")
            id.contains("forge") -> LoaderType.FORGE to null
            else -> LoaderType.VANILLA to null
        }

        /** Forge versions are sometimes stored as "1.20.1-47.2.0"; we keep only the loader part. */
        fun normalizeLoaderVersion(loader: LoaderType, mc: String?, v: String): String =
            if (loader == LoaderType.FORGE && mc != null) v.removePrefix("$mc-") else v
    }
}

