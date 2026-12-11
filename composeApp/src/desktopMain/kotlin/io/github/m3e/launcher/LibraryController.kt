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

/** Favourite and recently viewed projects, and reusable mod sets. */
class LibraryController(private val app: AppState) {
    private val scope get() = app.scope
    private val storage get() = app.storage
    private val progress get() = app.progress
    private val settings get() = app.settings
    private fun guarded(key: String?, block: suspend () -> Unit) = app.guarded(key, block)
    private fun notify(msg: String) = app.notify(msg)

    fun isFavorite(hit: io.github.m3e.launcher.api.ProjectHit) = settings.favorites.any { it.id == hit.id && it.provider == hit.provider }

    fun toggleFavorite(hit: io.github.m3e.launcher.api.ProjectHit, kind: ContentKind) = app.updateSettings { s ->
        if (s.favorites.any { it.id == hit.id && it.provider == hit.provider }) s.copy(favorites = s.favorites.filterNot { it.id == hit.id && it.provider == hit.provider })
        else s.copy(favorites = listOf(hit.toSaved(kind)) + s.favorites)
    }

    internal fun rememberRecent(hit: io.github.m3e.launcher.api.ProjectHit, kind: ContentKind) = app.updateSettings { s ->
        s.copy(recent = (listOf(hit.toSaved(kind)) + s.recent.filterNot { it.id == hit.id && it.provider == hit.provider }).take(20))
    }

    private fun io.github.m3e.launcher.api.ProjectHit.toSaved(kind: ContentKind) = io.github.m3e.launcher.model.SavedProject(provider, id, title, kind.name, iconUrl)

    fun saveModSet(inst: Instance, name: String) {
        val set = io.github.m3e.launcher.model.ModSet(name.ifBlank { inst.name }, app.mods.savedProjects(inst))
        app.updateSettings { s -> s.copy(modSets = s.modSets.filterNot { it.name == set.name } + set) }
        notify(tr("Mod セット「{0}」を保存しました ({1} 件)", set.name, set.projects.size))
    }

    fun deleteModSet(set: io.github.m3e.launcher.model.ModSet) = app.updateSettings { s -> s.copy(modSets = s.modSets - set) }

    /** Installs the recommended version of every project in the set; reports the ones without a compatible version. */
    fun applyModSet(inst: Instance, set: io.github.m3e.launcher.model.ModSet) = guarded("mods:${inst.id}") {
        val missing = mutableListOf<String>()
        set.projects.forEachIndexed { i, p ->
            progress["mods:${inst.id}"] = Progress(tr("{0} をインストール中", p.title), i + 1, set.projects.size)
            val prov = app.mods.provider(p.provider)
            if (!prov.available) { missing += p.title; return@forEachIndexed }
            val f = runCatching { io.github.m3e.launcher.api.VersionPicker.recommended(prov.versions(p.id, inst.mcVersion, inst.loader), inst.mcVersion) }.getOrNull()
            if (f == null) missing += p.title else runCatching { app.mods.install(inst, f, ContentKind.MOD, p.title) }.onFailure { missing += p.title }
        }
        notify(if (missing.isEmpty()) tr("Mod セットを適用しました") else tr("対応版がなかった Mod: {0}", missing.joinToString(", ")))
    }


}
