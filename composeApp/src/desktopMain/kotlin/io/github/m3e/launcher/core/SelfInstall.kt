package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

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
    fun installedDir(): File? = registeredDir()?.takeIf { exeIn(it).isFile }

    /** A text value from an exported .reg file, where \ and " are written as \\ and \". */
    internal fun regValue(reg: String, name: String): String? = reg.lines().firstOrNull { it.startsWith("\"$name\"=\"") }
        ?.substringAfter("=\"")?.trim()?.removeSuffix("\"")?.replace(Regex("""\\(.)"""), "$1")

    /** The folder recorded by the M3E setup (Windows registry; the default folder elsewhere). */
    fun registeredDir(): File? = runCatching {
        if (Platform.os != Os.WINDOWS) return defaultDir().takeIf { exeIn(it).exists() }
        // "reg query" prints in the console's code page, which mangles e.g. a Japanese user name. An export is always UTF-16.
        val f = File.createTempFile("m3e-", ".reg")
        try {
            ProcessBuilder("reg", "export", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\M3ELauncher", f.path, "/y")
                .redirectErrorStream(true).start().let { it.inputStream.readBytes(); it.waitFor() }
            regValue(f.readText(Charsets.UTF_16), "InstallLocation")?.let(::File)
        } finally { f.delete() }
    }.getOrNull()

    /** The folder of a copy installed by the old per-user MSI. */
    fun msiDir(): File? = if (Platform.os != Os.WINDOWS) null
    else System.getenv("LOCALAPPDATA")?.let { File(it, APP_NAME) }?.takeIf { exeIn(it).isFile }

    /** Top-level names that belong to the app. Nothing else in an install folder is ever deleted. */
    private val OWNED: List<String> get() = when (Platform.os) {
        Os.WINDOWS -> listOf("app", "runtime", "$APP_NAME.exe", "$APP_NAME.ico")
        Os.MAC -> listOf("Contents")
        Os.LINUX -> listOf("bin", "lib")
    } + ".update"

    /**
     * The folder that will really be used for a chosen one. A folder that already holds other things (D:\\Games)
     * gets its own subfolder, so the app never shares a folder with the user's files.
     */
    fun targetFor(chosen: File): File {
        val dir = chosen.absoluteFile
        val free = !dir.exists() || dir.isDirectory && dir.list().isNullOrEmpty() || exeIn(dir).isFile
        return if (free) dir else File(dir, if (Platform.os == Os.MAC) "$APP_NAME.app" else APP_NAME)
    }

    /** Copies the app and creates shortcuts. [onProgress] gets (done, total) file counts. Returns the folder used. */
    fun install(o: Options, onProgress: (Int, Int) -> Unit): File {
        val src = DeltaUpdate.installRoot() ?: error("Not running from a packaged app")
        // The old MSI's folder is not reused: removing the MSI afterwards would delete the new files with it
        val dir = targetFor(if (msiDir()?.canonicalFile == o.dir.canonicalFile) defaultDir() else o.dir)
        require(src.canonicalFile != dir.canonicalFile) { "Already installed here" }
        require(OWNED.none { File(dir, it).exists() } || exeIn(dir).isFile) { tr("インストール先に別のファイルがあります: {0}", dir.path) }
        try { copyApp(src, dir, onProgress) } finally {
            File(dir, ".update").deleteTree()
            if (dir.list()?.isEmpty() == true) dir.delete()
        }
        when (Platform.os) {
            Os.WINDOWS -> registerWindows(dir, o)
            Os.LINUX -> if (o.startMenu) linuxDesktopEntry(dir)
            Os.MAC -> Unit // ~/Applications already shows up in Launchpad
        }
        return dir
    }

    /** Copies next to the target first and then swaps, so a full disk or a running launcher cannot leave half an install. */
    internal fun copyApp(src: File, dir: File, onProgress: (Int, Int) -> Unit) {
        val work = File(dir, ".update").apply { deleteTree() }
        val fresh = File(work, "files")
        val old = File(work, "old").apply { mkdirs() }
        val files = Files.walk(src.toPath()).use { w -> w.filter { !Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.toList() }
            .map { it.toFile() }.filter { it.relativeTo(src).path.substringBefore(File.separatorChar).let { top -> top in OWNED && top != ".update" } }
        files.forEachIndexed { i, f ->
            val t = File(fresh, f.relativeTo(src).path)
            t.parentFile.mkdirs()
            Files.copy(f.toPath(), t.toPath(), LinkOption.NOFOLLOW_LINKS, StandardCopyOption.COPY_ATTRIBUTES)
            onProgress(i + 1, files.size)
        }
        val undo = ArrayDeque<() -> Unit>()
        fun move(from: File, to: File) {
            Files.move(from.toPath(), to.toPath())
            undo.addFirst { Files.move(to.toPath(), from.toPath()) }
        }
        try {
            OWNED.filter { it != ".update" }.forEach { name ->
                if (File(dir, name).exists()) move(File(dir, name), File(old, name))
                if (File(fresh, name).exists()) move(File(fresh, name), File(dir, name))
            }
        } catch (e: java.io.IOException) {
            undo.forEach { runCatching(it) }
            throw java.io.IOException(tr("ファイルを入れ替えられませんでした。ランチャーを閉じてからやり直してください ({0})", e.message), e)
        }
    }

    private fun q(s: String) = Windows.quote(s)

    /** In-place updates change the version, so the "Installed apps" entry is corrected at the next start. */
    fun refreshRegistration() {
        if (Platform.os != Os.WINDOWS || kind() != Kind.NEW || registeredDir() == null) return
        ProcessBuilder("reg", "add", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\M3ELauncher",
            "/v", "DisplayVersion", "/t", "REG_SZ", "/d", Updater.currentVersion, "/f").redirectErrorStream(true).start()
            .let { it.inputStream.readBytes(); it.waitFor() }
    }

    /** PowerShell lines that create the shortcuts to the copy in [dir]. */
    internal fun shortcutScript(dir: File, o: Options): String = buildString {
        val exe = exeIn(dir).path
        val ico = File(dir, "$APP_NAME.ico").takeIf { it.exists() }?.path ?: exe
        appendLine("\$ws = New-Object -ComObject WScript.Shell")
        appendLine("function Link(\$path) {")
        appendLine("  \$l = \$ws.CreateShortcut(\$path); \$l.TargetPath = ${q(exe)}; \$l.WorkingDirectory = ${q(dir.path)}; \$l.IconLocation = ${q(ico)}; \$l.Save()")
        appendLine("}")
        if (o.startMenu) appendLine("Link (Join-Path ([Environment]::GetFolderPath('Programs')) '$APP_NAME.lnk')")
        if (o.desktopShortcut) appendLine("Link (Join-Path ([Environment]::GetFolderPath('Desktop')) '$APP_NAME.lnk')")
    }

    private fun registerWindows(dir: File, o: Options) {
        val exe = exeIn(dir).path
        val ico = File(dir, "$APP_NAME.ico").takeIf { it.exists() }?.path ?: exe
        val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024
        val script = buildString {
            append(shortcutScript(dir, o))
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

    /**
     * Removes shortcuts and the registry entry, then deletes the app's own files once this process has exited.
     * The folder itself goes only when nothing else is left in it.
     */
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
                    appendLine("\$own = @(${OWNED.joinToString(",") { q(File(dir, it).path) }})")
                    appendLine("for (\$i = 0; \$i -lt 20 -and (\$own | Where-Object { Test-Path -LiteralPath \$_ }); \$i++) {")
                    appendLine("  \$own | ForEach-Object { Remove-Item -LiteralPath \$_ -Recurse -Force -ErrorAction SilentlyContinue }; Start-Sleep -Milliseconds 500")
                    appendLine("}")
                    appendLine("if (-not (Get-ChildItem -LiteralPath ${q(dir.path)} -Force)) { Remove-Item -LiteralPath ${q(dir.path)} -Force }")
                    if (deleteData) appendLine("Remove-Item -LiteralPath ${q(dataDir.path)} -Recurse -Force -ErrorAction SilentlyContinue")
                    appendLine("Remove-Item -LiteralPath \$MyInvocation.MyCommand.Path -Force")
                }
                Windows.writeScript(f, text)
                Windows.runHidden("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", f.path)
            }
            else -> { // files can be deleted while running here
                File(Platform.dataHome, "applications/m3e-launcher.desktop").delete()
                deleteOwned(dir)
                if (deleteData) dataDir.deleteTree()
            }
        }
    }

    internal fun deleteOwned(dir: File) {
        OWNED.forEach { File(dir, it).deleteTree() }
        if (dir.list().isNullOrEmpty()) dir.delete()
    }

    fun launch(dir: File) {
        if (Platform.os == Os.MAC) ProcessBuilder("open", "-n", dir.path).start() else ProcessBuilder(exeIn(dir).path).directory(dir).start()
    }
}
