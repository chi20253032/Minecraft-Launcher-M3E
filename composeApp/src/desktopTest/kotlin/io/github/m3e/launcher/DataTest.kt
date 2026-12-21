package io.github.m3e.launcher

import io.github.m3e.launcher.core.FullBackup
import io.github.m3e.launcher.core.PlayLog
import io.github.m3e.launcher.core.PlaySession
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.core.StorageCleaner
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import io.github.m3e.launcher.model.Settings
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DataTest {
    private fun storage() = Storage(Files.createTempDirectory("m3e-data").toFile())
    private fun File.put(text: String) = apply { parentFile.mkdirs(); writeText(text) }

    @Test fun backupMovesInstancesButNoSecrets() {
        val from = storage()
        val inst = Instance("sky", "Skyblock", "1.20.1", LoaderType.FORGE, "47.2.0", installedVersionId = "x", javaPath = "/nowhere/java", playTimeMs = 5)
        from.saveInstance(inst)
        val game = from.gameDir(inst)
        File(game, "saves/World/level.dat").put("level"); File(game, "mods/a.jar").put("jar"); File(game, "saves/World/session.lock").put("x")
        File(game, "launcher_accounts.json").put("SECRET-token"); File(game, "logs/latest.log").put("SECRET-log")
        File(from.instanceDir("sky"), "backups/World_1.zip").put("old")
        File(from.root, "accounts.json").put("SECRET-account")
        PlayLog(File(from.root, FullBackup.PLAY_LOG)).add(PlaySession("sky", "Skyblock", 1000, 60_000))
        val settings = Settings(msaClientId = "SECRET-client", curseForgeApiKey = "SECRET-key", selectedAccount = "SECRET-uuid", defaultMemoryMb = 9000)
        val zip = File(from.root, "out.zip")
        FullBackup(from).create(zip, listOf(inst), settings, worldBackups = false) { _, _ -> }
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }
            assertFalse(names.any { "accounts" in it || "logs/" in it || "backups/" in it || "session.lock" in it }, names.toString())
            z.entries().toList().forEach { e -> assertFalse("SECRET" in z.getInputStream(e).reader().readText(), e.name) }
        }

        val to = storage()
        val existing = Instance("sky", "Mine", "1.21.1").also(to::saveInstance)
        File(to.gameDir(existing), "saves/Mine/level.dat").put("mine")
        val r = FullBackup(to).restore(zip) { _, _ -> }
        val got = r.instances.single()
        assertEquals("sky-2", got.id); assertEquals("Skyblock", got.name); assertEquals(5, got.playTimeMs)
        assertEquals(null, got.installedVersionId); assertEquals(null, got.javaPath)
        assertEquals("level", File(to.gameDir(got), "saves/World/level.dat").readText())
        assertEquals("mine", File(to.gameDir(existing), "saves/Mine/level.dat").readText())
        assertEquals("sky-2", r.sessions.single().instance)
        assertEquals(2, to.loadInstances().size)
        val merged = FullBackup.merged(Settings(curseForgeApiKey = "mine", selectedAccount = "me"), r.settings!!)
        assertEquals("mine", merged.curseForgeApiKey); assertEquals("me", merged.selectedAccount); assertEquals(9000, merged.defaultMemoryMb)
    }

    @Test fun badBackupsAreRefused() {
        val s = storage()
        val zip = File(s.root, "evil.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("m3e-backup.json")); z.write("{\"format\":1}".toByteArray())
            z.putNextEntry(ZipEntry("instances/../../evil.txt")); z.write("x".toByteArray())
        }
        assertFailsWith<IllegalArgumentException> { FullBackup(s).restore(zip) { _, _ -> } }
        assertFalse(File(s.root, "evil.txt").exists() || File(s.root.parentFile, "evil.txt").exists())
        assertFailsWith<IllegalArgumentException> { FullBackup(s).info(File(s.root, "text.zip").put("not a zip")) }
        assertTrue(s.loadInstances().isEmpty() && s.instancesDir.list()!!.isEmpty())
    }

    @Test fun cleanerListsOnlyUnusedFiles() {
        val s = storage()
        fun version(id: String, json: String) = File(s.versions, "$id/$id.json").put(json)
        version("1.21.1", """{"id":"1.21.1","javaVersion":{"component":"java-runtime-delta"}}""")
        version("fabric-1.21.1", """{"id":"fabric-1.21.1","inheritsFrom":"1.21.1"}""")
        version("1.8.9", """{"id":"1.8.9"}""")
        listOf("java-runtime-delta", "jre-legacy", "java-custom").forEach { File(s.runtimes, "$it/bin/java").put("java") }
        File(s.cache, "modpacks/p.zip").put("zip"); File(s.cache, "version_manifest_v2.json").put("{}")
        val inst = Instance("a", "A", "1.21.1", LoaderType.FABRIC, "0.16", installedVersionId = "fabric-1.21.1", javaPath = File(s.runtimes, "java-custom/bin/java").path)
        val cleaner = StorageCleaner(s)
        val found = cleaner.scan(listOf(inst))
        assertEquals(setOf("1.8.9", "jre-legacy", "modpacks"), found.map { it.dir.name }.toSet())
        assertTrue(cleaner.delete(found) > 0)
        assertTrue(cleaner.scan(listOf(inst)).isEmpty())
        assertTrue(File(s.versions, "1.21.1/1.21.1.json").isFile && File(s.cache, "version_manifest_v2.json").isFile)
        // A version that is not downloaded yet does not tell which Java it needs
        assertTrue(cleaner.scan(listOf(inst, Instance("b", "B", "1.7.10"))).none { it.kind == StorageCleaner.Kind.JAVA })
        assertFailsWith<IllegalArgumentException> { cleaner.delete(listOf(StorageCleaner.Item(StorageCleaner.Kind.CACHE, s.instancesDir, 1))) }
    }

    @Test fun playTimeIsSplitAtMidnight() {
        val today = LocalDate.of(2026, 3, 10)
        fun at(day: Int, h: Int) = LocalDateTime.of(2026, 3, day, h, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val hour = 3_600_000L
        val list = listOf(PlaySession("a", "A", at(8, 23), 3 * hour), PlaySession("a", "A", at(10, 5), hour), PlaySession("a", "A", at(1, 5), hour))
        assertEquals(listOf(0L, hour, 2 * hour, hour), PlayLog.perDay(list, today, 4, ZoneOffset.UTC).map { it.second })
        assertEquals(3, PlayLog.streak(list, today, ZoneOffset.UTC))
        assertEquals(3, PlayLog.streak(list, today.plusDays(1), ZoneOffset.UTC), "a streak lasts until the day is over")
        assertEquals(0, PlayLog.streak(list, today.plusDays(2), ZoneOffset.UTC))
    }

    @Test fun playLogSkipsFailedStartsAndBrokenLines() {
        val f = File(storage().root, "playlog.jsonl")
        val log = PlayLog(f)
        log.add(PlaySession("a", "A", 1, 500)); log.add(PlaySession("a", "A", 2, 50_000))
        f.appendText("{broken\n")
        log.merge(listOf(PlaySession("a", "A", 2, 50_000), PlaySession("b", "B", 3, 50_000)))
        assertEquals(listOf(2L, 3L), log.load().map { it.start })
    }
}
