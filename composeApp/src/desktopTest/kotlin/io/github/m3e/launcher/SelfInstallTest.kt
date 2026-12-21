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
}
