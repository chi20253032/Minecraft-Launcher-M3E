package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.api.USER_AGENT
import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.Settings
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/** Builds the command line exactly as described by the version JSON and starts the game. */
class GameLauncher(private val storage: Storage) {

    fun buildCommand(inst: Instance, v: ResolvedVersion, account: Account, settings: Settings): List<String> {
        val gameDir = storage.gameDir(inst)
        val javaExe = inst.javaPath?.let(::File)?.takeIf { it.isFile } ?: v.java
        val vars = mapOf(
            "auth_player_name" to account.name,
            "version_name" to v.id,
            "game_directory" to gameDir.path,
            "assets_root" to storage.assets.path,
            "game_assets" to v.gameAssetsDir.path,
            "assets_index_name" to v.assetIndex,
            "auth_uuid" to account.uuid,
            "auth_access_token" to account.accessToken,
            "auth_session" to "token:${account.accessToken}:${account.uuid}",
            "clientid" to "",
            "auth_xuid" to "0",
            "user_type" to "msa",
            "user_properties" to "{}",
            "version_type" to (v.json.str("type") ?: "release"),
            "natives_directory" to v.nativesDir.path,
            "launcher_name" to "M3ELauncher",
            "launcher_version" to USER_AGENT.substringAfter('/'),
            "classpath" to v.classpath.joinToString(Platform.classpathSeparator) { it.path },
            "classpath_separator" to Platform.classpathSeparator,
            "library_directory" to storage.libraries.path,
            "resolution_width" to settings.windowWidth.toString(),
            "resolution_height" to settings.windowHeight.toString(),
        )
        fun sub(s: String) = Regex("\\$\\{([a-zA-Z_]+)}").replace(s) { vars[it.groupValues[1]] ?: it.value }

        val args = v.json.obj("arguments")
        val jvm = if (args?.arr("jvm") != null) flattenArgs(args.arr("jvm")) else listOf(
            "-Djava.library.path=\${natives_directory}", "-cp", "\${classpath}",
        )
        val game = if (args?.arr("game") != null) flattenArgs(args.arr("game"))
        else (v.json["minecraftArguments"] as? JsonPrimitive)?.content.orEmpty().split(' ').filter { it.isNotBlank() } +
            listOf("--width", "\${resolution_width}", "--height", "\${resolution_height}")

        val mem = inst.memoryMb ?: settings.defaultMemoryMb
        return buildList {
            add(javaExe.path)
            add("-Xmx${mem}M")
            add("-Xms${minOf(mem, 512)}M")
            if (Platform.os == Os.MAC && args?.arr("jvm") == null) add("-XstartOnFirstThread")
            v.loggingArg?.let(::add)
            addAll(inst.jvmArgs.split(' ').filter { it.isNotBlank() })
            addAll(jvm.map(::sub))
            add(v.json.str("mainClass")!!)
            addAll(game.map(::sub))
        }.distinctAdjacentFlags()
    }

    fun start(inst: Instance, command: List<String>): Process =
        ProcessBuilder(command).directory(storage.gameDir(inst)).redirectErrorStream(true).start()

    /** Avoid passing the same standalone flag twice when the JSON already includes it. */
    private fun List<String>.distinctAdjacentFlags(): List<String> {
        val out = ArrayList<String>(size)
        for (a in this) if (!(a == "-XstartOnFirstThread" && a in out)) out += a
        return out
    }

    /** Hides the access token in anything we show or log. */
    fun redact(cmd: List<String>, account: Account) = cmd.map { if (account.accessToken.isNotEmpty()) it.replace(account.accessToken, "********") else it }
}
