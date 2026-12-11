package io.github.m3e.launcher.core

import io.github.m3e.launcher.model.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File

/** Mod ids a jar provides and the ids it requires, read from its loader metadata. */
data class ModInfo(val file: File, val ids: Set<String>, val requires: Set<String>, val name: String?)

data class MissingDependency(val modId: String, val requiredBy: List<String>)

object ModMetadata {
    /** Ids provided by the game or loader itself; never "missing". */
    private val builtIn = setOf(
        "minecraft", "java", "fabricloader", "fabric-loader", "quilt_loader", "forge", "neoforge", "fml", "javafml", "mixinextras",
    )
    /** Old ids that mean the same mod. */
    private val aliases = mapOf("fabric" to "fabric-api", "quilted_fabric_api" to "fabric-api", "qsl" to "fabric-api")

    fun read(jar: File): ModInfo? = runCatching { readEntries(jar, jar.readBytes()) }.getOrNull()

    /** Reads a jar from bytes, including jar-in-jar libraries (META-INF/jars, META-INF/jarjar), whose ids count as provided. */
    private fun readEntries(jar: File, bytes: ByteArray, depth: Int = 0): ModInfo? {
        val entries = HashMap<String, ByteArray>()
        val nested = ArrayList<ByteArray>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val n = e.name
                when {
                    n == "fabric.mod.json" || n == "quilt.mod.json" || n == "META-INF/mods.toml" || n == "META-INF/neoforge.mods.toml" -> entries[n] = zin.readBytes()
                    depth < 2 && n.endsWith(".jar") && (n.startsWith("META-INF/jars/") || n.startsWith("META-INF/jarjar/")) -> nested += zin.readBytes()
                }
            }
        }
        val own = entries["fabric.mod.json"]?.let { fabric(jar, it.decodeToString()) }
            ?: entries["quilt.mod.json"]?.let { quilt(jar, it.decodeToString()) }
            ?: (entries["META-INF/neoforge.mods.toml"] ?: entries["META-INF/mods.toml"])?.let { forge(jar, it.decodeToString()) }
        val inner = nested.mapNotNull { runCatching { readEntries(jar, it, depth + 1) }.getOrNull() }
        if (own == null) return inner.takeIf { it.isNotEmpty() }?.let { ModInfo(jar, it.flatMap { i -> i.ids }.toSet(), emptySet(), null) }
        return own.copy(ids = own.ids + inner.flatMap { it.ids })
    }

    private fun norm(id: String) = id.trim().lowercase().let { aliases[it] ?: it }

    internal fun fabric(jar: File, json: String): ModInfo {
        val o = AppJson.parseToJsonElement(json).jsonObject
        val id = (o["id"] as? JsonPrimitive)?.content.orEmpty()
        val provides = (o["provides"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        val depends = (o["depends"] as? JsonObject)?.keys.orEmpty()
        return ModInfo(jar, (listOf(id) + provides).map(::norm).toSet(), depends.map(::norm).toSet(), (o["name"] as? JsonPrimitive)?.content)
    }

    internal fun quilt(jar: File, json: String): ModInfo {
        val ql = AppJson.parseToJsonElement(json).jsonObject["quilt_loader"]?.jsonObject ?: return ModInfo(jar, emptySet(), emptySet(), null)
        val id = (ql["id"] as? JsonPrimitive)?.content.orEmpty()
        val provides = (ql["provides"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content ?: (it as? JsonObject)?.get("id")?.let { p -> (p as JsonPrimitive).content } }.orEmpty()
        val depends = (ql["depends"] as? JsonArray)?.mapNotNull { d ->
            when (d) {
                is JsonPrimitive -> d.content
                is JsonObject -> if ((d["optional"] as? JsonPrimitive)?.content == "true") null else (d["id"] as? JsonPrimitive)?.content
                else -> null
            }
        }.orEmpty()
        val name = (ql["metadata"] as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.content }
        return ModInfo(jar, (listOf(id) + provides).map(::norm).toSet(), depends.map(::norm).toSet(), name)
    }

    /** Minimal TOML reading of [[mods]] modId and [[dependencies.x]] blocks; enough for mods.toml. */
    internal fun forge(jar: File, toml: String): ModInfo {
        val ids = mutableSetOf<String>()
        val requires = mutableSetOf<String>()
        var name: String? = null
        var section = ""
        var depId: String? = null
        var depRequired = true
        fun flushDep() { depId?.let { if (depRequired) requires += norm(it) }; depId = null; depRequired = true }
        for (raw in toml.lines()) {
            val line = raw.substringBefore(" #").trim()
            if (line.startsWith("[[")) { flushDep(); section = line.trim('[', ']').trim(); continue }
            val key = line.substringBefore('=', "").trim()
            val value = line.substringAfter('=', "").trim().trim('"', '\'')
            if (key.isEmpty()) continue
            when {
                section == "mods" && key == "modId" -> ids += norm(value)
                section == "mods" && key == "displayName" && name == null -> name = value
                section.startsWith("dependencies") && key == "modId" -> depId = value
                section.startsWith("dependencies") && key == "mandatory" -> depRequired = value == "true"
                section.startsWith("dependencies") && key == "type" -> depRequired = value.lowercase() == "required"
            }
        }
        flushDep()
        return ModInfo(jar, ids, requires, name)
    }

    /** Required mod ids that no enabled jar provides. */
    fun missing(modsDir: File): List<MissingDependency> {
        val infos = modsDir.listFiles { f -> f.name.endsWith(".jar") }.orEmpty().mapNotNull(::read)
        val provided = infos.flatMap { it.ids }.toSet() + builtIn
        return infos.flatMap { info -> (info.requires - provided).map { it to (info.name ?: info.file.name) } }
            .groupBy({ it.first }, { it.second })
            .map { (id, by) -> MissingDependency(id, by.distinct()) }
    }
}
