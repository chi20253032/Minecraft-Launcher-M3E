package io.github.m3e.launcher.core

import java.io.File

/**
 * The launcher installs and uninstalls itself (the "M3E setup"), so no MSI/WiX wizard is involved.
 *
 * Installation copies this running app folder to a per-user location (no administrator rights), creates the
 * shortcuts and, on Windows, registers it under "Installed apps" so it can be removed from Windows Settings.
 * Being per-user also lets the updater replace changed files in place.
 */
object SelfInstall {
    const val APP_NAME = "M3E Launcher"
    private const val UNINSTALL_KEY = "HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\M3ELauncher"

    data class Options(val dir: File, val desktopShortcut: Boolean = true, val startMenu: Boolean = true)

    fun defaultDir(): File = when (Platform.os) {
        Os.WINDOWS -> File(System.getenv("LOCALAPPDATA") ?: "${System.getProperty("user.home")}/AppData/Local", "Programs/$APP_NAME")
        Os.MAC -> File(System.getProperty("user.home"), "Applications/$APP_NAME.app")
        Os.LINUX -> File(Platform.dataHome, "m3e-launcher/app")
    }

    /** The launcher executable inside an install folder. */
    fun exeIn(dir: File): File = when (Platform.os) {
        Os.WINDOWS -> File(dir, "$APP_NAME.exe")
        Os.MAC -> File(dir, "Contents/MacOS/$APP_NAME")
        Os.LINUX -> File(dir, "bin/$APP_NAME")
    }

    enum class Kind { NEW, OLD, PORTABLE, DEV }

    /** NEW = the M3E setup's own install; OLD = an MSI / .dmg / .deb package; PORTABLE = portable zip. */
    fun kind(): Kind = when {
        DeltaUpdate.installRoot() == null -> Kind.DEV
        Storage.portableDir() != null -> Kind.PORTABLE
        isInstalledCopy() -> Kind.NEW
        else -> Kind.OLD
    }

    /** True when this copy already runs from where it was installed. */
    fun isInstalledCopy(): Boolean {
        val root = DeltaUpdate.installRoot() ?: return false
        // Only the setup's own install counts: an MSI copy must not (it is what gets migrated)
        return registeredDir()?.canonicalFile == root || root == defaultDir().canonicalFile
    }

    /** Where the setup last installed the launcher (Windows registry), if anywhere. */
    fun installedDir(): File? = registeredDir() ?: msiDir()

    /** The folder recorded by the M3E setup (Windows registry; the default folder elsewhere). */
    fun registeredDir(): File? = runCatching {
        if (Platform.os != Os.WINDOWS) return defaultDir().takeIf { exeIn(it).exists() }
        val p = ProcessBuilder("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\M3ELauncher", "/v", "InstallLocation")
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader(Charsets.UTF_8).readText(); p.waitFor()
        out.lines().firstOrNull { "InstallLocation" in it }?.substringAfter("REG_SZ")?.trim()?.let(::File)
    }.getOrNull()

    /** A copy installed by the old per-user MSI (1.1.0 and earlier): updated in place rather than installed twice. */
    fun msiDir(): File? = if (Platform.os != Os.WINDOWS) null
    else System.getenv("LOCALAPPDATA")?.let { File(it, APP_NAME) }?.takeIf { exeIn(it).isFile }

    /** Copies the app and creates shortcuts. [onProgress] gets (done, total) file counts. */
    fun install(o: Options, onProgress: (Int, Int) -> Unit) {
        val src = DeltaUpdate.installRoot() ?: error("Not running from a packaged app")
        val dir = o.dir.absoluteFile
        require(src.canonicalFile != dir.canonicalFile) { "Already installed here" }
        val files = src.walkTopDown().filter { it.isFile && it.name != "portable.txt" }.toList()
        // Replace an older install's app files, but keep anything else in the folder
        listOf("app", "runtime", "Contents", "bin", "lib").forEach { File(dir, it).deleteRecursively() }
        files.forEachIndexed { i, f ->
            val t = File(dir, f.relativeTo(src).path)
            t.parentFile.mkdirs()
            f.copyTo(t, overwrite = true)
            if (f.canExecute()) t.setExecutable(true)
            onProgress(i + 1, files.size)
        }
        when (Platform.os) {
            // the MSI already owns the shortcuts and the Installed apps entry of its folder
            Os.WINDOWS -> if (msiDir()?.canonicalFile != dir.canonicalFile) registerWindows(dir, o)
            Os.LINUX -> if (o.startMenu) linuxDesktopEntry(dir)
            Os.MAC -> Unit // ~/Applications already shows up in Launchpad
        }
    }

    private fun q(s: String) = "'" + s.replace("'", "''") + "'"

