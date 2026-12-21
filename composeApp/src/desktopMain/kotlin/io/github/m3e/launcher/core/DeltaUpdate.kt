package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * Updates an installed copy in place by fetching only the files that changed.
 *
 * The release's app zip is read remotely with HTTP Range requests: its central directory gives each file's CRC-32
 * and size, those are compared with the installed files, and only the differing entries are downloaded. Usually that
 * is just the launcher's own jar, a few MB instead of the whole ~100 MB app with its Java runtime.
 */
object DeltaUpdate {
    /** Files kept as they are: user data and markers that are not part of the app. */
    private val KEEP = setOf("portable.txt", "data", ".update")

    data class Entry(val name: String, val crc: Long, val compressedSize: Long, val size: Long, val method: Int, val localOffset: Long,
        /** Unix mode from the zip (0 when the zip was made on Windows). */
        val mode: Int = 0) {
        val isSymlink get() = mode and 0xF000 == 0xA000
        val isExecutable get() = mode and 0x49 != 0
    }

    data class Plan(val root: File, val changed: List<Entry>, val removed: List<File>, val downloadBytes: Long)

    /** The install folder of this running copy: the folder with the exe (Windows), the bin/ parent (Linux) or the .app (macOS). */
    fun installRoot(): File? {
        val exe = System.getProperty("jpackage.app-path")?.let(::File) ?: return null
        return when (Platform.os) {
            Os.WINDOWS -> exe.parentFile
            Os.LINUX -> exe.parentFile?.parentFile
            Os.MAC -> exe.parentFile?.parentFile?.parentFile
        }?.canonicalFile
    }

    fun canUpdateInPlace(root: File): Boolean = Files.isWritable(root.toPath()) && appJarDir(root).isDirectory

    /** The folder with the launcher's jars: app/ on Windows, lib/app/ on Linux, Contents/app/ on macOS. */
    fun appJarDir(root: File): File = File(root, when (Platform.os) { Os.WINDOWS -> "app"; Os.LINUX -> "lib/app"; Os.MAC -> "Contents/app" })

    // ---- remote zip access ----

