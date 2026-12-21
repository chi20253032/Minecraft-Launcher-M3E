package io.github.m3e.launcher.core

import java.io.File

/**
 * Moves a copy installed by an OS package (the old MSI, a system-wide .deb, a read-only .app) to the
 * self-managed install that the M3E setup uses, so updates can replace only changed files from then on.
 * User data lives elsewhere (Storage.defaultRoot) and is not touched.
 */
object Migration {
    /** True when this running copy came from a package and should move to the self-managed install. */
    @Suppress("ReturnCount")
    fun needed(): Boolean {
        val root = DeltaUpdate.installRoot() ?: return false
        if (Storage.portableDir() != null || SelfInstall.isInstalledCopy()) return false
        if (System.getProperty("m3e.noMigration") != null) return false
        // Any packaged copy outside the setup's install is an old package (MSI/.dmg/.deb) or a freshly
        // unpacked download, and goes to the self-managed install
        return root.exists()
    }

    /** After the new copy is installed: removes the MSI once this process exits, then starts the new copy. */
    fun finish(newDir: File, restart: Boolean = true, options: SelfInstall.Options = SelfInstall.Options(newDir)) {
        when (Platform.os) {
            Os.WINDOWS -> {
                val exe = SelfInstall.exeIn(newDir).path.replace("'", "''")
                // The MSI's shortcuts have the same names as ours and go away with it, so ours are made again afterwards
                val links = SelfInstall.shortcutScript(newDir, options).replace("\n", "\n                    ")
                val script = """
                    Wait-Process -Id ${ProcessHandle.current().pid()} -ErrorAction SilentlyContinue
                    Start-Sleep -Milliseconds 500
                    ${'$'}keys = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*','HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*'
                    Get-ItemProperty ${'$'}keys -ErrorAction SilentlyContinue |
                      Where-Object { ${'$'}_.DisplayName -eq 'M3E Launcher' -and ${'$'}_.WindowsInstaller -eq 1 } |
                      ForEach-Object { Start-Process msiexec.exe -ArgumentList '/x', ${'$'}_.PSChildName, '/qn', '/norestart' -Wait }
                    $links
                    ${if (restart) "Start-Process -FilePath '$exe'" else ""}
                    Remove-Item -LiteralPath ${'$'}MyInvocation.MyCommand.Path -Force
                """.trimIndent()
                val f = File.createTempFile("m3e-migrate-", ".ps1")
                Windows.writeScript(f, script)
                Windows.runHidden("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", f.path)
            }
            else -> if (restart) SelfInstall.launch(newDir)
        }
    }
}