    private fun registerWindows(dir: File, o: Options) {
        val exe = exeIn(dir).path
        val ico = File(dir, "$APP_NAME.ico").takeIf { it.exists() }?.path ?: exe
        val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024
        val script = buildString {
            appendLine("\$ws = New-Object -ComObject WScript.Shell")
            appendLine("function Link(\$path) { \$l = \$ws.CreateShortcut(\$path); \$l.TargetPath = ${q(exe)}; \$l.WorkingDirectory = ${q(dir.path)}; \$l.IconLocation = ${q(ico)}; \$l.Save() }")
            if (o.startMenu) appendLine("Link (Join-Path ([Environment]::GetFolderPath('Programs')) '$APP_NAME.lnk')")
            if (o.desktopShortcut) appendLine("Link (Join-Path ([Environment]::GetFolderPath('Desktop')) '$APP_NAME.lnk')")
            appendLine("New-Item -Path ${q(UNINSTALL_KEY)} -Force | Out-Null")
            fun prop(name: String, value: String) = appendLine("Set-ItemProperty -Path ${q(UNINSTALL_KEY)} -Name '$name' -Value ${q(value)}")
            prop("DisplayName", APP_NAME)
            prop("DisplayVersion", Updater.currentVersion)
            prop("Publisher", "M3E Launcher")
            prop("DisplayIcon", ico)
            prop("InstallLocation", dir.path)
            prop("UninstallString", "\"$exe\" --uninstall")
            prop("URLInfoAbout", "https://github.com/${Updater.REPOSITORY}")
            appendLine("Set-ItemProperty -Path ${q(UNINSTALL_KEY)} -Name 'EstimatedSize' -Value $size -Type DWord")
            appendLine("Set-ItemProperty -Path ${q(UNINSTALL_KEY)} -Name 'NoModify' -Value 1 -Type DWord")
            appendLine("Set-ItemProperty -Path ${q(UNINSTALL_KEY)} -Name 'NoRepair' -Value 1 -Type DWord")
        }
        Windows.powershell(script)
    }

    private fun linuxDesktopEntry(dir: File) {
        val apps = File(Platform.dataHome, "applications").apply { mkdirs() }
        val icon = dir.walkTopDown().firstOrNull { it.extension == "png" }?.path.orEmpty()
        File(apps, "m3e-launcher.desktop").writeText(
            "[Desktop Entry]\nType=Application\nName=$APP_NAME\nExec=\"${exeIn(dir).path}\"\nIcon=$icon\nCategories=Game;\nTerminal=false\n",
        )
    }

    /** Removes shortcuts and the registry entry, then deletes the app folder once this process has exited. */
    fun uninstall(deleteData: Boolean, dataDir: File) {
        val dir = DeltaUpdate.installRoot() ?: return
        when (Platform.os) {
            Os.WINDOWS -> {
                Windows.powershell(
                    """
                    Remove-Item (Join-Path ([Environment]::GetFolderPath('Programs')) '$APP_NAME.lnk') -ErrorAction SilentlyContinue
                    Remove-Item (Join-Path ([Environment]::GetFolderPath('Desktop')) '$APP_NAME.lnk') -ErrorAction SilentlyContinue
                    Remove-Item -Path ${q(UNINSTALL_KEY)} -Recurse -ErrorAction SilentlyContinue
                    """.trimIndent(),
                )
                val f = File.createTempFile("m3e-uninstall-", ".ps1")
                val text = buildString {
                    appendLine("Wait-Process -Id ${ProcessHandle.current().pid()} -ErrorAction SilentlyContinue")
                    appendLine("Start-Sleep -Milliseconds 500")
                    appendLine("for (\$i = 0; \$i -lt 20 -and (Test-Path -LiteralPath ${q(dir.path)}); \$i++) {")
                    appendLine("  Remove-Item -LiteralPath ${q(dir.path)} -Recurse -Force -ErrorAction SilentlyContinue; Start-Sleep -Milliseconds 500")
                    appendLine("}")
                    if (deleteData) appendLine("Remove-Item -LiteralPath ${q(dataDir.path)} -Recurse -Force -ErrorAction SilentlyContinue")
                    appendLine("Remove-Item -LiteralPath \$MyInvocation.MyCommand.Path -Force")
                }
                f.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8))
                Windows.runHidden("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", f.path)
            }
            else -> { // files can be deleted while running here
                File(Platform.dataHome, "applications/m3e-launcher.desktop").delete()
                dir.deleteRecursively()
                if (deleteData) dataDir.deleteRecursively()
            }
        }
    }

    fun launch(dir: File) {
        if (Platform.os == Os.MAC) ProcessBuilder("open", "-n", dir.path).start() else ProcessBuilder(exeIn(dir).path).directory(dir).start()
    }
}
