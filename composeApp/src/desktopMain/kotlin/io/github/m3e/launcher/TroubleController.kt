package io.github.m3e.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.m3e.launcher.api.ApiException
import io.github.m3e.launcher.api.ContentKind
import io.github.m3e.launcher.api.VersionPicker
import io.github.m3e.launcher.core.CrashFix
import io.github.m3e.launcher.core.Diagnosis
import io.github.m3e.launcher.core.Log
import io.github.m3e.launcher.core.ModMetadata
import io.github.m3e.launcher.core.ModTrial
import io.github.m3e.launcher.core.ModTrialStore
import io.github.m3e.launcher.core.Progress
import io.github.m3e.launcher.core.RepairPlanner
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Instance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Repairs broken instances: fixes from the crash analysis, safe-mode starts and the search for the mod at fault. */
class TroubleController(private val app: AppState) {
    private val store = ModTrialStore(app.storage)

    /** Running searches by instance id. */
    val searches = mutableStateMapOf<String, ModTrial>()
    /** Instance whose search dialog is open. */
    var openSearch by mutableStateOf<String?>(null)
    /** Fixes already applied since the instance last ended normally. */
    private val done = HashMap<String, Set<CrashFix>>()

    init {
        // The launcher was closed during a safe-mode start: turn the mods back on. A search continues where it was.
        for (inst in app.instances) store.load(inst.id)?.let { t ->
            if (t.mode == ModTrial.Mode.FIND) searches[inst.id] = t
            else runCatching { store.restore(inst.id, modsDir(inst), t) }.onFailure { Log.e("restoring mods of ${inst.id}", it) }
        }
    }

    private fun modsDir(inst: Instance) = File(app.storage.gameDir(inst), "mods")
    private fun idle(inst: Instance) = !app.running.containsKey(inst.id) && !app.progress.containsKey(inst.id) && !app.progress.containsKey(key(inst))
    private fun key(inst: Instance) = "mods:${inst.id}"
    fun hasMods(inst: Instance) = modsDir(inst).listFiles().orEmpty().any { it.name.endsWith(".jar") }

    /** Starts without mods could damage a world that uses them, so every world is backed up first. */
    private suspend fun backUpWorlds(inst: Instance) {
        app.progress[key(inst)] = Progress(tr("ワールドをバックアップ中"))
        withContext(Dispatchers.IO) { app.tools.backupAll(inst, app.settings.backupKeep) }
    }

    // ------------------------------------------------------------ safe mode

    /** Starts once with every mod off. They are on again when the game ends. */
    fun safeMode(inst: Instance) {
        if (!idle(inst) || searches.containsKey(inst.id)) return
        app.guarded(key(inst)) {
            backUpWorlds(inst)
            val trial = withContext(Dispatchers.IO) { ModTrial.begin(ModTrial.Mode.SAFE, modsDir(inst)).also { store.apply(inst.id, modsDir(inst), it) } }
            fun restore() = runCatching { store.restore(inst.id, modsDir(inst), trial) }.onFailure { app.errorDialog = it.message }
            app.progress.remove(key(inst))
            val start = app.play(inst, GameRun(checkMods = false) { restore(); app.notify(tr("Mod を元の状態に戻しました")) })
            // Not started (offline, sign-in failed, cancelled …): nothing will call the line above
            if (start == null) restore() else start.invokeOnCompletion { if (!app.running.containsKey(inst.id)) restore() }
        }
    }

    // ------------------------------------------------------------ search for the mod at fault

    fun startSearch(inst: Instance) {
        app.crashDialog = null
        openSearch = inst.id
        if (!idle(inst) || searches.containsKey(inst.id)) return
        app.guarded(key(inst)) {
            backUpWorlds(inst)
            searches[inst.id] = withContext(Dispatchers.IO) { ModTrial.begin(ModTrial.Mode.FIND, modsDir(inst)).also { store.apply(inst.id, modsDir(inst), it) } }
            app.progress.remove(key(inst))
            launchRound(inst)
        }
    }

    /** Starts the game with the mods of the current round. A crash answers the round by itself. */
    fun launchRound(inst: Instance) {
        if (searches[inst.id]?.result != null) return
        app.play(inst, GameRun(checkMods = false) { crashed -> if (crashed) answer(inst, problem = true) })
    }

