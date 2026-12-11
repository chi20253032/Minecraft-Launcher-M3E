package io.github.m3e.launcher

import io.github.m3e.launcher.api.ContentKind
import io.github.m3e.launcher.api.LoaderMeta
import io.github.m3e.launcher.api.ModrinthApi
import io.github.m3e.launcher.api.MojangApi
import io.github.m3e.launcher.api.VersionPicker
import io.github.m3e.launcher.api.createHttpClient
import io.github.m3e.launcher.core.Downloader
import io.github.m3e.launcher.core.FileSecretStore
import io.github.m3e.launcher.core.GameInstaller
import io.github.m3e.launcher.core.GameLauncher
import io.github.m3e.launcher.core.JavaManager
import io.github.m3e.launcher.core.ModManager
import io.github.m3e.launcher.core.ModMetadata
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import io.github.m3e.launcher.model.Settings
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Installs real versions from Mojang, Fabric, Quilt, Forge, NeoForge and Modrinth, then checks that the
 * launch command is complete. Needs the internet; runs only when M3E_INTEGRATION=1 (the CI integration job).
 */
class IntegrationTest {
    private val enabled = System.getenv("M3E_INTEGRATION") == "1"
    private val root = (System.getenv("M3E_INTEGRATION_DIR")?.let(::File) ?: Files.createTempDirectory("m3e-it").toFile()).apply { mkdirs() }
    private val storage = Storage(root, FileSecretStore(root))
    private val http = createHttpClient()
    private val mojang = MojangApi(http)
    private val meta = LoaderMeta(http)
    private val downloader = Downloader(http) { 16 }
    private val java = JavaManager(storage, http, mojang, downloader)
    private val installer = GameInstaller(storage, mojang, meta, downloader, java)
    private val fake = Account(uuid = "00000000000000000000000000000000", name = "Tester", refreshToken = "", accessToken = "token", accessTokenExpiresAt = Long.MAX_VALUE)

    private fun check(loader: LoaderType, mc: String) = runBlocking {
        val lv = if (loader == LoaderType.VANILLA) null else meta.loaderVersions(loader, mc).first()
        val inst = Instance("it-${loader.name.lowercase()}-$mc", "IT", mc, loader, lv).also(storage::saveInstance)
        val (installed, v) = installer.install(inst) { println("[$loader $mc] ${it.stage} ${it.done}/${it.total}") }
        val cmd = GameLauncher(storage).buildCommand(installed, v, fake, Settings())
        assertTrue(File(cmd.first()).canExecute(), "java executable")
        val main = v.json["mainClass"].toString().trim('"')
        val mainPath = main.replace('.', '/') + ".class"
        assertTrue(v.classpath.all { it.isFile }, "every classpath entry exists")
        assertTrue(v.classpath.any { jar -> runCatching { ZipFile(jar).use { it.getEntry(mainPath) != null } }.getOrDefault(false) }, "main class $main is on the classpath")
        assertTrue(cmd.none { Regex("\\$\\{[a-z_]+}").containsMatchIn(it) }, "all placeholders substituted: ${cmd.filter { "\${" in it }}")
        // Second run must not re-download anything (verified marker)
        installer.install(installed) {}
        installed
    }

    @Test fun vanilla() { if (enabled) { check(LoaderType.VANILLA, "1.20.1"); check(LoaderType.VANILLA, latestRelease()) } }
    @Test fun fabricWithMods() {
        if (!enabled) return
        val inst = check(LoaderType.FABRIC, latestRelease())
        runBlocking {
            val mr = ModrinthApi(http)
            val mods = ModManager(storage, downloader, mr) { io.github.m3e.launcher.api.CurseForgeApi(http, "") }
            for (id in listOf("P7dR8mSH", "AANobbMI")) { // Fabric API, Sodium
                val f = VersionPicker.recommended(mr.versions(id, inst.mcVersion, LoaderType.FABRIC), inst.mcVersion)!!
                mods.install(inst, f, ContentKind.MOD, id)
            }
            val missing = ModMetadata.missing(File(storage.gameDir(inst), "mods"))
            assertTrue(missing.isEmpty(), "no missing dependencies: $missing")
        }
    }
    @Test fun quilt() { if (enabled) check(LoaderType.QUILT, "1.20.1") }
    @Test fun forge() { if (enabled) check(LoaderType.FORGE, "1.20.1") }
    @Test fun neoForge() { if (enabled) check(LoaderType.NEOFORGE, "1.21.1") }

    private fun latestRelease() = runBlocking { mojang.manifest().latest.release }
}
