package io.github.m3e.launcher

import io.github.m3e.launcher.core.SelfInstall
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Installing and uninstalling must never touch files that are not the launcher's. */
class SelfInstallTest {
    private fun app(root: File, text: String) = SelfInstall.exeIn(root).apply { parentFile.mkdirs() }.writeText(text)

    @Test fun usedFolderGetsItsOwnSubfolder() {
        val games = Files.createTempDirectory("games").toFile()
        assertEquals(games.absoluteFile, SelfInstall.targetFor(games)) // empty: used as it is
        File(games, "other-game.txt").writeText("mine")
        assertEquals(games.absoluteFile, SelfInstall.targetFor(games).parentFile)
        val installed = File(games, "installed").apply { app(this, "x"); File(this, "note.txt").writeText("n") }
        assertEquals(installed.absoluteFile, SelfInstall.targetFor(installed)) // an existing install is updated
        games.deleteRecursively()
    }

    @Test fun reinstallAndUninstallKeepOtherFiles() {
        val tmp = Files.createTempDirectory("self").toFile()
        val src = File(tmp, "src").apply { app(this, "new") }
        val dir = File(tmp, "dir").apply { app(this, "old"); File(this, "save.dat").writeText("precious") }
        SelfInstall.copyApp(src, dir) { _, _ -> }
        assertEquals("new", SelfInstall.exeIn(dir).readText())
        SelfInstall.deleteOwned(dir)
        assertFalse(SelfInstall.exeIn(dir).exists())
        assertEquals("precious", File(dir, "save.dat").readText())
        File(dir, "save.dat").delete(); app(dir, "x")
        SelfInstall.deleteOwned(dir)
        assertTrue(!dir.exists())
        tmp.deleteRecursively()
    }

    /** An instance linked from another launcher must be unlinked, not wiped (macOS and Linux). */
    @Test fun deletingALinkedInstanceKeepsTheOriginal() {
        val tmp = Files.createTempDirectory("link").toFile()
        val original = File(tmp, "prism/saves").apply { mkdirs() }
        File(original, "level.dat").writeText("world")
        val storage = io.github.m3e.launcher.core.Storage(File(tmp, "data"))
        val inst = io.github.m3e.launcher.model.Instance("linked", "Linked", "1.21.1")
        storage.saveInstance(inst)
        try { Files.createSymbolicLink(File(storage.instanceDir("linked"), "minecraft").toPath(), original.parentFile.toPath()) }
        catch (_: java.io.IOException) { return } // Windows without the right to create links
        storage.deleteInstance("linked")
        assertFalse(storage.instanceDir("linked").exists())
        assertEquals("world", File(original, "level.dat").readText())
        tmp.deleteRecursively()
    }

    @Test fun readsTheInstallFolderFromARegistryExport() {
        val reg = "Windows Registry Editor Version 5.00\r\n\r\n[HKEY_CURRENT_USER\\Software]\r\n\"DisplayName\"=\"M3E Launcher\"\r\n" +
            "\"InstallLocation\"=\"C:\\\\Users\\\\太郎\\\\M3E Launcher\"\r\n"
        assertEquals("C:\\Users\\太郎\\M3E Launcher", SelfInstall.regValue(reg, "InstallLocation"))
        assertEquals(null, SelfInstall.regValue("", "InstallLocation"))
    }
}
