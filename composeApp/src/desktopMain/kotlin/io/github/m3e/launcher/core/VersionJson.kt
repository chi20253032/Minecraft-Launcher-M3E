package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

/** Merges a version JSON that `inheritsFrom` another (Fabric, Quilt, Forge, NeoForge). Child wins. */
fun mergeVersionJson(parent: JsonObject, child: JsonObject): JsonObject {
    val out = parent.toMutableMap()
    for ((k, v) in child) {
        when (k) {
            "libraries" -> {
                val seen = HashSet<String>()
                val libs = (child.arr("libraries").orEmpty() + parent.arr("libraries").orEmpty())
                    .filter { seen.add(Maven.key((it as JsonObject).str("name") ?: it.toString())) }
                out[k] = JsonArray(libs)
            }
            "arguments" -> {
                val pa = parent.obj("arguments") ?: JsonObject(emptyMap())
                val ca = v as JsonObject
                out[k] = JsonObject(listOf("game", "jvm").associateWith {
                    JsonArray(pa.arr(it).orEmpty() + ca.arr(it).orEmpty())
                })
            }
            "inheritsFrom" -> Unit
            else -> out[k] = v
        }
    }
    out.remove("inheritsFrom")
    if (child.str("jar") == null && parent.str("jar") == null) out["jar"] = JsonPrimitive(parent.str("id") ?: "")
    return JsonObject(out)
}

object Maven {
    /** "group:artifact:version[:classifier][@ext]" -> relative path in a maven repo. */
    fun path(coord: String): String {
        val (main, ext) = coord.split('@').let { it[0] to (it.getOrNull(1) ?: "jar") }
        val p = main.split(':')
        val group = p[0].replace('.', '/')
        val artifact = p[1]; val version = p[2]; val classifier = p.getOrNull(3)
        val file = if (classifier != null) "$artifact-$version-$classifier.$ext" else "$artifact-$version.$ext"
        return "$group/$artifact/$version/$file"
    }

    /** Identity of a library ignoring version, so newer child libraries replace parent ones. */
    fun key(coord: String): String {
        val p = coord.split('@')[0].split(':')
        return if (p.size >= 4) "${p[0]}:${p[1]}:${p[3]}" else if (p.size >= 2) "${p[0]}:${p[1]}" else coord
    }
}

object Rules {
    val features = mapOf("has_custom_resolution" to true)

    fun allows(rules: JsonArray?): Boolean {
        if (rules == null || rules.isEmpty()) return true
        var allowed = false
        for (r in rules) {
            r as JsonObject
            if (matches(r)) allowed = r.str("action") == "allow"
        }
        return allowed
    }

    private fun matches(rule: JsonObject): Boolean {
        rule.obj("os")?.let { os ->
            os.str("name")?.let { if (it != Platform.os.mojang) return false }
            os.str("arch")?.let { if (it == "x86" && Platform.is64) return false }
            os.str("version")?.let { v -> if (!Regex(v).containsMatchIn(System.getProperty("os.version"))) return false }
        }
        rule.obj("features")?.let { f ->
            for ((k, v) in f) if ((features[k] ?: false) != (v as JsonPrimitive).booleanOrNull) return false
        }
        return true
    }
}

/** Flattens `arguments.game` / `arguments.jvm` (strings or rule-guarded objects). */
fun flattenArgs(list: JsonArray?): List<String> = buildList {
    for (e in list.orEmpty()) {
        when (e) {
            is JsonPrimitive -> add(e.content)
            is JsonObject -> if (Rules.allows(e.arr("rules"))) {
                when (val v = e["value"]) {
                    is JsonPrimitive -> add(v.content)
                    is JsonArray -> v.forEach { add(it.jsonPrimitive.content) }
                    else -> Unit
                }
            }
            else -> Unit
        }
    }
}

data class LibraryFile(val coord: String, val task: DownloadTask?, val file: File, val isNative: Boolean, val extractExclude: List<String>, val onClasspath: Boolean = true)

fun resolveLibraries(json: JsonObject, libDir: File): List<LibraryFile> = buildList {
    for (el in json.arr("libraries").orEmpty()) {
        val lib = el as JsonObject
        if (!Rules.allows(lib.arr("rules"))) continue
        val name = lib.str("name") ?: continue
        val downloads = lib.obj("downloads")
        val exclude = lib.obj("extract")?.arr("exclude")?.map { it.jsonPrimitive.content }.orEmpty()

        // Main artifact
        val artifact = downloads?.obj("artifact")
        val hasOldNatives = lib.obj("natives") != null
        if (artifact != null) {
            val path = artifact.str("path") ?: Maven.path(name)
            val url = artifact.str("url").orEmpty()
            val f = File(libDir, path)
            val task = if (url.isNotBlank()) DownloadTask(url, f, artifact.str("sha1"), (artifact["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: -1) else null
            val nativeByName = name.split(':').getOrNull(3)?.startsWith("natives-") == true
            add(LibraryFile(name, task, f, nativeByName, exclude))
        } else if (downloads == null || !hasOldNatives) {
            val path = Maven.path(name)
            val base = (lib.str("url") ?: "https://libraries.minecraft.net/").let { if (it.endsWith("/")) it else "$it/" }
            val f = File(libDir, path)
            add(LibraryFile(name, DownloadTask(base + path, f, lib.str("sha1")), f, false, exclude))
        }

        // Legacy natives (classifiers)
        if (hasOldNatives) {
            val classifier = lib.obj("natives")!!.str(Platform.os.mojang)?.replace("\${arch}", if (Platform.is64) "64" else "32") ?: continue
            val c = downloads?.obj("classifiers")?.obj(classifier)
            if (c != null) {
                val f = File(libDir, c.str("path") ?: Maven.path("$name:$classifier"))
                add(LibraryFile("$name:$classifier", DownloadTask(c.str("url")!!, f, c.str("sha1")), f, true, exclude, onClasspath = false))
            } else {
                val path = Maven.path("$name:$classifier")
                val base = (lib.str("url") ?: "https://libraries.minecraft.net/").let { if (it.endsWith("/")) it else "$it/" }
                val f = File(libDir, path)
                add(LibraryFile("$name:$classifier", DownloadTask(base + path, f), f, true, exclude, onClasspath = false))
            }
        }
    }
}

fun JsonElement.asObj() = jsonObject
fun JsonElement.asArr() = jsonArray
