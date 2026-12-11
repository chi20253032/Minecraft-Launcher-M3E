package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

data class AppUpdate(val version: String, val notes: String, val pageUrl: String, val assetName: String?, val assetUrl: String?)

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
        val ext = when (Platform.os) { Os.WINDOWS -> ".msi"; Os.MAC -> ".dmg"; Os.LINUX -> ".deb" }
        val asset = r.assets.firstOrNull { it.name.endsWith(ext) }
        return AppUpdate(latest, r.body.orEmpty(), r.htmlUrl, asset?.name, asset?.url)
    }

    /** Downloads the installer and opens it. The caller should exit the app afterwards. */
    suspend fun install(u: AppUpdate, onProgress: (Progress) -> Unit) {
        // Portable copies are updated by downloading the new zip, not by running an installer.
        if (Storage.portableDir() != null) { Platform.openInBrowser(u.pageUrl); return }
        val url = u.assetUrl ?: run { Platform.openInBrowser(u.pageUrl); return }
        val file = File(cacheDir, "updates/${u.assetName}")
        onProgress(Progress(tr("アップデートをダウンロード中")))
        downloader.download(DownloadTask(url, file))
        when (Platform.os) {
            Os.WINDOWS -> ProcessBuilder("msiexec", "/i", file.path).start()
            Os.MAC -> ProcessBuilder("open", file.path).start()
            Os.LINUX -> Platform.openFolder(file.parentFile) // installing a .deb needs the user's package manager / sudo
        }
    }

    companion object {
        const val REPOSITORY = "chi20253032/Minecraft-Launcher-M3E"
        val currentVersion: String get() = System.getProperty("m3e.version") ?: "0.0.0-dev"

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
