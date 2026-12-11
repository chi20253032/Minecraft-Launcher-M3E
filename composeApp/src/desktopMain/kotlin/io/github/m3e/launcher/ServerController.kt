package io.github.m3e.launcher

import androidx.compose.runtime.mutableStateMapOf
import io.github.m3e.launcher.api.AuthMethod
import io.github.m3e.launcher.api.ContentKind
import io.github.m3e.launcher.core.Progress
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Multiplayer server list, status ping and the local server runner. */
class ServerController(private val app: AppState) {
    private val scope get() = app.scope
    private val storage get() = app.storage
    private val progress get() = app.progress
    private val settings get() = app.settings
    private fun guarded(key: String?, block: suspend () -> Unit) = app.guarded(key, block)
    private fun notify(msg: String) = app.notify(msg)

    private val localServer = io.github.m3e.launcher.core.LocalServer(app.storage, app.http, app.installer, app.java, app.downloader, app.loaderMeta)
    val serverProcs = mutableStateMapOf<String, Process>()
    val serverLogs = mutableStateMapOf<String, List<String>>()
    fun serverDir(inst: Instance) = localServer.dir(inst)
    fun serverEulaAccepted(inst: Instance) = localServer.eulaAccepted(inst)

    fun startServer(inst: Instance, eulaTicked: Boolean, memoryMb: Int, syncMods: Boolean) {
        if (serverProcs.containsKey(inst.id)) return
        val key = "server:${inst.id}"
        guarded(key) {
            if (!localServer.eulaAccepted(inst)) {
                if (!eulaTicked) throw io.github.m3e.launcher.api.ApiException(tr("Minecraft EULA に同意する必要があります"))
                localServer.acceptEula(inst)
            }
            val cmd = localServer.prepare(inst, memoryMb) { progress[key] = it }
            if (syncMods && inst.loader != LoaderType.VANILLA) {
                progress[key] = Progress(tr("Mod をサーバーへコピー中"))
                val idx = app.mods.index(inst)
                val clientOnly = runCatching { app.modrinth.serverSides(idx.values.filter { it.provider == "modrinth" }.map { it.projectId }) }
                    .getOrDefault(emptyMap()).filterValues { it == "unsupported" }.keys
                withContext(Dispatchers.IO) { localServer.syncMods(inst, clientOnly, idx) }
            }
            val proc = withContext(Dispatchers.IO) { localServer.start(inst, cmd) }
            serverProcs[inst.id] = proc
            serverLogs[inst.id] = listOf("> " + cmd.joinToString(" "))
            progress.remove(key)
            scope.launch(Dispatchers.IO) {
                val buf = ArrayList<String>(); var last = 0L
                proc.inputStream.bufferedReader().useLines { lines ->
                    for (l in lines) {
                        buf += l
                        val now = System.currentTimeMillis()
                        if (now - last > 250) { serverLogs[inst.id] = (serverLogs[inst.id].orEmpty() + buf).takeLast(3000); buf.clear(); last = now }
                    }
                }
                serverLogs[inst.id] = (serverLogs[inst.id].orEmpty() + buf + tr("— サーバーが停止しました (exit {0})", proc.waitFor())).takeLast(3000)
                serverProcs.remove(inst.id)
            }
        }
    }

    fun serverCommand(inst: Instance, command: String) {
        val p = serverProcs[inst.id] ?: return
        scope.launch(Dispatchers.IO) { runCatching { p.outputStream.write((command.trim() + "\n").toByteArray()); p.outputStream.flush() } }
        serverLogs[inst.id] = serverLogs[inst.id].orEmpty() + "> $command"
    }

    fun stopServer(inst: Instance) {
        serverCommand(inst, "stop")
        val p = serverProcs[inst.id] ?: return
        scope.launch(Dispatchers.IO) { if (!p.waitFor(30, TimeUnit.SECONDS)) p.destroyForcibly() }
    }

    fun serverList(inst: Instance) = io.github.m3e.launcher.core.ServersDat.read(storage.gameDir(inst))
    fun saveServerList(inst: Instance, list: List<io.github.m3e.launcher.core.ServerEntry>) = io.github.m3e.launcher.core.ServersDat.write(storage.gameDir(inst), list)

    /** Launches straight into a server (quick play) without changing the instance's saved setting. */
    fun joinServer(inst: Instance, address: String) = app.play(inst.copy(quickPlay = "server:$address"))

}
