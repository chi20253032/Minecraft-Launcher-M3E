package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.AppJson
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Mods switched off for a while: for one safe-mode start, or while looking for the mod that breaks the game.
 * It is saved next to the instance, so the original state comes back even if the launcher is closed in between.
 *
 * The search keeps one rule: [good] alone works, [good] + [suspects] does not. Each round tries [good] + the first half
 * of [suspects]. This also ends at the right mod when two mods only clash with each other. [enabled] lists dependencies
 * before the mods that need them, so a half never lacks a dependency.
 */
@Serializable
data class ModTrial(
    val mode: Mode,
    /** Names of the mods that were on before, dependencies first. */
    val enabled: List<String>,
    val good: List<String> = emptyList(),
    val suspects: List<String> = enabled,
    /** Added to [good] in the current round. Empty in the first round, which checks the game without mods. */
    val testing: List<String> = emptyList(),
    val round: Int = 1,
    val result: Result? = null,
) {
    @Serializable enum class Mode { SAFE, FIND }
    @Serializable enum class Result { FOUND, NOT_MODS }

    val switchedOn: Set<String> get() = (good + testing).toSet()
    val culprit: String? get() = suspects.singleOrNull().takeIf { result == Result.FOUND }

    /** Starts still needed at most, including the current one. */
    val roundsLeft: Int get() {
        if (result != null) return 0
        val halvings = 32 - (suspects.size - 1).coerceAtLeast(0).countLeadingZeroBits()
        return if (round == 1) halvings + 1 else halvings
    }

    /** The trial after learning whether the problem happened in this round. */
    fun answer(problem: Boolean): ModTrial {
        check(mode == Mode.FIND && result == null)
        if (round == 1 && problem) return copy(result = Result.NOT_MODS)
        val newGood = if (problem) good else good + testing
        val left = when { round == 1 -> suspects; problem -> testing; else -> suspects - testing.toSet() }
        return if (left.size <= 1) copy(good = newGood, suspects = left, testing = emptyList(), result = Result.FOUND)
        else copy(good = newGood, suspects = left, testing = left.take(left.size / 2), round = round + 1)
    }

    companion object {
        /** A trial for everything that is on in [modsDir]. */
        fun begin(mode: Mode, modsDir: File): ModTrial {
            val jars = modsDir.listFiles { f -> f.isFile && f.name.endsWith(".jar") }.orEmpty().sortedBy { it.name.lowercase() }
            return ModTrial(mode, dependenciesFirst(jars.map { it.name to ModMetadata.read(it) }))
        }

        internal fun dependenciesFirst(mods: List<Pair<String, ModInfo?>>): List<String> {
            val provider = mods.flatMap { (name, info) -> info?.ids.orEmpty().map { it to name } }.toMap()
            val requires = mods.associate { (name, info) -> name to info?.requires.orEmpty().mapNotNull(provider::get) }
            val out = LinkedHashSet<String>()
            val open = HashSet<String>()
            fun visit(name: String) {
                if (name in out || !open.add(name)) return // done, or a dependency circle
                requires[name].orEmpty().forEach(::visit)
                out += name
            }
            mods.forEach { visit(it.first) }
            return out.toList()
        }

        /** Mods that need [name], directly or through another mod: they have to be off as well. */
        fun dependents(modsDir: File, name: String): List<String> {
            val infos = modsDir.listFiles { f -> f.name.endsWith(".jar") || f.name.endsWith(".jar.disabled") }.orEmpty()
                .mapNotNull { f -> ModMetadata.read(f)?.let { f.name.removeSuffix(".disabled") to it } }
            val off = linkedSetOf(name)
            do {
                val gone = infos.filter { it.first in off }.flatMap { it.second.ids }.toSet() -
                    infos.filter { it.first !in off }.flatMap { it.second.ids }.toSet()
                val more = infos.filter { (n, i) -> n !in off && i.requires.any { it in gone } }.map { it.first }
            } while (off.addAll(more))
            return (off - name).toList()
        }
    }
}

/** Keeps the [ModTrial] of an instance on disk and switches its mods. */
class ModTrialStore(private val storage: Storage) {
    private fun file(id: String) = File(storage.instanceDir(id), "mod-trial.json")

    fun load(id: String): ModTrial? = file(id).takeIf { it.isFile }
        ?.let { f -> runCatching { AppJson.decodeFromString(ModTrial.serializer(), f.readText()) }.getOrNull() }

    /** Saves first and switches afterwards: a crash in between can then always be undone. */
    fun apply(id: String, modsDir: File, trial: ModTrial) {
        val tmp = File(file(id).path + ".tmp")
        tmp.writeText(AppJson.encodeToString(ModTrial.serializer(), trial))
        Files.move(tmp.toPath(), file(id).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        switch(modsDir, trial.enabled, trial.switchedOn)
    }

    /** Turns the original mods back on, except [without]. */
    fun restore(id: String, modsDir: File, trial: ModTrial, without: Set<String> = emptySet()) {
        switch(modsDir, trial.enabled, trial.enabled.toSet() - without)
        file(id).delete()
    }

    private fun switch(modsDir: File, names: List<String>, on: Set<String>) {
        for (name in names) {
            val active = File(modsDir, name)
            val off = File(modsDir, "$name.disabled")
            val (from, to) = if (name in on) off to active else active to off
            if (!from.isFile || to.exists()) continue
            try { Files.move(from.toPath(), to.toPath()) } catch (e: IOException) {
                throw IOException(tr("「{0}」を切り替えられません。ゲームを終了してからやり直してください", name), e)
            }
        }
    }
}
