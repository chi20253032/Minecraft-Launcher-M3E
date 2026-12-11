package io.github.m3e.launcher

import io.github.m3e.launcher.core.InstanceTools
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.core.FileSecretStore
import io.github.m3e.launcher.model.Instance
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InstanceToolsTest {
    private val root = Files.createTempDirectory("m3e-tools").toFile()
    private val storage = Storage(root, FileSecretStore(root))
    private val tools = InstanceTools(storage)

    @Test fun backupRestoreAndDuplicate() {
        val inst = Instance("a", "A", "1.21.1").also(storage::saveInstance)
        val world = File(storage.gameDir(inst), "saves/My World").apply { mkdirs() }
        File(world, "level.dat").writeText("lvl")
        File(world, "region/r.0.0.mca").apply { parentFile.mkdirs(); writeText("data") }
        val zip = tools.backupWorld(inst, world)
        assertTrue(zip.isFile)
        world.deleteRecursively()
        val restored = tools.restore(inst, zip)
        assertEquals("My World", restored.name)
        assertEquals("data", File(restored, "region/r.0.0.mca").readText())

        val copy = tools.duplicate(inst, "A2")
        assertTrue(File(storage.gameDir(copy), "saves/My World/level.dat").isFile)
    }

    @Test fun quickPlayArgs() {
        assertEquals(listOf("--quickPlayMultiplayer", "mc.example.com"), tools.quickPlayArgs(Instance("a", "A", "1.21.1", quickPlay = "server:mc.example.com")))
        assertEquals(listOf("--server", "h", "--port", "25566"), tools.quickPlayArgs(Instance("a", "A", "1.12.2", quickPlay = "server:h:25566")))
        assertEquals(listOf("--quickPlaySingleplayer", "W"), tools.quickPlayArgs(Instance("a", "A", "26.1", quickPlay = "world:W")))
        assertTrue(tools.quickPlayArgs(Instance("a", "A", "1.16.5", quickPlay = "world:W")).isEmpty())
    }
}
