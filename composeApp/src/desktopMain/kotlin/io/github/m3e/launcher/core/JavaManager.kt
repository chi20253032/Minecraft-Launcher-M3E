package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.api.MojangApi
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.File
import java.nio.file.Files

/** Installs the Java runtime Mojang publishes for each Minecraft version (same as the official launcher). */
class JavaManager(private val storage: Storage, private val http: HttpClient, private val mojang: MojangApi, private val downloader: Downloader) {

    suspend fun ensureRuntime(component: String, onProgress: (Progress) -> Unit): File {
        val dir = File(storage.runtimes, component)
        val exe = javaExecutable(dir)
        val marker = File(dir, ".installed")
        if (exe.isFile && marker.isFile) return exe

        val index = mojang.javaRuntimeIndex()
        val entry = index.obj(Platform.javaRuntimePlatform)?.arr(component)?.firstOrNull() as? JsonObject
            ?: return systemJava() // e.g. linux-arm64: not published by Mojang
        val manifestUrl = entry.obj("manifest")!!.str("url")!!
        val manifest: JsonObject = http.get(manifestUrl).body()
        val files = manifest.obj("files")!!
        val tasks = mutableListOf<DownloadTask>()
        val links = mutableListOf<Pair<File, String>>()
        for ((path, v) in files) {
            v as JsonObject
            val target = File(dir, path)
            when (v.str("type")) {
                "directory" -> target.mkdirs()
                "file" -> {
                    val raw = v.obj("downloads")!!.obj("raw")!!
                    tasks += DownloadTask(raw.str("url")!!, target, raw.str("sha1"), executable = (v["executable"] as? JsonPrimitive)?.booleanOrNull == true)
                }
                "link" -> links += target to v.str("target")!!
            }
        }
        downloader.downloadAll("Java ($component)", tasks, onProgress = onProgress)
        if (Platform.os != Os.WINDOWS) for ((link, target) in links) runCatching {
            link.parentFile.mkdirs(); link.delete()
            Files.createSymbolicLink(link.toPath(), java.nio.file.Paths.get(target))
        }
        exe.setExecutable(true)
        marker.writeText(manifestUrl)
        return exe
    }

    fun javaExecutable(dir: File): File = when (Platform.os) {
        Os.WINDOWS -> File(dir, "bin/javaw.exe")
        Os.MAC -> File(dir, "jre.bundle/Contents/Home/bin/java")
        Os.LINUX -> File(dir, "bin/java")
    }

    fun systemJava(): File = File(System.getProperty("java.home"), if (Platform.os == Os.WINDOWS) "bin/javaw.exe" else "bin/java")
}
