package io.github.m3e.launcher.core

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

    data class Entry(val name: String, val crc: Long, val compressedSize: Long, val size: Long, val method: Int, val localOffset: Long)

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

    fun canUpdateInPlace(root: File): Boolean = Files.isWritable(root.toPath()) && File(root, if (Platform.os == Os.MAC) "Contents" else "app").isDirectory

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
    @Suppress("NestedBlockDepth")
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
            if (!name.endsWith("/")) out += Entry(name, crc, comp, size, method, local)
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

    fun plan(root: File, remote: Map<String, Entry>): Plan {
        val changed = remote.filter { (rel, e) ->
            val f = File(root, rel)
            !(f.isFile && f.length() == e.size && crc32(f) == e.crc)
        }.values.toList()
        // Only folders the app owns are cleaned (app/, runtime/, Contents/...), never user files next to them
        val owned = remote.keys.filter { '/' in it }.map { it.substringBefore('/') }.toSet()
        val removed = owned.flatMap { top ->
            File(root, top).walkTopDown().filter { it.isFile }
                .filter { it.relativeTo(root).invariantSeparatorsPath !in remote }.toList()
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
                done += e.compressedSize; onProgress(done)
            }
            i = j + 1
        }
    }

    /** Moves the staged files over the installed ones right away (files not in use). */
    fun applyNow(plan: Plan, staging: File) {
        val stagedFiles = staging.walkTopDown().filter { it.isFile }.toList()
        for (f in stagedFiles) {
            val target = File(plan.root, f.relativeTo(staging).path)
            target.parentFile.mkdirs()
            Files.move(f.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            val path = target.invariantSeparatorsPath
            if ("/bin/" in path || "/MacOS/" in path || target.name == "jspawnhelper") target.setExecutable(true)
        }
        plan.removed.forEach { it.delete() }
        staging.deleteRecursively()
    }

    /**
     * Puts the staged files in place. On macOS/Linux this happens now (renaming over a file the JVM has open is
     * safe there); Windows locks files in use, so a hidden script applies them once this process has exited.
     * Returns true when the caller must exit for the update to finish.
     */
    fun apply(plan: Plan, staging: File): Boolean {
        if (Platform.os != Os.WINDOWS) { applyNow(plan, staging); return false }
        val script = File(staging.parentFile, "apply.ps1")
        val pid = ProcessHandle.current().pid()
        val exe = System.getProperty("jpackage.app-path")
        fun q(s: String) = "'" + s.replace("'", "''") + "'"
        val ps = buildString {
            appendLine("\$ErrorActionPreference = 'Continue'")
            appendLine("Wait-Process -Id $pid -ErrorAction SilentlyContinue")
            appendLine("Start-Sleep -Milliseconds 500")
            appendLine("\$src = ${q(staging.path)}; \$dst = ${q(plan.root.path)}")
            appendLine("Get-ChildItem -LiteralPath \$src -Recurse -File | ForEach-Object {")
            appendLine("  \$t = Join-Path \$dst \$_.FullName.Substring(\$src.Length + 1)")
            appendLine("  New-Item -ItemType Directory -Force -Path (Split-Path \$t) | Out-Null")
            appendLine("  for (\$i = 0; \$i -lt 20; \$i++) { try { Move-Item -LiteralPath \$_.FullName -Destination \$t -Force -ErrorAction Stop; break } catch { Start-Sleep -Milliseconds 500 } }")
            appendLine("}")
            plan.removed.forEach { appendLine("Remove-Item -LiteralPath ${q(it.path)} -Force -ErrorAction SilentlyContinue") }
            appendLine("Remove-Item -LiteralPath ${q(staging.parentFile.path)} -Recurse -Force -ErrorAction SilentlyContinue")
            if (exe != null) appendLine("Start-Process -FilePath ${q(exe)}")
        }
        // UTF-8 with BOM so PowerShell 5 reads non-ASCII paths (e.g. a Japanese user name) correctly
        script.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + ps.toByteArray(StandardCharsets.UTF_8))
        Windows.runHidden("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.path)
        return true
    }
}

/** Windows helpers shared by the updater and the setup. */
object Windows {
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
        f.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + script.toByteArray(StandardCharsets.UTF_8))
        return try {
            ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", f.path)
                .redirectErrorStream(true).start().let { p -> p.inputStream.readBytes(); p.waitFor() }
        } finally { f.delete() }
    }
}