    private val client: HttpClient by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build() }

    /** Reads bytes [from, to) of the remote file, or null when the server ignores Range. */
    fun interface RangeReader { fun read(from: Long, to: Long): ByteArray }

    fun httpReader(url: String): Pair<RangeReader, Long> {
        val head = client.send(HttpRequest.newBuilder(URI(url)).header("Range", "bytes=0-0").build(), HttpResponse.BodyHandlers.discarding())
        val total = head.headers().firstValue("Content-Range").orElse(null)?.substringAfter('/')?.toLongOrNull()
        require(head.statusCode() == 206 && total != null) { "Range requests are not supported (${head.statusCode()})" }
        val finalUri = head.uri()
        return RangeReader { from, to ->
            val r = client.send(HttpRequest.newBuilder(finalUri).header("Range", "bytes=$from-${to - 1}").build(), HttpResponse.BodyHandlers.ofByteArray())
            check(r.statusCode() == 206) { "HTTP ${r.statusCode()}" }
            r.body()
        } to total
    }

    fun fileReader(f: File): Pair<RangeReader, Long> = RangeReader { from, to ->
        RandomAccessFile(f, "r").use { raf -> ByteArray((to - from).toInt()).also { raf.seek(from); raf.readFully(it) } }
    } to f.length()

    private fun le(b: ByteArray, off: Int = 0): ByteBuffer = ByteBuffer.wrap(b, off, b.size - off).order(ByteOrder.LITTLE_ENDIAN)

    /** Parses the zip's central directory (zip64 included). */
    @Suppress("NestedBlockDepth", "CyclomaticComplexMethod")
    fun centralDirectory(reader: RangeReader, total: Long): List<Entry> {
        val tailLen = minOf(total, 65_557L + 20)
        val tail = reader.read(total - tailLen, total)
        val eocd = (tail.size - 22 downTo 0).firstOrNull { le(tail, it).int == 0x06054b50 } ?: error("Not a zip file")
        var cdSize = le(tail, eocd + 12).int.toLong() and 0xffffffffL
        var cdOffset = le(tail, eocd + 16).int.toLong() and 0xffffffffL
        if (cdOffset == 0xffffffffL || cdSize == 0xffffffffL) { // zip64 locator sits right before the EOCD
            val loc = eocd - 20
            check(loc >= 0 && le(tail, loc).int == 0x07064b50) { "Bad zip64 locator" }
            val z64Off = le(tail, loc + 8).long
            val z64 = reader.read(z64Off, z64Off + 56)
            cdSize = le(z64, 40).long; cdOffset = le(z64, 48).long
        }
        val cd = le(reader.read(cdOffset, cdOffset + cdSize))
        val out = ArrayList<Entry>()
        while (cd.remaining() >= 46 && cd.getInt(cd.position()) == 0x02014b50) {
            val p = cd.position()
            val method = cd.getShort(p + 10).toInt() and 0xffff
            val crc = cd.getInt(p + 16).toLong() and 0xffffffffL
            var comp = cd.getInt(p + 20).toLong() and 0xffffffffL
            var size = cd.getInt(p + 24).toLong() and 0xffffffffL
            val nLen = cd.getShort(p + 28).toInt() and 0xffff
            val xLen = cd.getShort(p + 30).toInt() and 0xffff
            val cLen = cd.getShort(p + 32).toInt() and 0xffff
            // "version made by": the high byte is 3 when the attributes are Unix modes
            val mode = if (cd.get(p + 5).toInt() == 3) cd.getInt(p + 38) ushr 16 else 0
            var local = cd.getInt(p + 42).toLong() and 0xffffffffL
            val nameBytes = ByteArray(nLen).also { cd.position(p + 46); cd.get(it) }
            // zip64 extra field: values are present only for fields that overflowed, in this order
            var x = p + 46 + nLen
            val xEnd = x + xLen
            while (x + 4 <= xEnd) {
                val id = cd.getShort(x).toInt() and 0xffff
                val len = cd.getShort(x + 2).toInt() and 0xffff
                if (id == 1) {
                    var q = x + 4
                    if (size == 0xffffffffL) { size = cd.getLong(q); q += 8 }
                    if (comp == 0xffffffffL) { comp = cd.getLong(q); q += 8 }
                    if (local == 0xffffffffL) { local = cd.getLong(q) }
                }
                x += 4 + len
            }
            val name = String(nameBytes, StandardCharsets.UTF_8).replace('\\', '/')
            if (!name.endsWith("/")) out += Entry(name, crc, comp, size, method, local, mode)
            cd.position(p + 46 + nLen + xLen + cLen)
        }
        return out
    }

    fun crc32(f: File): Long = CRC32().also { c ->
        f.inputStream().use { i ->
            val buf = ByteArray(1 shl 16)
            var n = i.read(buf)
            while (n >= 0) { c.update(buf, 0, n); n = i.read(buf) }
        }
    }.value

    /** The entry's path inside the install folder: the zip's single top folder (e.g. "M3E Launcher/") is dropped. */
    fun relative(entries: List<Entry>): Map<String, Entry> {
        val tops = entries.map { it.name.substringBefore('/') }.toSet()
        val strip = tops.size == 1 && entries.all { '/' in it.name }
        return entries.associateBy { if (strip) it.name.substringAfter('/') else it.name }
            .filterKeys { it.isNotEmpty() && it.substringBefore('/') !in KEEP && !it.split('/').contains("..") }
    }

    @Suppress("ReturnCount")
    private fun sameContent(f: File, e: Entry): Boolean {
        val link = Files.isSymbolicLink(f.toPath())
        if (link != e.isSymlink) return false
        // a zip stores a symbolic link as a small file holding the link's target
        if (link) return CRC32().also { it.update(Files.readSymbolicLink(f.toPath()).toString().toByteArray()) }.value == e.crc
        return f.isFile && f.length() == e.size && crc32(f) == e.crc
    }

    /** Files and symbolic links below [dir]. Links are listed as such and never followed, even when they lead to a folder. */
    private fun filesAndLinks(dir: File): List<File> = if (!dir.exists()) emptyList() else
        Files.walk(dir.toPath()).use { w -> w.filter { !Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.map { it.toFile() }.toList() }

    fun plan(root: File, remote: Map<String, Entry>): Plan {
        val changed = remote.filter { (rel, e) ->
            !sameContent(File(root, rel), e)
        }.values.toList()
        // Only folders the app owns are cleaned (app/, runtime/, Contents/...), never user files next to them
        val owned = remote.keys.filter { '/' in it }.map { it.substringBefore('/') }.toSet()
        val removed = owned.flatMap { top ->
            filesAndLinks(File(root, top)).filter { f ->
                val rel = f.relativeTo(root).invariantSeparatorsPath
                // A folder that becomes a link or file goes away as a whole when that is put in place
                rel !in remote && generateSequence(rel.substringBeforeLast('/', "")) { it.substringBeforeLast('/', "") }.takeWhile { it.isNotEmpty() }.none { it in remote }
            }
        }
        return Plan(root, changed, removed, changed.sumOf { it.compressedSize })
    }

    @Suppress("NestedBlockDepth", "LongParameterList")
    /** Downloads the changed entries into [staging], keeping their relative paths. Nearby entries share one request. */
    fun download(reader: RangeReader, total: Long, plan: Plan, remote: Map<String, Entry>, staging: File, onProgress: (Long) -> Unit) {
        val relOf = remote.entries.associate { (k, v) -> v to k }
        val allOffsets = (remote.values.map { it.localOffset } + total).sorted()
        fun endOf(e: Entry): Long = allOffsets.first { it > e.localOffset }.coerceAtMost(total)
        val sorted = plan.changed.sortedBy { it.localOffset }
        var i = 0
        var done = 0L
        while (i < sorted.size) {
            var j = i
            while (j + 1 < sorted.size && sorted[j + 1].localOffset - endOf(sorted[j]) < 256 * 1024 &&
                endOf(sorted[j + 1]) - sorted[i].localOffset < 64L * 1024 * 1024) j++
            val start = sorted[i].localOffset
            val chunk = reader.read(start, endOf(sorted[j]))
            for (k in i..j) {
                val e = sorted[k]
                val off = (e.localOffset - start).toInt()
                val h = le(chunk, off)
                check(h.int == 0x04034b50) { "Bad local header for ${e.name}" }
                val dataStart = off + 30 + (h.getShort(off + 26).toInt() and 0xffff) + (h.getShort(off + 28).toInt() and 0xffff)
                val raw: InputStream = ByteArrayInputStream(chunk, dataStart, e.compressedSize.toInt())
                val data = if (e.method == 8) InflaterInputStream(raw, Inflater(true)) else raw
                val target = File(staging, relOf.getValue(e))
                target.parentFile.mkdirs()
                data.use { input -> target.outputStream().use { input.copyTo(it) } }
                check(target.length() == e.size && crc32(target) == e.crc) { "Checksum mismatch: ${e.name}" }
                if (e.isSymlink) {
                    val to = target.readText()
                    target.delete()
                    Files.createSymbolicLink(target.toPath(), java.nio.file.Path.of(to))
                } else if (e.isExecutable) target.setExecutable(true)
                done += e.compressedSize; onProgress(done)
            }
            i = j + 1
        }
    }

    /** Brings the copy in [root] to the contents of an app zip. */
    fun applyZip(root: File, reader: RangeReader, total: Long, restart: Boolean, onProgress: (Progress) -> Unit): UpdateResult {
        val remote = relative(centralDirectory(reader, total))
        val plan = plan(root, remote)
        Log.i("Delta update: ${plan.changed.size} changed, ${plan.removed.size} removed, ${plan.downloadBytes} bytes")
        val staging = File(root, ".update/files").apply { deleteTree(); mkdirs() }
        val stage = tr("差分をダウンロード中 ({0} 個のファイル)", plan.changed.size)
        download(reader, total, plan, remote, staging) { done ->
            onProgress(Progress(stage, (done / 1024).toInt(), (plan.downloadBytes / 1024).toInt().coerceAtLeast(1), done))
        }
        onProgress(Progress(tr("アップデートを適用中")))
        return if (apply(plan, staging, restart)) UpdateResult.RESTARTED_LATER else UpdateResult.RESTART_NOW
    }

    /** Paths (relative, with /) of everything in [staging], in the order they should be put in place. */
    private fun ordered(plan: Plan, staging: File): List<String> =
        filesAndLinks(staging).map { it.relativeTo(staging).invariantSeparatorsPath }
            // New jars first and the .cfg that lists them last: until then the old version still starts
            .sortedBy { rel -> if (rel.endsWith(".cfg")) 2 else if (File(plan.root, rel).exists()) 1 else 0 }

    /**
     * Swaps the staged files in right away (files not in use). Replaced and removed files are kept until everything
     * succeeded; on any error they are put back, so the old version keeps working.
     */
    fun applyNow(plan: Plan, staging: File) {
        val old = File(staging.parentFile, "old").apply { deleteTree(); mkdirs() }
        val undo = ArrayDeque<() -> Unit>()
        fun move(from: File, to: File) {
            to.parentFile.mkdirs()
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
            undo.addFirst { Files.move(to.toPath(), from.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }
        try {
            // Old links go first: new files may need a real folder in their place
            val (links, files) = plan.removed.partition { Files.isSymbolicLink(it.toPath()) }
            for (f in links) move(f, File(old, f.relativeTo(plan.root).path))
            for (rel in ordered(plan, staging)) {
                val target = File(plan.root, rel)
                if (target.exists() || Files.isSymbolicLink(target.toPath())) move(target, File(old, rel))
                move(File(staging, rel), target)
            }
            for (f in files) move(f, File(old, f.relativeTo(plan.root).path))
        } catch (e: java.io.IOException) {
            undo.forEach { runCatching(it) }
            throw e
        }
        staging.parentFile.deleteTree()
    }

    /**
     * Puts the staged files in place. On macOS/Linux this happens now (the JVM keeps reading the files it has open);
     * Windows locks files in use, so a hidden script applies them once this process has exited.
     * Returns true when the caller must exit for the update to finish.
     */
    fun apply(plan: Plan, staging: File, restart: Boolean = true): Boolean {
        if (Platform.os != Os.WINDOWS) { applyNow(plan, staging); return false }
        val script = File.createTempFile("m3e-update-", ".ps1")
        Windows.writeScript(script, windowsScript(plan, staging, restart))
        Windows.runHidden("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.path)
        return true
    }

    /** The same swap with rollback as [applyNow], as a PowerShell script that first waits for this process to exit. */
    private fun windowsScript(plan: Plan, staging: File, restart: Boolean): String = buildString {
        val q = Windows::quote
        val work = staging.parentFile
        appendLine("\$ErrorActionPreference = 'Stop'")
        appendLine("Wait-Process -Id ${ProcessHandle.current().pid()} -ErrorAction SilentlyContinue")
        appendLine("\$root = ${q(plan.root.path)}; \$new = ${q(staging.path)}; \$old = ${q(File(work, "old").path)}")
        appendLine("\$put = @(${ordered(plan, staging).joinToString(",") { q(it.replace('/', '\\')) }})")
        appendLine("\$del = @(${plan.removed.joinToString(",") { q(it.relativeTo(plan.root).path) }})")
        append("""
            ${'$'}undo = New-Object System.Collections.Generic.Stack[object]
            function Move-Retry(${'$'}from, ${'$'}to) {
              New-Item -ItemType Directory -Force -Path (Split-Path ${'$'}to) | Out-Null
              for (${'$'}i = 0; ; ${'$'}i++) {
                try { Move-Item -LiteralPath ${'$'}from -Destination ${'$'}to -Force; break }
                catch { if (${'$'}i -ge 20) { throw }; Start-Sleep -Milliseconds 500 }
              }
              ${'$'}undo.Push(@(${'$'}from, ${'$'}to))
            }
            try {
              foreach (${'$'}r in ${'$'}put) {
                ${'$'}t = Join-Path ${'$'}root ${'$'}r
                if (Test-Path -LiteralPath ${'$'}t) { Move-Retry ${'$'}t (Join-Path ${'$'}old ${'$'}r) }
                Move-Retry (Join-Path ${'$'}new ${'$'}r) ${'$'}t
              }
              foreach (${'$'}r in ${'$'}del) { Move-Retry (Join-Path ${'$'}root ${'$'}r) (Join-Path ${'$'}old ${'$'}r) }
            } catch {
              while (${'$'}undo.Count -gt 0) {
                ${'$'}m = ${'$'}undo.Pop()
                try { Move-Item -LiteralPath ${'$'}m[1] -Destination ${'$'}m[0] -Force } catch { }
              }
            }
        """.trimIndent())
        appendLine()
        appendLine("Remove-Item -LiteralPath ${q(work.path)} -Recurse -Force -ErrorAction SilentlyContinue")
        val exe = System.getProperty("jpackage.app-path")
        if (restart && exe != null) appendLine("Start-Process -FilePath ${q(exe)}")
        appendLine("Remove-Item -LiteralPath \$MyInvocation.MyCommand.Path -Force -ErrorAction SilentlyContinue")
    }
}

/** Windows helpers shared by the updater and the setup. */
object Windows {
    /** A single-quoted PowerShell string. */
    fun quote(s: String) = "'" + s.replace("'", "''") + "'"

    /** UTF-8 with BOM, so PowerShell 5 reads non-ASCII paths (e.g. a Japanese user name) correctly. */
    fun writeScript(f: File, text: String) =
        f.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(StandardCharsets.UTF_8))

    /** Starts a program with no console window, through a tiny VBScript (wscript itself has no window). */
    fun runHidden(vararg cmd: String) {
        val line = cmd.joinToString(" ") { "\"" + it + "\"" }.replace("\"", "\"\"")
        val vbs = File.createTempFile("m3e-", ".vbs")
        val text = "CreateObject(\"WScript.Shell\").Run \"$line\", 0, False\r\n"
        // UTF-16LE with BOM: wscript reads that as Unicode
        vbs.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(StandardCharsets.UTF_16LE))
        ProcessBuilder("wscript.exe", "//B", "//Nologo", vbs.path).start()
    }

    /** Runs a PowerShell script hidden and waits for it. */
    fun powershell(script: String): Int {
        val f = File.createTempFile("m3e-", ".ps1")
        writeScript(f, script)
        return try {
            ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", f.path)
                .redirectErrorStream(true).start().let { p -> p.inputStream.readBytes(); p.waitFor() }
        } finally { f.delete() }
    }
}
