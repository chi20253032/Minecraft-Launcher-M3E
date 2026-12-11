package io.github.m3e.launcher.core

import io.github.m3e.launcher.api.ApiException
import io.github.m3e.launcher.api.LoaderMeta
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Runs a Minecraft server next to an instance (instances/<id>/server), for playing with friends on the LAN
 * or behind port forwarding. Vanilla, Fabric, Forge and NeoForge are supported.
 */
class LocalServer(
    private val storage: Storage,
    private val http: HttpClient,
    private val installer: GameInstaller,
    private val java: JavaManager,
    private val downloader: Downloader,
    private val loaderMeta: LoaderMeta,
) {
    fun dir(inst: Instance) = File(storage.instanceDir(inst.id), "server")

    fun eulaAccepted(inst: Instance) = File(dir(inst), "eula.txt").takeIf { it.isFile }?.readText()?.contains("eula=true") == true

    /** Only called after the player ticked the EULA box in the UI. */
    fun acceptEula(inst: Instance) {
        dir(inst).mkdirs()
        File(dir(inst), "eula.txt").writeText("# Accepted in M3E Launcher: https://aka.ms/MinecraftEULA\neula=true\n")
    }

    /** Downloads the server and returns the command that starts it. */
    suspend fun prepare(inst: Instance, memoryMb: Int, onProgress: (Progress) -> Unit): List<String> = withContext(Dispatchers.IO) {
        val d = dir(inst).apply { mkdirs() }
        val (vanillaUrl, sha1, component) = installer.serverInfo(inst.mcVersion)
        val javaExe = java.ensureRuntime(component, onProgress).let { exe ->
            // javaw has no console on Windows; the server needs one
            File(exe.parentFile, if (Platform.os == Os.WINDOWS) "java.exe" else exe.name).takeIf { it.isFile } ?: exe
        }
        val mem = listOf("-Xmx${memoryMb}M", "-Xms${minOf(memoryMb, 1024)}M")
        when (inst.loader) {
            LoaderType.VANILLA -> {
                onProgress(Progress(tr("サーバーをダウンロード中")))
                downloader.download(DownloadTask(vanillaUrl, File(d, "server.jar"), sha1))
                listOf(javaExe.path) + mem + listOf("-jar", "server.jar", "nogui")
            }
            LoaderType.FABRIC -> {
                val loader = inst.loaderVersion ?: throw ApiException(tr("ローダーのバージョンが未設定です"))
                val installerVersion = http.get("https://meta.fabricmc.net/v2/versions/installer").body<JsonArray>()
                    .first().jsonObject["version"].let { (it as JsonPrimitive).content }
                onProgress(Progress(tr("サーバーをダウンロード中")))
                downloader.download(DownloadTask("https://meta.fabricmc.net/v2/versions/loader/${inst.mcVersion}/$loader/$installerVersion/server/jar", File(d, "fabric-server-launch.jar")))
                downloader.download(DownloadTask(vanillaUrl, File(d, "server.jar"), sha1))
                listOf(javaExe.path) + mem + listOf("-jar", "fabric-server-launch.jar", "nogui")
            }
            LoaderType.FORGE, LoaderType.NEOFORGE -> {
                val v = inst.loaderVersion ?: throw ApiException(tr("ローダーのバージョンが未設定です"))
                val marker = File(d, ".installed-${inst.loader}-$v")
                if (!marker.isFile) {
                    onProgress(Progress(tr("{0} サーバーをインストール中", inst.loader.displayName)))
                    val inst2 = File(storage.cache, "installers/${inst.loader}-${inst.mcVersion}-$v-installer.jar")
                    downloader.download(DownloadTask(loaderMeta.installerUrl(inst.loader, inst.mcVersion, v), inst2))
                    val p = ProcessBuilder(javaExe.path, "-jar", inst2.path, "--installServer", d.path).directory(d).redirectErrorStream(true).start()
                    val log = p.inputStream.bufferedReader().readText()
                    if (p.waitFor() != 0) throw ApiException(tr("サーバーのインストールに失敗しました") + "\n" + log.takeLast(1500))
                    marker.writeText(v)
                }
                val argsName = if (Platform.os == Os.WINDOWS) "win_args.txt" else "unix_args.txt"
                val args = File(d, "libraries").walkTopDown().firstOrNull { it.name == argsName }
                if (args != null) {
                    listOf(javaExe.path) + mem + listOf("@" + args.relativeTo(d).path, "nogui")
                } else {
                    val jar = d.listFiles { f -> f.name.endsWith(".jar") && "installer" !in f.name && (f.name.startsWith("forge") || f.name.startsWith("neoforge")) }?.firstOrNull()
                        ?: throw ApiException(tr("サーバーの起動ファイルが見つかりません"))
                    listOf(javaExe.path) + mem + listOf("-jar", jar.name, "nogui")
                }
            }
            LoaderType.QUILT -> throw ApiException(tr("Quilt のサーバーはまだ自動で準備できません。Fabric 版の利用を検討してください"))
        }
    }

    /** Copies the instance's server-side mods and configs into the server folder. */
    fun syncMods(inst: Instance, clientOnly: Set<String>, index: Map<String, io.github.m3e.launcher.model.InstalledContent>) {
        val src = File(storage.gameDir(inst), "mods")
        val dst = File(dir(inst), "mods").apply { mkdirs() }
        dst.listFiles { f -> f.name.endsWith(".jar") }.orEmpty().forEach { it.delete() }
        src.listFiles { f -> f.name.endsWith(".jar") }.orEmpty().forEach { f ->
            val meta = index["mods/${f.name}"]
            if (meta == null || meta.projectId !in clientOnly) f.copyTo(File(dst, f.name), overwrite = true)
        }
        File(storage.gameDir(inst), "config").takeIf { it.isDirectory }?.copyRecursively(File(dir(inst), "config"), overwrite = true)
    }

    fun start(inst: Instance, command: List<String>): Process =
        ProcessBuilder(command).directory(dir(inst)).redirectErrorStream(true).start()
}
