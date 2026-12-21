package io.github.m3e.launcher

import io.github.m3e.launcher.core.DeltaUpdate
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeltaUpdateTest {
    private fun zip(f: File, files: Map<String, ByteArray>, stored: Set<String> = emptySet()) = ZipOutputStream(f.outputStream()).use { z ->
        files.forEach { (name, data) ->
            val e = ZipEntry(name)
            if (name in stored) {
                e.method = ZipEntry.STORED; e.size = data.size.toLong(); e.compressedSize = data.size.toLong()
                e.crc = java.util.zip.CRC32().also { it.update(data) }.value
            }
            z.putNextEntry(e); z.write(data); z.closeEntry()
        }
    }

    @Test
    fun downloadsOnlyChangedFilesAndKeepsUserData() {
        val tmp = Files.createTempDirectory("delta").toFile()
        val root = File(tmp, "install").apply { mkdirs() }
        val big = ByteArray(300_000) { (it % 251).toByte() }
        File(root, "app").mkdirs(); File(root, "runtime/lib").mkdirs()
        File(root, "app/lib.jar").writeBytes(big)
        File(root, "app/launcher.jar").writeText("old code")
        File(root, "app/obsolete.jar").writeText("gone in the new version")
        File(root, "runtime/lib/modules").writeBytes(big)
        File(root, "portable.txt").writeText("keep")
        File(root, "data").mkdirs(); File(root, "data/world.dat").writeText("keep")

        val z = File(tmp, "new.zip")
        zip(z, mapOf(
            "M3E Launcher/app/lib.jar" to big,
            "M3E Launcher/app/launcher.jar" to "new code!".toByteArray(),
            "M3E Launcher/app/added.jar" to "brand new".toByteArray(),
            "M3E Launcher/runtime/lib/modules" to big,
            "M3E Launcher/portable.txt" to "zip's own".toByteArray(),
        ), stored = setOf("M3E Launcher/app/added.jar"))

        val (reader, total) = DeltaUpdate.fileReader(z)
        val remote = DeltaUpdate.relative(DeltaUpdate.centralDirectory(reader, total))
        assertFalse("portable.txt" in remote)
        val plan = DeltaUpdate.plan(root, remote)
        assertEquals(setOf("M3E Launcher/app/launcher.jar", "M3E Launcher/app/added.jar"), plan.changed.map { it.name }.toSet())
        assertEquals(listOf("obsolete.jar"), plan.removed.map { it.name })

        val staging = File(root, ".update/files")
        DeltaUpdate.download(reader, total, plan, remote, staging) {}
        DeltaUpdate.applyNow(plan, staging)

        assertEquals("new code!", File(root, "app/launcher.jar").readText())
        assertEquals("brand new", File(root, "app/added.jar").readText())
        assertFalse(File(root, "app/obsolete.jar").exists())
        assertTrue(File(root, "app/lib.jar").readBytes().contentEquals(big))
        assertEquals("keep", File(root, "portable.txt").readText())
        assertEquals("keep", File(root, "data/world.dat").readText())
        assertTrue(DeltaUpdate.plan(root, remote).changed.isEmpty())
        tmp.deleteRecursively()
    }

    @Test
    fun failedSwapPutsEverythingBack() {
        val tmp = Files.createTempDirectory("rollback").toFile()
        val root = File(tmp, "install"); val staging = File(root, ".update/files")
        File(root, "app").mkdirs(); File(staging, "app").mkdirs()
        File(root, "app/a.jar").writeText("old a"); File(staging, "app/a.jar").writeText("new a")
        File(staging, "app/b.jar").writeText("new b")
        // "blocked" is a file, so nothing can be put inside it and the swap fails half-way
        File(root, "zblocked").writeText("file"); File(staging, "zblocked/x").apply { parentFile.mkdirs() }.writeText("x")
        val plan = DeltaUpdate.Plan(root, emptyList(), emptyList(), 0)
        kotlin.test.assertFailsWith<java.io.IOException> { DeltaUpdate.applyNow(plan, staging) }
        assertEquals("old a", File(root, "app/a.jar").readText())
        assertFalse(File(root, "app/b.jar").exists())
        tmp.deleteRecursively()
    }

    /** macOS and Linux app folders contain links to folders; what is behind them must not be listed a second time. */
    @Test
    fun linksToFoldersAreReplacedNotFollowed() {
        val tmp = Files.createTempDirectory("links").toFile()
        val root = File(tmp, "install"); val staging = File(root, ".update/files")
        fun put(base: File, rel: String, text: String) = File(base, rel).apply { parentFile.mkdirs() }.writeText(text)
        fun link(base: File, rel: String, to: String) = Files.createSymbolicLink(File(base, rel).toPath(), java.nio.file.Path.of(to))
        fun entry(rel: String, text: String, mode: Int = 0) = rel to DeltaUpdate.Entry(rel,
            java.util.zip.CRC32().apply { update(text.toByteArray()) }.value, 1, text.length.toLong(), 0, 0, mode)
        put(root, "lib/real/a", "old"); put(root, "lib/swap/s", "s"); put(root, "lib/gone", "x")
        try { link(root, "lib/link", "real") } catch (_: java.io.IOException) { return } // Windows without the right to create links
        link(root, "lib/oldlink", "real")
        val remote = mapOf(entry("lib/real/a", "new"), entry("lib/link", "real", 0xA1FF), entry("lib/swap", "real", 0xA1FF), entry("lib/oldlink/f", "f"))
        val plan = DeltaUpdate.plan(root, remote)
        assertEquals(setOf("lib/gone", "lib/oldlink"), plan.removed.map { it.relativeTo(root).invariantSeparatorsPath }.toSet())
        put(staging, "lib/real/a", "new"); link(staging, "lib/link", "real"); link(staging, "lib/swap", "real"); put(staging, "lib/oldlink/f", "f")
        DeltaUpdate.applyNow(plan, staging)
        assertEquals("new", File(root, "lib/real/a").readText())
        assertTrue(Files.isSymbolicLink(File(root, "lib/link").toPath()) && Files.isSymbolicLink(File(root, "lib/swap").toPath()))
        assertFalse(Files.isSymbolicLink(File(root, "lib/oldlink").toPath()) || File(root, "lib/gone").exists())
        assertEquals(listOf("a"), File(root, "lib/real").list()!!.toList())
        assertTrue(DeltaUpdate.plan(root, remote).let { it.changed.isEmpty() && it.removed.isEmpty() })
        tmp.deleteRecursively()
    }
}
