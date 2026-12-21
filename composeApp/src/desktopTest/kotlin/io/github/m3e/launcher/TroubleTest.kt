package io.github.m3e.launcher

import io.github.m3e.launcher.core.CrashFix
import io.github.m3e.launcher.core.Diagnosis
import io.github.m3e.launcher.core.ModInfo
import io.github.m3e.launcher.core.ModTrial
import io.github.m3e.launcher.core.ModTrialStore
import io.github.m3e.launcher.core.RepairPlanner
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.model.Instance
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TroubleTest {
    /** Plays the search against a game that is broken when [broken] says so. Returns the end state and the number of starts. */
    private fun search(mods: List<String>, broken: (Set<String>) -> Boolean): Pair<ModTrial, Int> {
        var t = ModTrial(ModTrial.Mode.FIND, mods)
        var starts = 0
        while (t.result == null) {
            val promised = t.roundsLeft
            t = t.answer(broken(t.switchedOn)); starts++
            assertTrue(t.roundsLeft < promised, "roundsLeft must go down")
        }
        return t to starts
    }

    @Test fun findsEveryPossibleCulprit() {
        for (n in listOf(1, 2, 3, 7, 100)) {
            val mods = List(n) { "m$it.jar" }
            for (bad in mods) {
                val (t, starts) = search(mods) { bad in it }
                assertEquals(bad, t.culprit)
                assertTrue(starts <= 8, "$n mods took $starts starts")
            }
        }
    }

    @Test fun findsOneOfTwoClashingMods() {
        val mods = List(20) { "m$it.jar" }
        for (a in mods) for (b in mods) if (a != b) {
            val (t, _) = search(mods) { a in it && b in it }
            assertTrue(t.culprit == a || t.culprit == b)
            // turning it off really helps
            assertTrue(!(a in mods - t.culprit!! && b in mods - t.culprit!!))
        }
    }

    @Test fun reportsWhenModsAreNotTheCause() {
        val (t, starts) = search(List(10) { "m$it.jar" }) { true }
        assertEquals(ModTrial.Result.NOT_MODS, t.result)
        assertNull(t.culprit)
        assertEquals(1, starts)
    }

    @Test fun neverStartsAModWithoutItsDependency() {
        fun info(id: String, vararg needs: String) = "$id.jar" to ModInfo(File("$id.jar"), setOf(id), needs.toSet(), null)
        val mods = listOf(info("a", "lib"), info("b", "a"), info("c"), info("lib", "minecraft"), "plain.jar" to null, info("x", "y"), info("y", "x"))
        val order = ModTrial.dependenciesFirst(mods)
        assertEquals(mods.map { it.first }.toSet(), order.toSet())
        assertTrue(order.indexOf("lib.jar") < order.indexOf("a.jar") && order.indexOf("a.jar") < order.indexOf("b.jar"))
        for (bad in order) search(order) { on ->
            assertTrue("a.jar" !in on || "lib.jar" in on); assertTrue("b.jar" !in on || "a.jar" in on)
            bad in on
        }
    }

    private fun jar(dir: File, id: String, vararg needs: String) = File(dir, "$id.jar").also { f ->
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("fabric.mod.json"))
            z.write("""{"id":"$id","version":"1","depends":{${needs.joinToString { "\"$it\":\"*\"" }}}}""".toByteArray())
        }
    }

    @Test fun switchesModsAndPutsThemBack() {
        val storage = Storage(Files.createTempDirectory("trial").toFile())
        val inst = Instance("i", "I", "1.21.1").also(storage::saveInstance)
        val mods = File(storage.gameDir(inst), "mods").apply { mkdirs() }
        jar(mods, "lib"); jar(mods, "a", "lib"); jar(mods, "b", "a"); jar(mods, "c")
        File(mods, "old.jar.disabled").writeText("was off before")
        val before = mods.list()!!.toSet()
        val store = ModTrialStore(storage)
        val trial = ModTrial.begin(ModTrial.Mode.FIND, mods)
        store.apply("i", mods, trial)
        assertTrue(mods.list()!!.all { it.endsWith(".disabled") }, "the first round has no mods")
        assertEquals(trial, ModTrialStore(storage).load("i"), "survives closing the launcher")
        assertEquals(listOf("a.jar", "b.jar"), ModTrial.dependents(mods, "lib.jar").sorted())
        store.restore("i", mods, trial)
        assertEquals(before, mods.list()!!.toSet())
        assertNull(store.load("i"))
    }

    @Test fun repairPlanDoesNotRepeatItself() {
        val found = listOf(Diagnosis("m", "", CrashFix.InstallMod("lib")), Diagnosis("j", "", CrashFix.UseRecommendedJava), Diagnosis("o", "", CrashFix.OpenModsFolder))
        val first = RepairPlanner.plan(found, emptySet(), hasSnapshot = true, customJava = true)
        assertEquals(listOf(CrashFix.UseRecommendedJava, CrashFix.InstallMod("lib")), first)
        assertEquals(listOf<CrashFix>(CrashFix.InstallMod("lib")), RepairPlanner.plan(found, emptySet(), hasSnapshot = true, customJava = false))
        assertEquals(listOf<CrashFix>(CrashFix.RollbackMods), RepairPlanner.plan(found, first.toSet(), hasSnapshot = true, customJava = true))
        assertEquals(emptyList(), RepairPlanner.plan(found, first.toSet() + CrashFix.RollbackMods, hasSnapshot = true, customJava = true))
        assertEquals(emptyList(), RepairPlanner.plan(found, first.toSet(), hasSnapshot = false, customJava = true))
    }
}
