package io.github.m3e.launcher.core

import java.io.File

/**
 * The launcher's window-less commands, for unattended installs and for the end-to-end test in CI:
 *   --setup --silent [--dir=<folder>]      install (and remove an old MSI copy)
 *   --uninstall --silent                   uninstall, keeping instances and settings
 *   --apply-update=<app zip> --silent      update this copy in place from a local file
 *   --version-file=<file>                  write version, install format and folder
 */
object Cli {
    /** Runs a silent command. Returns its exit code, or null when [args] ask for a normal start. */
    @Suppress("ReturnCount")
    fun run(args: List<String>): Int? {
        fun value(name: String) = args.firstOrNull { it.startsWith("--$name=") }?.substringAfter('=')
        value("version-file")?.let { out ->
            File(out).writeText("${Updater.currentVersion}\n${SelfInstall.kind()}\n${DeltaUpdate.installRoot()}\n")
            return 0
        }
        if ("--silent" !in args) return null
        return try {
            val zip = value("apply-update")
            when {
                zip != null -> applyUpdate(File(zip))
                "--setup" in args -> {
                    val dir = value("dir")?.let(::File) ?: SelfInstall.installedDir() ?: SelfInstall.defaultDir()
                    val used = SelfInstall.install(SelfInstall.Options(dir)) { _, _ -> }
                    if (SelfInstall.msiDir() != null) Migration.finish(used, restart = false)
                }
                "--uninstall" in args -> SelfInstall.uninstall(deleteData = false, Storage.defaultRoot())
                else -> return null
            }
            0
        } catch (e: java.io.IOException) { fail(e) } catch (e: IllegalArgumentException) { fail(e) } catch (e: IllegalStateException) { fail(e) }
    }

    private fun applyUpdate(zip: File) {
        val root = DeltaUpdate.installRoot() ?: error("Not running from a packaged app")
        check(DeltaUpdate.canUpdateInPlace(root)) { "Cannot write to $root" }
        val (reader, total) = DeltaUpdate.fileReader(zip)
        DeltaUpdate.applyZip(root, reader, total, restart = false) {}
    }

    /** There is no console on Windows, so the reason also goes to a file in the temporary folder. */
    private fun fail(e: Exception): Int {
        System.err.println(e)
        runCatching { File(System.getProperty("java.io.tmpdir"), "m3e-launcher-setup.log").writeText(Log.stackTrace(e)) }
        return 1
    }
}
