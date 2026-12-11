package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr

import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class DownloadTask(val url: String, val target: File, val sha1: String? = null, val size: Long = -1, val executable: Boolean = false)

data class Progress(val stage: String, val done: Int = 0, val total: Int = 0, val bytes: Long = 0) {
    val fraction: Float get() = if (total <= 0) 0f else done.toFloat() / total
}

fun File.sha1(): String = inputStream().use { input ->
    val md = MessageDigest.getInstance("SHA-1")
    val buf = ByteArray(64 * 1024)
    while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    md.digest().joinToString("") { "%02x".format(it) }
}

class Downloader(private val http: HttpClient, private val concurrency: () -> Int) {

    /**
     * Downloads every task that is missing or fails its check, with retries.
     * With [verifyHashes] false, existing files are only checked by size (fast relaunch);
     * downloaded files are always SHA-1 verified.
     */
    suspend fun downloadAll(stage: String, tasks: List<DownloadTask>, verifyHashes: Boolean = true, onProgress: (Progress) -> Unit) = coroutineScope {
        val unique = tasks.distinctBy { it.target.absolutePath }
        val todo = withContext(Dispatchers.IO) { unique.filterNot { isValid(it, verifyHashes) } }
        val done = AtomicInteger(0)
        val bytes = AtomicLong(0)
        onProgress(Progress(stage, 0, todo.size))
        val sem = Semaphore(concurrency().coerceIn(1, 64))
        todo.map { t ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    download(t) { bytes.addAndGet(it) }
                    onProgress(Progress(stage, done.incrementAndGet(), todo.size, bytes.get()))
                }
            }
        }.awaitAll()
    }

    suspend fun download(t: DownloadTask, onBytes: (Long) -> Unit = {}) {
        if (isValid(t)) return
        var last: Exception? = null
        repeat(4) { attempt ->
            try {
                fetch(t, onBytes)
                if (t.sha1 != null && !t.sha1.equals(t.target.sha1(), ignoreCase = true)) {
                    t.target.delete(); File(t.target.parentFile, t.target.name + ".part").delete(); throw IllegalStateException(tr("SHA-1 不一致: {0}", t.target.name))
                }
                if (t.executable) t.target.setExecutable(true)
                return
            } catch (e: Exception) {
                last = e
                kotlinx.coroutines.delay(500L * (attempt + 1))
            }
        }
        throw IllegalStateException(tr("ダウンロード失敗: {0} ({1})", t.url, last?.message), last)
    }

    /** Resumes from an existing ".part" file with an HTTP Range request when the server supports it. */
    private suspend fun fetch(t: DownloadTask, onBytes: (Long) -> Unit) {
        t.target.parentFile.mkdirs()
        val part = File(t.target.parentFile, t.target.name + ".part")
        val already = if (part.isFile) part.length() else 0L
        http.prepareGet(t.url) { if (already > 0) headers.append("Range", "bytes=$already-") }.execute { res ->
            if (!res.status.isSuccess()) throw IllegalStateException("HTTP ${res.status.value}")
            val resumed = already > 0 && res.status.value == 206
            val ch = res.bodyAsChannel()
            java.io.FileOutputStream(part, resumed).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ch.readAvailable(buf)
                    if (n == -1) break
                    if (n > 0) { out.write(buf, 0, n); onBytes(n.toLong()) }
                    if (n == 0 && ch.isClosedForRead) break
                }
            }
        }
        if (!part.renameTo(t.target)) { t.target.delete(); part.renameTo(t.target) }
    }

    private fun isValid(t: DownloadTask, verifyHashes: Boolean = true): Boolean {
        if (!t.target.isFile) return false
        if (t.size >= 0 && t.target.length() != t.size) return false
        if (t.sha1 != null && verifyHashes) return t.sha1.equals(t.target.sha1(), ignoreCase = true)
        return t.target.length() > 0
    }
}
