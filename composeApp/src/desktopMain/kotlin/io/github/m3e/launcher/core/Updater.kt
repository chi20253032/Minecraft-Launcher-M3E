package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

data class AppUpdate(
    val version: String, val notes: String, val pageUrl: String, val assetName: String?, val assetUrl: String?,
    /** The app zip read for in-place (delta) updates. */
    val zipUrl: String? = null,
)

/** How [Updater.install] finished. */
enum class UpdateResult { RESTART_NOW, RESTARTED_LATER, OPENED_INSTALLER, OPENED_PAGE }

/** Checks GitHub Releases of this project and installs the package for the current OS. */
class Updater(private val http: HttpClient, private val downloader: Downloader, private val cacheDir: File) {
    @Serializable private data class Release(
        @SerialName("tag_name") val tag: String, @SerialName("html_url") val htmlUrl: String,
        val body: String? = null, val draft: Boolean = false, val prerelease: Boolean = false, val assets: List<Asset> = emptyList(),
    )
    @Serializable private data class Asset(val name: String, @SerialName("browser_download_url") val url: String)

    /** @param beta also offer pre-releases (the beta channel). */
    suspend fun check(current: String = currentVersion, beta: Boolean = false): AppUpdate? {
        val r = if (beta) {
            val res = http.get("https://api.github.com/repos/$REPOSITORY/releases?per_page=10") { header("Accept", "application/vnd.github+json") }
            if (!res.status.isSuccess()) return null
            res.body<List<Release>>().filter { !it.draft }.maxWithOrNull { a, b -> compareVersions(a.tag.removePrefix("v"), b.tag.removePrefix("v")) } ?: return null
        } else {
            val res = http.get("https://api.github.com/repos/$REPOSITORY/releases/latest") { header("Accept", "application/vnd.github+json") }
            if (!res.status.isSuccess()) return null // no releases yet, private repository, or offline
            res.body<Release>()
        }
        val latest = r.tag.removePrefix("v")
        if (r.draft || (r.prerelease && !beta) || compareVersions(latest, current) <= 0) return null
        val ext = when (Platform.os) { Os.WINDOWS -> "-setup.exe"; Os.MAC -> ".dmg"; Os.LINUX -> ".deb" }
        val asset = r.assets.firstOrNull { it.name.lowercase().endsWith(ext) }
        val zip = r.assets.firstOrNull { it.name.endsWith("-portable-$osName.zip") }
        return AppUpdate(latest, r.body.orEmpty(), r.htmlUrl, asset?.name, asset?.url, zip?.url)
    }

    /**
     * Updates without an installer when possible: only the changed files are downloaded and swapped in, then the
     * launcher restarts by itself. Copies installed where the user cannot write (a system-wide .deb, an old MSI in
     * Program Files) fall back to the installer or the release page.
     */
    suspend fun install(u: AppUpdate, onProgress: (Progress) -> Unit): UpdateResult = withContext(Dispatchers.IO) {
        val root = DeltaUpdate.installRoot()
        if (root != null && u.zipUrl != null && DeltaUpdate.canUpdateInPlace(root)) {
            val ok = runCatching { delta(root, u.zipUrl, onProgress) }
                .onFailure { Log.w("Delta update failed, falling back: $it") }.getOrNull()
            if (ok != null) return@withContext ok
        }
        if (Storage.portableDir() != null) { Platform.openInBrowser(u.pageUrl); return@withContext UpdateResult.OPENED_PAGE }
        val url = u.assetUrl ?: run { Platform.openInBrowser(u.pageUrl); return@withContext UpdateResult.OPENED_PAGE }
        val file = File(cacheDir, "updates/${u.assetName}")
        onProgress(Progress(tr("アップデートをダウンロード中")))
        downloader.download(DownloadTask(url, file))
        when (Platform.os) {
            Os.WINDOWS -> ProcessBuilder(file.path).start()
            Os.MAC -> ProcessBuilder("open", file.path).start()
            Os.LINUX -> Platform.openFolder(file.parentFile) // installing a .deb needs the user's package manager / sudo
        }
        UpdateResult.OPENED_INSTALLER
    }

    private fun delta(root: File, zipUrl: String, onProgress: (Progress) -> Unit): UpdateResult {
        onProgress(Progress(tr("変更されたファイルを確認中")))
        val (reader, total) = DeltaUpdate.httpReader(zipUrl)
        val remote = DeltaUpdate.relative(DeltaUpdate.centralDirectory(reader, total))
        val plan = DeltaUpdate.plan(root, remote)
        Log.i("Delta update: ${plan.changed.size} changed, ${plan.removed.size} removed, ${plan.downloadBytes} bytes")
        val staging = File(root, ".update/files").apply { deleteRecursively(); mkdirs() }
        val stage = tr("差分をダウンロード中 ({0} 個のファイル)", plan.changed.size)
        DeltaUpdate.download(reader, total, plan, remote, staging) { done ->
            onProgress(Progress(stage, (done / 1024).toInt(), (plan.downloadBytes / 1024).toInt().coerceAtLeast(1), done))
        }
        onProgress(Progress(tr("アップデートを適用中")))
        return if (DeltaUpdate.apply(plan, staging)) UpdateResult.RESTARTED_LATER else UpdateResult.RESTART_NOW
    }

    companion object {
        const val REPOSITORY = "chi20253032/Minecraft-Launcher-M3E"
        val currentVersion: String get() = System.getProperty("m3e.version") ?: "0.0.0-dev"
        private val osName get() = when (Platform.os) { Os.WINDOWS -> "windows"; Os.MAC -> "macos"; Os.LINUX -> "linux" }

        /** Starts this app again (after an update applied in place on macOS/Linux). */
        fun relaunch() {
            val exe = System.getProperty("jpackage.app-path") ?: return
            if (Platform.os == Os.MAC) DeltaUpdate.installRoot()?.let { ProcessBuilder("open", "-n", it.path).start(); return }
            ProcessBuilder(exe).start()
        }

        /** Numeric comparison of dotted versions; a "-suffix" sorts before the plain release. */
        fun compareVersions(a: String, b: String): Int {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val pa = parts(a); val pb = parts(b)
            for (i in 0 until maxOf(pa.size, pb.size)) {
                val c = (pa.getOrElse(i) { 0 }).compareTo(pb.getOrElse(i) { 0 })
                if (c != 0) return c
            }
            if ('-' in a && '-' in b) { // beta.2 > beta.1, rc > beta
                val sa = a.substringAfter('-'); val sb = b.substringAfter('-')
                val na = sa.substringAfterLast('.').toIntOrNull(); val nb = sb.substringAfterLast('.').toIntOrNull()
                if (na != null && nb != null && sa.substringBeforeLast('.') == sb.substringBeforeLast('.')) return na.compareTo(nb)
                return sa.compareTo(sb)
            }
            return (if ('-' in a) 0 else 1).compareTo(if ('-' in b) 0 else 1)
        }
    }
}
