package io.github.m3e.launcher

import io.github.m3e.launcher.api.CurseForgeApi
import io.github.m3e.launcher.api.launcherDefaults
import io.github.m3e.launcher.core.Downloader
import io.github.m3e.launcher.core.Importer
import io.github.m3e.launcher.core.ModpackManager
import io.github.m3e.launcher.core.SourceLauncher
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.model.LoaderType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImportAndModpackTest {
    private val tmp = Files.createTempDirectory("m3e").toFile()
    private val storage = Storage(File(tmp, "launcher"))

    @Test fun prismInstanceIsDetectedAndCopied() = runTest {
        val prism = File(tmp, "prism")
        val inst = File(prism, "instances/MyPack").apply { mkdirs() }
        File(inst, "instance.cfg").writeText("InstanceType=OneSix\nname=My Pack\n")
        File(inst, "mmc-pack.json").writeText("""{"components":[{"uid":"net.minecraft","version":"1.20.1"},{"uid":"net.fabricmc.fabric-loader","version":"0.15.11"}]}""")
        File(inst, ".minecraft/mods").mkdirs(); File(inst, ".minecraft/mods/sodium.jar").writeText("jar")
        File(inst, ".minecraft/saves/World1").mkdirs(); File(inst, ".minecraft/saves/World1/level.dat").writeText("x")

        val importer = Importer(storage)
        val found = importer.scan(SourceLauncher.PRISM, prism)
        assertEquals(1, found.size)
        val c = found.single()
        assertEquals("My Pack", c.name); assertEquals("1.20.1", c.mcVersion); assertEquals(LoaderType.FABRIC, c.loader); assertEquals(1, c.modCount)

        val created = importer.import(c, null, link = false)
        val gameDir = storage.gameDir(created)
        assertTrue(File(gameDir, "mods/sodium.jar").isFile)
        assertTrue(File(gameDir, "saves/World1/level.dat").isFile)
    }

    @Test fun officialLauncherProfiles() {
        val mc = File(tmp, "dotminecraft").apply { mkdirs() }
        File(mc, "launcher_profiles.json").writeText("""{"profiles":{"a":{"name":"Forge","type":"custom","lastVersionId":"1.20.1-forge-47.2.0"}}}""")
        File(mc, "launcher_accounts.json").writeText("""{"accounts":{"secret":"token"}}""")
        val c = Importer(storage).scan(SourceLauncher.OFFICIAL, mc).single()
        assertEquals(LoaderType.FORGE, c.loader); assertEquals("47.2.0", c.loaderVersion); assertEquals("1.20.1-forge-47.2.0", c.mcVersion)
    }

    @Test fun accountFilesAreNotCopied() = runTest {
        val mc = File(tmp, "dotminecraft2").apply { mkdirs() }
        File(mc, "launcher_profiles.json").writeText("""{"profiles":{"a":{"name":"V","type":"custom","lastVersionId":"1.21.1"}}}""")
        File(mc, "launcher_accounts.json").writeText("secret")
        File(mc, "options.txt").writeText("fov:1")
        val importer = Importer(storage)
        val inst = importer.import(importer.scan(SourceLauncher.OFFICIAL, mc).single(), null, link = false)
        assertTrue(File(storage.gameDir(inst), "options.txt").isFile)
        assertFalse(File(storage.gameDir(inst), "launcher_accounts.json").exists())
    }

    @Test fun mrpackImport() = runTest {
        val payload = "mod-bytes".toByteArray()
        val sha1 = java.security.MessageDigest.getInstance("SHA-1").digest(payload).joinToString("") { "%02x".format(it) }
        val http = HttpClient(MockEngine { respond(payload) }) { launcherDefaults() }
        val pack = File(tmp, "pack.mrpack")
        ZipOutputStream(pack.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("modrinth.index.json"))
            z.write("""{"formatVersion":1,"game":"minecraft","versionId":"1","name":"Test Pack",
                "files":[{"path":"mods/a.jar","hashes":{"sha1":"$sha1"},"downloads":["https://cdn.modrinth.com/a.jar"],"fileSize":9},
                         {"path":"mods/server.jar","hashes":{"sha1":"$sha1"},"env":{"client":"unsupported","server":"required"},"downloads":["https://cdn.modrinth.com/s.jar"],"fileSize":9}],
                "dependencies":{"minecraft":"1.20.1","fabric-loader":"0.15.11"}}""".toByteArray())
            z.putNextEntry(ZipEntry("overrides/config/a.toml")); z.write("x=1".toByteArray())
            z.putNextEntry(ZipEntry("overrides/../../evil.txt")); z.write("no".toByteArray())
        }
        val mm = ModpackManager(storage, Downloader(http) { 4 }) { CurseForgeApi(http, "") }
        val r = mm.import(pack) {}
        val dir = storage.gameDir(r.instance)
        assertEquals("Test Pack", r.instance.name); assertEquals(LoaderType.FABRIC, r.instance.loader); assertEquals("0.15.11", r.instance.loaderVersion)
        assertTrue(File(dir, "mods/a.jar").isFile)
        assertFalse(File(dir, "mods/server.jar").exists())
        assertEquals("x=1", File(dir, "config/a.toml").readText())
        assertFalse(File(storage.instancesDir, "evil.txt").exists())
    }
}
