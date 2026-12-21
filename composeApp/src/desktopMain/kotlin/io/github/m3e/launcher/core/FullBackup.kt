package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.AppJson
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.Settings
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Settings and instances in one zip, to keep somewhere safe or to move to another computer. Never holds sign-in data or keys. */
class FullBackup(private val storage: Storage) {
    @Serializable
    data class Info(val format: Int = 1, val appVersion: String = "", val createdAt: Long = 0, val instances: List<String> = emptyList())

    data class Restored(val instances: List<Instance>, val settings: Settings?, val sessions: List<PlaySession>)

    private class Item(val name: String, val file: File)

    /** Files of the game folder that can be downloaded again, or that hold another launcher's accounts. */
    private val skippedGameEntries = setOf(
        "versions", "libraries", "assets", "runtime", "logs", "crash-reports", "webcache2", ".fabric", "session.lock",
        "launcher_accounts.json", "launcher_accounts_microsoft_store.json", "launcher_profiles.json", "launcher_msa_credentials.bin",
        "launcher_msa_credentials_microsoft_store.bin", "accounts.json", "usercache.json",
    )

    /** Writes the backup to [out]. The file appears only when it is complete. */
    @Suppress("NestedBlockDepth")
    fun create(out: File, instances: List<Instance>, settings: Settings, worldBackups: Boolean, onProgress: (Long, Long) -> Unit) {
        val items = instances.flatMap { itemsOf(it, worldBackups) }
        val total = items.sumOf { it.file.length() }
        val part = File(out.path + ".part")
        var done = 0L
        try {
            ZipOutputStream(part.outputStream().buffered(1 shl 16)).use { zip ->
                zip.setLevel(LEVEL)
                fun text(name: String, content: String) { zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray()); zip.closeEntry() }
                text(INFO, AppJson.encodeToString(Info.serializer(), Info(1, Updater.currentVersion, System.currentTimeMillis(), instances.map { it.name })))
                text(SETTINGS, AppJson.encodeToString(Settings.serializer(), withoutSecrets(settings)))
                File(storage.root, PLAY_LOG).takeIf { it.isFile }?.let { text(PLAY_LOG, it.readText()) }
                for (i in items) {
                    zip.putNextEntry(ZipEntry(i.name).apply { time = i.file.lastModified() })
                    i.file.inputStream().use { it.copyTo(zip) { n -> done += n; onProgress(done, total) } }
                    zip.closeEntry()
                }
            }
            Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { part.delete() }
    }

    private fun itemsOf(inst: Instance, worldBackups: Boolean): List<Item> {
        val dir = storage.instanceDir(inst.id)
        val game = File(dir, "minecraft")
        return dir.walkTopDown().onEnter { d -> !(d.parentFile == game && d.name in skippedGameEntries) && (worldBackups || d != File(dir, "backups")) }
            .filter { f -> f.isFile && f.name != "session.lock" && !(f.parentFile == game && f.name in skippedGameEntries) }
            .map { Item("$INSTANCES${inst.id}/${it.relativeTo(dir).invariantSeparatorsPath}", it) }.toList()
    }

    fun info(zip: File): Info = try {
        ZipFile(zip).use { z -> readInfo(z) }
    } catch (e: ZipException) { throw IllegalArgumentException(tr("M3E Launcher のバックアップではありません"), e) }

    private fun readInfo(z: ZipFile): Info {
        val e = requireNotNull(z.getEntry(INFO)) { tr("M3E Launcher のバックアップではありません") }
        return AppJson.decodeFromString(Info.serializer(), z.getInputStream(e).reader().readText())
            .also { require(it.format <= 1) { tr("新しいバージョンで作られたバックアップです。先にランチャーを更新してください") } }
    }

    /**
     * Adds the instances of a backup. Nothing that exists is overwritten: an instance whose folder name is taken gets
     * a new one. Files are unpacked aside first, so a failed restore leaves no half instances.
     */
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
    fun restore(zip: File, onProgress: (Long, Long) -> Unit): Restored {
        info(zip)
        val work = File(storage.instancesDir, ".restore").apply { deleteTree(); mkdirs() }
        try {
            ZipFile(zip).use { z ->
                val entries = z.entries().toList().filter { it.name.startsWith(INSTANCES) && !it.isDirectory }
                val total = entries.sumOf { it.size.coerceAtLeast(0) }
                var done = 0L
                for (e in entries) {
                    val target = File(work, e.name.removePrefix(INSTANCES))
                    require(target.canonicalFile.toPath().startsWith(work.canonicalFile.toPath())) { "bad zip entry ${e.name}" }
                    target.parentFile.mkdirs()
                    z.getInputStream(e).use { i -> target.outputStream().use { o -> i.copyTo(o) { n -> done += n; onProgress(done, total) } } }
                    if (e.time > 0) target.setLastModified(e.time)
                }
                fun text(name: String) = z.getEntry(name)?.let { z.getInputStream(it).reader().readText() }
                val ids = HashMap<String, String>()
                val added = work.listFiles().orEmpty().sortedBy { it.name }.mapNotNull { moveIn(it)?.also { inst -> ids[it.name] = inst.id } }
                val sessions = text(PLAY_LOG)?.let { t -> File(work, PLAY_LOG).apply { writeText(t) } }?.let { PlayLog(it).load() }.orEmpty()
                return Restored(added, text(SETTINGS)?.let { AppJson.decodeFromString(Settings.serializer(), it) },
                    sessions.map { s -> s.copy(instance = ids[s.instance] ?: s.instance) })
            }
        } finally { work.deleteTree() }
    }

    private fun moveIn(dir: File): Instance? {
        val saved = File(dir, "instance.json").takeIf { it.isFile } ?: return null
        val old = AppJson.decodeFromString(Instance.serializer(), saved.readText())
        val id = storage.newInstanceId(dir.name)
        Files.move(dir.toPath(), storage.instanceDir(id).toPath())
        // Paths and installed versions belong to the old computer
        val inst = old.copy(id = id, installedVersionId = null, javaPath = old.javaPath?.takeIf { File(it).isFile }, iconPath = old.iconPath?.takeIf { File(it).isFile })
        storage.saveInstance(inst)
        return inst
    }

    private inline fun InputStream.copyTo(out: java.io.OutputStream, onBytes: (Int) -> Unit) {
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = read(buf)
            if (n < 0) return
            out.write(buf, 0, n)
            onBytes(n)
        }
    }

    companion object {
        private const val INFO = "m3e-backup.json"
        private const val SETTINGS = "settings.json"
        const val PLAY_LOG = "playlog.jsonl"
        private const val INSTANCES = "instances/"
        private const val LEVEL = 3 // mostly jars and region files, which are compressed already

        fun withoutSecrets(s: Settings) = s.copy(msaClientId = "", curseForgeApiKey = "", selectedAccount = null, compatLoginAccepted = false)

        /** Preferences from a backup, with this computer's own sign-in choices and keys kept. */
        fun merged(current: Settings, backup: Settings) = backup.copy(
            msaClientId = current.msaClientId, curseForgeApiKey = current.curseForgeApiKey, selectedAccount = current.selectedAccount,
            compatLoginAccepted = current.compatLoginAccepted, onboardingDone = true,
            favorites = (current.favorites + backup.favorites).distinctBy { it.provider to it.id },
            modSets = (current.modSets + backup.modSets).distinctBy { it.name },
        )
    }
}
