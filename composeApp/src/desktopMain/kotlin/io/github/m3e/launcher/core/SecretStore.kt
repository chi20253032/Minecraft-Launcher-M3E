package io.github.m3e.launcher.core

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Stores account tokens in the operating system's credential store:
 *  - macOS: Keychain (`security`)
 *  - Linux: Secret Service / GNOME Keyring / KWallet (`secret-tool`)
 *  - Windows: DPAPI-encrypted file (bound to the Windows user account)
 * Falls back to an owner-only file when no store is available.
 * Secrets are always passed through stdin, never on the command line.
 */
interface SecretStore {
    val name: String
    fun get(account: String): String?
    fun put(account: String, secret: String)
    fun delete(account: String)

    companion object {
        const val SERVICE = "M3ELauncher"

        fun forPlatform(dir: File): SecretStore {
            val candidate: SecretStore? = when (Platform.os) {
                Os.MAC -> MacKeychain()
                Os.LINUX -> LinuxSecretService()
                Os.WINDOWS -> WindowsDpapi(File(dir, "secrets"))
            }
            val wrapped = candidate?.let(::wrapForPlatform)
            return wrapped?.takeIf { runCatching { it.selfTest() }.getOrDefault(false) } ?: FileSecretStore(File(dir, "secrets"))
        }
    }
}

private fun SecretStore.selfTest(): Boolean {
    val probe = "__probe__"
    put(probe, "ok")
    val ok = get(probe) == "ok"
    delete(probe)
    return ok
}

private fun run(cmd: List<String>, stdin: String? = null): Pair<Int, String> {
    val p = ProcessBuilder(cmd).redirectErrorStream(false).start()
    p.outputStream.use { if (stdin != null) it.write(stdin.toByteArray()) }
    val out = p.inputStream.bufferedReader().readText()
    p.errorStream.readAllBytes()
    if (!p.waitFor(15, TimeUnit.SECONDS)) { p.destroyForcibly(); return -1 to "" }
    return p.exitValue() to out
}

class MacKeychain : SecretStore {
    override val name = "macOS Keychain"
    override fun get(account: String): String? {
        val (code, out) = run(listOf("security", "find-generic-password", "-s", SecretStore.SERVICE, "-a", account, "-w"))
        return if (code == 0) out.trimEnd('\n') else null
    }
    override fun put(account: String, secret: String) {
        // `security -i` reads commands from stdin, so the secret never appears in the process list.
        val b64 = Base64.getEncoder().encodeToString(secret.toByteArray())
        val (code, _) = run(listOf("security", "-i"),
            "add-generic-password -U -s ${SecretStore.SERVICE} -a $account -w $b64\n")
        check(code == 0) { "Keychain write failed" }
    }
    override fun delete(account: String) { run(listOf("security", "delete-generic-password", "-s", SecretStore.SERVICE, "-a", account)) }
}

/** On macOS the value is stored base64-encoded (see [MacKeychain.put]); decode transparently. */
private class DecodingStore(private val inner: SecretStore) : SecretStore by inner {
    override fun get(account: String): String? = inner.get(account)?.let { runCatching { String(Base64.getDecoder().decode(it)) }.getOrNull() }
}

class LinuxSecretService : SecretStore {
    override val name = "Secret Service"
    override fun get(account: String): String? {
        val (code, out) = run(listOf("secret-tool", "lookup", "service", SecretStore.SERVICE, "account", account))
        return if (code == 0 && out.isNotEmpty()) out else null
    }
    override fun put(account: String, secret: String) {
        val (code, _) = run(listOf("secret-tool", "store", "--label=${SecretStore.SERVICE} ($account)", "service", SecretStore.SERVICE, "account", account), secret)
        check(code == 0) { "secret-tool store failed" }
    }
    override fun delete(account: String) { run(listOf("secret-tool", "clear", "service", SecretStore.SERVICE, "account", account)) }
}

/** Encrypts with Windows DPAPI via PowerShell (only the same Windows user can decrypt). */
class WindowsDpapi(private val dir: File) : SecretStore {
    override val name = "Windows DPAPI"
    private fun file(account: String) = File(dir, "$account.dpapi")
    private val ps = listOf("powershell", "-NoProfile", "-NonInteractive", "-Command")

    override fun get(account: String): String? {
        val f = file(account); if (!f.isFile) return null
        val script = "Add-Type -AssemblyName System.Security; \$b=[Convert]::FromBase64String([Console]::In.ReadToEnd().Trim()); " +
            "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::Unprotect(\$b,\$null,'CurrentUser'))"
        val (code, out) = run(ps + script, f.readText())
        return if (code == 0) String(Base64.getDecoder().decode(out.trim())) else null
    }
    override fun put(account: String, secret: String) {
        dir.mkdirs()
        val script = "Add-Type -AssemblyName System.Security; \$b=[Convert]::FromBase64String([Console]::In.ReadToEnd().Trim()); " +
            "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::Protect(\$b,\$null,'CurrentUser'))"
        val (code, out) = run(ps + script, Base64.getEncoder().encodeToString(secret.toByteArray()))
        check(code == 0 && out.isNotBlank()) { "DPAPI encryption failed" }
        file(account).writeText(out.trim())
    }
    override fun delete(account: String) { file(account).delete() }
}

/** Last resort: plain file readable only by the current user. */
class FileSecretStore(private val dir: File) : SecretStore {
    override val name = "file"
    private fun file(account: String) = File(dir, "$account.secret")
    override fun get(account: String): String? = file(account).takeIf { it.isFile }?.readText()
    override fun put(account: String, secret: String) {
        dir.mkdirs()
        val f = file(account)
        f.writeText("")
        runCatching { Files.setPosixFilePermissions(f.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)) }
            .onFailure { f.setReadable(false, false); f.setReadable(true, true) }
        f.writeText(secret)
    }
    override fun delete(account: String) { file(account).delete() }
}

internal fun wrapForPlatform(s: SecretStore): SecretStore = if (s is MacKeychain) DecodingStore(s) else s
