package io.github.m3e.launcher

import io.github.m3e.launcher.core.CrashAnalyzer
import io.github.m3e.launcher.core.CrashFix
import kotlin.test.Test
import kotlin.test.assertTrue

class CrashAnalyzerTest {
    @Test fun fabricMissingDependency() {
        val log = listOf("net.fabricmc.loader.impl.FormattedException: Mod resolution encountered an incompatible mod set!",
            "- Mod 'Sodium Extra' (sodium-extra) 0.5.0 requires any version of mod 'sodium', which is missing!")
        assertTrue(CrashAnalyzer.analyze(log, null).any { it.fix == CrashFix.InstallMod("sodium") })
    }
    @Test fun outOfMemory() {
        assertTrue(CrashAnalyzer.analyze(listOf("java.lang.OutOfMemoryError: Java heap space"), null).any { it.fix == CrashFix.MoreMemory })
    }
    @Test fun wrongJava() {
        assertTrue(CrashAnalyzer.analyze(listOf("java.lang.UnsupportedClassVersionError: x has been compiled by a more recent version"), null).any { it.fix == CrashFix.UseRecommendedJava })
    }
}
