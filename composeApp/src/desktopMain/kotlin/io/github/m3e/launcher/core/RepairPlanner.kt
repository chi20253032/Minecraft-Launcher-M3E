package io.github.m3e.launcher.core

/** Decides what "fix it for me" does after a crash. */
object RepairPlanner {
    /**
     * Fixes to apply now, in order. Fixes in [done] were already tried for this problem and are not repeated;
     * when nothing else is left, going back to the mods of the last snapshot is suggested.
     */
    fun plan(found: List<Diagnosis>, done: Set<CrashFix>, hasSnapshot: Boolean, customJava: Boolean): List<CrashFix> {
        val direct = found.mapNotNull { it.fix }.distinct().filter { f ->
            when (f) {
                is CrashFix.InstallMod, CrashFix.MoreMemory, CrashFix.Repair -> true
                CrashFix.UseRecommendedJava -> customJava
                else -> false
            }
        }.filter { it !in done }.sortedBy { order(it) }
        return direct.ifEmpty { if (hasSnapshot && CrashFix.RollbackMods !in done) listOf(CrashFix.RollbackMods) else emptyList() }
    }

    private fun order(f: CrashFix) = when (f) { CrashFix.UseRecommendedJava -> 0; CrashFix.MoreMemory -> 1; is CrashFix.InstallMod -> 2; else -> 3 }
}