    /** The player's (or the crash's) verdict on this round. Goes on with the next round right away. */
    fun answer(inst: Instance, problem: Boolean) {
        val next = searches[inst.id]?.takeIf { it.result == null }?.answer(problem) ?: return
        app.guarded(key(inst)) {
            withContext(Dispatchers.IO) {
                app.running[inst.id]?.let { p -> app.kill(inst); p.waitFor() }
                store.apply(inst.id, modsDir(inst), next)
            }
            // The reader of the old game's output clears "running" a moment after the process ends
            while (app.running.containsKey(inst.id)) kotlinx.coroutines.delay(50)
            searches[inst.id] = next
            openSearch = inst.id
            app.progress.remove(key(inst))
            launchRound(inst)
        }
    }

    fun dependentsOf(inst: Instance, mod: String) = ModTrial.dependents(modsDir(inst), mod)

    /** Ends the search and turns every mod back on, except [without]. */
    fun endSearch(inst: Instance, without: List<String> = emptyList()) {
        val trial = searches[inst.id] ?: return
        openSearch = null
        app.guarded(key(inst)) {
            withContext(Dispatchers.IO) {
                app.running[inst.id]?.let { p -> app.kill(inst); p.waitFor() }
                store.restore(inst.id, modsDir(inst), trial, without.toSet())
            }
            searches.remove(inst.id)
            app.notify(if (without.isEmpty()) tr("Mod を元の状態に戻しました") else tr("{0} 件の Mod を無効にしました", without.size))
        }
    }

    // ------------------------------------------------------------ one-click repair

    /** What [repair] would do now, for the button in the crash dialog. */
    fun plan(inst: Instance, found: List<Diagnosis>): List<CrashFix> =
        RepairPlanner.plan(found, done[inst.id].orEmpty(), hasSnapshot = app.mods.previousSnapshot(inst) != null, customJava = inst.javaPath != null)

    fun forget(inst: Instance) { done.remove(inst.id) }

    /** Applies the plan and starts the game again. If it still crashes, the next plan leaves these fixes out. */
    @Suppress("TooGenericExceptionCaught") // one failed fix must not stop the others
    fun repair(inst: Instance, plan: List<CrashFix>) {
        if (!idle(inst)) return
        app.crashDialog = null
        app.guarded(key(inst)) {
            if (plan.any { it is CrashFix.InstallMod }) withContext(Dispatchers.IO) { app.mods.snapshot(inst, "before repair") }
            val failed = mutableListOf<String>()
            plan.forEachIndexed { i, fix ->
                app.progress[key(inst)] = Progress(tr("修理中"), i + 1, plan.size)
                try { apply(app.instance(inst.id) ?: inst, fix) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    Log.e("repair $fix", e)
                    failed += e.message ?: e.toString()
                }
            }
            done[inst.id] = done[inst.id].orEmpty() + plan
            if (failed.isNotEmpty()) app.errorDialog = tr("直せなかった項目があります:") + "\n" + failed.joinToString("\n")
            if (failed.size < plan.size) {
                app.progress.remove(key(inst))
                app.play(app.instance(inst.id) ?: inst)
            }
        }
    }

    private suspend fun apply(inst: Instance, fix: CrashFix) {
        when (fix) {
            is CrashFix.InstallMod -> addMod(inst, fix.modId)
            CrashFix.Repair -> app.saveInstance(app.installer.install(inst, repair = true) { app.progress[key(inst)] = it }.first)
            CrashFix.RollbackMods -> withContext(Dispatchers.IO) { app.mods.previousSnapshot(inst)?.let { app.mods.rollback(inst, it) } }
            CrashFix.MoreMemory -> app.addMemory(inst)
            CrashFix.UseRecommendedJava -> app.saveInstance(inst.copy(javaPath = null))
            CrashFix.OpenModsFolder, CrashFix.LaunchAnyway -> Unit
        }
    }

    /** Turns on a switched-off copy of the mod if there is one, otherwise downloads it. */
    private suspend fun addMod(inst: Instance, id: String) {
        val local = withContext(Dispatchers.IO) {
            app.mods.list(inst, ContentKind.MOD).firstOrNull { c -> !c.enabled && ModMetadata.read(c.file)?.ids.orEmpty().contains(id) }
        }
        if (local != null) { app.mods.setEnabled(inst, local, true); return }
        val hit = app.modrinth.project(id) ?: throw ApiException(tr("「{0}」が Modrinth で見つかりません", id))
        val file = VersionPicker.recommended(app.modrinth.versions(hit.id, inst.mcVersion, inst.loader), inst.mcVersion)
            ?: throw ApiException(tr("{0} に対応するバージョンがありません", hit.title))
        app.mods.install(inst, file, ContentKind.MOD, hit.title)
    }
}
