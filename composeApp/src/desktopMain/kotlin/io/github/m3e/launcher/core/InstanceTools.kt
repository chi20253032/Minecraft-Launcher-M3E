package io.github.m3e.launcher.core

import io.github.m3e.launcher.model.Instance
import java.io.File
import java.lang.management.ManagementFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Copying instances, world backups, screenshots and launch tuning. */
class InstanceTools(private val storage: Storage) {

    // ------------------------------------------------------------ duplicate

    fun duplicate(inst: Instance, newName: String): Instance {
        val id = storage.newInstanceId(newName)
        storage.instanceDir(inst.id).copyRecursively(storage.instanceDir(id), overwrite = false)
        val copy = inst.copy(id = id, name = newName, createdAt = System.currentTimeMillis(), lastPlayed = 0, playTimeMs = 0)
        storage.saveInstance(copy)
        return copy
    }

    // ------------------------------------------------------------ worlds

    fun worlds(inst: Instance): List<File> =
        File(storage.gameDir(inst), "saves").listFiles().orEmpty().filter { File(it, "level.dat").isFile }.sortedByDescending { it.lastModified() }

    fun backupDir(inst: Instance) = File(storage.instanceDir(inst.id), "backups").apply { mkdirs() }

    fun backups(inst: Instance): List<File> =
        backupDir(inst).listFiles { f -> f.extension == "zip" }.orEmpty().sortedByDescending { it.lastModified() }

    /** Zips a world folder into backups/<world>_<timestamp>.zip. Keeps the newest [keep] per world. */
    fun backupWorld(inst: Instance, world: File, keep: Int = 10): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss").format(Date())
        val out = File(backupDir(inst), "${world.name}_$stamp.zip")
        zipDir(world, out, world.name)
        backups(inst).filter { it.name.substringBeforeLast('_') == world.name }.drop(keep).forEach { it.delete() }
        return out
    }

    fun backupAll(inst: Instance, keep: Int = 10) = worlds(inst).forEach { backupWorld(inst, it, keep) }

    /** Restores a backup; an existing world of the same name is moved aside first, never deleted. */
    fun restore(inst: Instance, backup: File): File {
        val saves = File(storage.gameDir(inst), "saves").apply { mkdirs() }
        return extractWorld(backup, saves)
    }

    /** Imports a world from a zip (a downloaded map or a backup). Returns the world folder. */
    fun importWorldZip(inst: Instance, zip: File): File = extractWorld(zip, File(storage.gameDir(inst), "saves").apply { mkdirs() })

    private fun extractWorld(zip: File, saves: File): File {
        ZipFile(zip).use { z ->
            val levelDat = z.entries().asSequence().map { it.name }.filter { it.endsWith("level.dat") }.minByOrNull { it.count { c -> c == '/' } }
                ?: error("level.dat not found in ${zip.name}")
            val prefix = levelDat.removeSuffix("level.dat")
            val name = prefix.trimEnd('/').substringAfterLast('/').ifBlank { zip.nameWithoutExtension.substringBeforeLast('_') }
            val target = File(saves, name)
            if (target.exists()) target.renameTo(File(saves, "${name}_old_${System.currentTimeMillis()}"))
            for (e in z.entries()) {
                if (!e.name.startsWith(prefix) || e.isDirectory) continue
                val f = File(target, e.name.removePrefix(prefix))
                require(f.canonicalPath.startsWith(target.canonicalPath)) { "bad zip entry ${e.name}" }
                f.parentFile.mkdirs()
                z.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it) } }
            }
            return target
        }
    }

    private fun zipDir(dir: File, out: File, root: String) {
        ZipOutputStream(out.outputStream().buffered()).use { zos ->
            dir.walkTopDown().filter { it.isFile && it.name != "session.lock" }.forEach { f ->
                zos.putNextEntry(ZipEntry("$root/" + f.relativeTo(dir).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    // ------------------------------------------------------------ screenshots

    fun screenshots(inst: Instance): List<File> =
        File(storage.gameDir(inst), "screenshots").listFiles { f -> f.extension.lowercase() == "png" }.orEmpty().sortedByDescending { it.lastModified() }

    // ------------------------------------------------------------ launch tuning

    /** Physical memory in MB, or null if the JVM cannot tell. */
    fun totalMemoryMb(): Long? = runCatching {
        (ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize / (1024 * 1024)
    }.getOrNull()

    /** Recommended heap: grows with the number of mods, capped at half of physical memory. */
    fun recommendedMemoryMb(inst: Instance): Int {
        val mods = File(storage.gameDir(inst), "mods").listFiles { f -> f.name.endsWith(".jar") }?.size ?: 0
        val want = when {
            mods == 0 -> 2048
            mods < 30 -> 3072
            mods < 100 -> 4096
            mods < 200 -> 6144
            else -> 8192
        }
        val cap = totalMemoryMb()?.let { (it / 2).toInt() / 512 * 512 } ?: want
        return want.coerceAtMost(cap.coerceAtLeast(1024))
    }

    /** Quick-play arguments; servers fall back to --server/--port before 1.20. */
    fun quickPlayArgs(inst: Instance): List<String> {
        val qp = inst.quickPlay ?: return emptyList()
        val modern = versionAtLeast(inst.mcVersion, 1, 20)
        return when {
            qp.startsWith("world:") && modern -> listOf("--quickPlaySingleplayer", qp.removePrefix("world:"))
            qp.startsWith("server:") -> {
                val host = qp.removePrefix("server:")
                if (modern) listOf("--quickPlayMultiplayer", host)
                else listOf("--server", host.substringBefore(':')) + (host.substringAfter(':', "").takeIf { it.isNotBlank() }?.let { listOf("--port", it) } ?: emptyList())
            }
            else -> emptyList()
        }
    }

    companion object {
        /** Named JVM argument presets. */
        val jvmPresets: List<Pair<String, String>> = listOf(
            "標準" to "",
            "G1GC 最適化 (Mod 多め向け)" to "-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 -XX:InitiatingHeapOccupancyPercent=15",
            "ZGC (Java 21+, 大容量メモリ)" to "-XX:+UseZGC -XX:+ZGenerational",
            "低スペック向け" to "-XX:+UseSerialGC -XX:TieredStopAtLevel=1",
        )

        fun versionAtLeast(v: String, major: Int, minor: Int): Boolean {
            Regex("""^1\.(\d+)""").find(v)?.let { return major == 1 && it.groupValues[1].toInt() >= minor }
            Regex("""^(\d\d)w\d\d""").find(v)?.let { return it.groupValues[1].toInt() >= 23 }
            return true // year-based versions (26.1 …) are newer than every 1.x
        }

        fun formatPlayTime(ms: Long): String {
            val min = ms / 60000
            return if (min < 60) "${min}m" else "${min / 60}h ${min % 60}m"
        }
    }
}
