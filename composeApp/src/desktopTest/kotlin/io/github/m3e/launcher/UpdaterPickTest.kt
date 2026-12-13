package io.github.m3e.launcher

import io.github.m3e.launcher.api.launcherDefaults
import io.github.m3e.launcher.core.Downloader
import io.github.m3e.launcher.core.Os
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.core.Updater
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdaterPickTest {
    private val pkg = when (Platform.os) { Os.WINDOWS -> "M3E.Launcher-1.3.0.msi"; Os.MAC -> "M3E.Launcher-1.3.0.dmg"; Os.LINUX -> "m3e-launcher_1.3.0_amd64.deb" }
    private val os = when (Platform.os) { Os.WINDOWS -> "windows"; Os.MAC -> "macos"; Os.LINUX -> "linux" }

    private fun release(v: String, vararg assets: String) = """{"tag_name":"v$v","html_url":"https://example/v$v","assets":[${
        assets.joinToString(",") { """{"name":"$it","browser_download_url":"https://example/$it"}""" }
    }]}"""

    // 1.4.0 has no old-format package; 1.3.0 has one (the bridge build)
    private val json = "[" + listOf(
        release("1.4.0", "M3ELauncher-1.4.0-setup.exe", "M3ELauncher-1.4.0-portable-$os.zip"),
        release("1.3.0", pkg, "M3ELauncher-1.3.0-setup.exe", "M3ELauncher-1.3.0-portable-$os.zip"),
        release("1.2.0", "M3E.Launcher-1.2.0.msi", "M3E.Launcher-1.2.0.dmg", "m3e-launcher_1.2.0_amd64.deb"),
    ).joinToString(",") + "]"

    private fun updater(): Updater {
        val http = HttpClient(MockEngine { respond(json, headers = headersOf(HttpHeaders.ContentType, "application/json")) }) { launcherDefaults() }
        return Updater(http, Downloader(http) { 1 }, Files.createTempDirectory("upd").toFile())
    }

    @Test fun oldFormatGetsNewestReleaseWithAPackage() = runTest {
        val u = updater().check(current = "1.1.0", oldFormat = true)!!
        assertEquals("1.3.0", u.version)
        assertEquals(pkg, u.assetName)
    }

    @Test fun newFormatGetsTheNewestRelease() = runTest {
        val u = updater().check(current = "1.3.0", oldFormat = false)!!
        assertEquals("1.4.0", u.version)
        assertEquals("https://example/M3ELauncher-1.4.0-portable-$os.zip", u.zipUrl)
    }

    @Test fun oldFormatAlreadyAtNewestPackageHasNoUpdate() = runTest {
        assertNull(updater().check(current = "1.3.0", oldFormat = true))
    }
}
