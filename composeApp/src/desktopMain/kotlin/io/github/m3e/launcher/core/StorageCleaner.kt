package io.github.m3e.launcher.core

import io.github.m3e.launcher.model.AppJson
import io.github.m3e.launcher.model.Instance
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Finds downloaded files no instance uses. Everything listed can be downloaded again; worlds and mods are never listed. */
class StorageCleaner(private val storage: Storage) {
    enum class Kind { VERSION, JAVA, CACHE }
    data class Item(val kind: Kind, val dir: File, val bytes: Long)

    fun scan(instances: List<Instance>): List<Item> {
        val versions = usedVersions(instances)
        val java = usedJava(instances, versions)
        fun items(kind: Kind, parent: File, keep: (File) -> Boolean) =
            parent.listFiles { f -> f.isDirectory }.orEmpty().filterNot(keep).map { Item(kind, it, size(it)) }
        return (items(Kind.VERSION, storage.versions) { it.name in versions } +
            items(Kind.JAVA, storage.runtimes) { java == null || it.name in java } +
            items(Kind.CACHE, storage.cache) { false }).sortedByDescending { it.bytes }
    }

    /** Deletes the items and returns the number of bytes freed. */
    fun delete(items: List<Item>): Long = items.sumOf { i ->
        val parent = when (i.kind) { Kind.VERSION -> storage.versions; Kind.JAVA -> storage.runtimes; Kind.CACHE -> storage.cache }
        require(i.dir.parentFile == parent) { "not a cleanable folder: ${i.dir}" }
        i.dir.deleteTree()
        (i.bytes - size(i.dir)).coerceAtLeast(0)
    }

    private fun json(id: String): JsonObject? = File(storage.versions, "$id/$id.json").takeIf { it.isFile }
        ?.let { runCatching { AppJson.parseToJsonElement(it.readText()) as JsonObject }.getOrNull() }

    /** Installed versions with everything they build on (Fabric 1.21 needs plain 1.21). */
    private fun usedVersions(instances: List<Instance>): Set<String> {
        val used = HashSet<String>()
        val queue = ArrayDeque(instances.flatMap { listOfNotNull(it.mcVersion, it.installedVersionId) })
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!used.add(id)) continue
            json(id)?.let { j -> listOfNotNull(j.str("inheritsFrom"), j.str("jar")).filter { it.isNotEmpty() }.forEach(queue::add) }
        }
        return used
    }

    /** Java folders in use, or null when that is unknown because a version has not been downloaded yet. */
    private fun usedJava(instances: List<Instance>, versions: Set<String>): Set<String>? {
        if (instances.any { json(it.mcVersion) == null }) return null
        val own = instances.mapNotNull { it.javaPath }.map(::File).filter { it.startsWith(storage.runtimes) }.map { it.relativeTo(storage.runtimes).path.substringBefore(File.separatorChar) }
        return versions.mapNotNull(::json).filter { it.str("inheritsFrom") == null }.map { it.obj("javaVersion")?.str("component") ?: "jre-legacy" }.toSet() + own
    }

    private fun size(f: File): Long = if (!Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) 0 else Files.walk(f.toPath()).use { s ->
        s.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.mapToLong { Files.size(it) }.sum()
    }
}
