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
    fun finish(newDir: File) {
        when (Platform.os) {
            Os.WINDOWS -> {
                val exe = SelfInstall.exeIn(newDir).path.replace("'", "''")
                val script = """
                    Wait-Process -Id ${ProcessHandle.current().pid()} -ErrorAction SilentlyContinue
                    Start-Sleep -Milliseconds 500
                    ${'$'}keys = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*','HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*'
                    Get-ItemProperty ${'$'}keys -ErrorAction SilentlyContinue |
                      Where-Object { ${'$'}_.DisplayName -eq 'M3E Launcher' -and ${'$'}_.WindowsInstaller -eq 1 } |
                      ForEach-Object { Start-Process msiexec.exe -ArgumentList '/x', ${'$'}_.PSChildName, '/qn', '/norestart' -Wait }
                    Start-Process -FilePath '$exe'
                    Remove-Item -LiteralPath ${'$'}MyInvocation.MyCommand.Path -Force
                """.trimIndent()
                val f = File.createTempFile("m3e-migrate-", ".ps1")
                f.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + script.toByteArray(Charsets.UTF_8))
                Windows.runHidden("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", f.path)
            }
            else -> SelfInstall.launch(newDir)
        }
    }
}
