package io.github.m3e.launcher.core

import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.AppJson
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.Settings
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

/**
 * Launcher directory layout:
 *   root/settings.json, accounts.json
 *   root/versions, libraries, assets, runtimes      (shared game files)
 *   root/instances/<id>/instance.json, minecraft/    (per-instance game dir)
 */
class Storage(
    val root: File = defaultRoot(),
    secretStore: SecretStore? = null,
) {
    /** Where account tokens live (OS keychain when available; a file next to the data in portable mode). */
    val secrets: SecretStore by lazy { secretStore ?: if (portableDir() != null && root == defaultRoot()) FileSecretStore(root) else SecretStore.forPlatform(root) }

    companion object {
        /** M3E_LAUNCHER_HOME, then portable mode, then the per-user data folder. */
        fun defaultRoot(): File =
            System.getenv("M3E_LAUNCHER_HOME")?.let(::File) ?: portableDir()?.let { File(it, "data") } ?: File(Platform.dataHome, "M3ELauncher")

        /**
         * Portable mode: a file named "portable.txt" next to the launcher executable (or one or two folders up,
         * for the Linux bin/ layout and macOS app bundles) keeps all data in a "data" folder beside it.
         */
        fun portableDir(): File? {
            val exe = System.getProperty("jpackage.app-path")?.let(::File) ?: return null
            return generateSequence(exe.parentFile) { it.parentFile }.take(4).firstOrNull { File(it, "portable.txt").isFile }
        }
    }

    val versions = File(root, "versions")
    val libraries = File(root, "libraries")
    val assets = File(root, "assets")
    val runtimes = File(root, "runtimes")
    val instancesDir = File(root, "instances")
    val cache = File(root, "cache")

    init { listOf(root, versions, libraries, assets, runtimes, instancesDir, cache).forEach { it.mkdirs() } }

    fun gameDir(inst: Instance) = File(instancesDir, "${inst.id}/minecraft").apply { mkdirs() }
    fun instanceDir(id: String) = File(instancesDir, id)

    fun loadSettings(): Settings = read(File(root, "settings.json"), Settings.serializer()) ?: Settings(
        msaClientId = System.getenv("M3E_MSA_CLIENT_ID").orEmpty(),
        curseForgeApiKey = System.getenv("CURSEFORGE_API_KEY").orEmpty(),
    )
    fun saveSettings(s: Settings) = write(File(root, "settings.json"), Settings.serializer(), s, secret = true)

    /** Profiles come from accounts.json; tokens come from [secrets]. Older files that still hold tokens are migrated. */
    fun loadAccounts(): List<Account> {
        val stored = read(File(root, "accounts.json"), ListSerializer(Account.serializer())) ?: return emptyList()
        val loaded = stored.map { a ->
            if (a.refreshToken.isNotEmpty()) a
            else secrets.get(a.uuid)?.let { raw -> runCatching { AppJson.decodeFromString(Tokens.serializer(), raw) }.getOrNull() }
                ?.let { t -> a.copy(refreshToken = t.refreshToken, accessToken = t.accessToken, accessTokenExpiresAt = t.accessTokenExpiresAt) } ?: a
        }
        if (stored.any { it.refreshToken.isNotEmpty() }) saveAccounts(loaded)
        return loaded
    }

    fun saveAccounts(list: List<Account>) {
        val previous = read(File(root, "accounts.json"), ListSerializer(Account.serializer())).orEmpty().map { it.uuid }
        for (a in list) secrets.put(a.uuid, AppJson.encodeToString(Tokens.serializer(), Tokens(a.refreshToken, a.accessToken, a.accessTokenExpiresAt)))
        for (gone in previous - list.map { it.uuid }.toSet()) secrets.delete(gone)
        val profilesOnly = list.map { it.copy(refreshToken = "", accessToken = "", accessTokenExpiresAt = 0) }
        write(File(root, "accounts.json"), ListSerializer(Account.serializer()), profilesOnly, secret = true)
    }

    @kotlinx.serialization.Serializable
    private data class Tokens(val refreshToken: String, val accessToken: String = "", val accessTokenExpiresAt: Long = 0)

    fun loadInstances(): List<Instance> = instancesDir.listFiles().orEmpty()
        .mapNotNull { read(File(it, "instance.json"), Instance.serializer()) }
        .sortedByDescending { maxOf(it.lastPlayed, it.createdAt) }

    fun saveInstance(inst: Instance) {
        instanceDir(inst.id).mkdirs()
        write(File(instanceDir(inst.id), "instance.json"), Instance.serializer(), inst)
    }

    fun deleteInstance(id: String) { instanceDir(id).deleteRecursively() }

    fun newInstanceId(name: String): String {
        val base = name.lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-').ifBlank { "instance" }
        var id = base; var i = 2
        while (instanceDir(id).exists()) id = "$base-${i++}"
        return id
    }

    private fun <T> read(f: File, s: KSerializer<T>): T? =
        if (f.isFile) runCatching { AppJson.decodeFromString(s, f.readText()) }.getOrNull() else null

    private fun <T> write(f: File, s: KSerializer<T>, v: T, secret: Boolean = false) {
        f.parentFile.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(AppJson.encodeToString(s, v))
        if (secret) restrictToOwner(tmp)
        Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    /** Refresh tokens are stored on disk readable only by the current user. */
    private fun restrictToOwner(f: File) {
        runCatching {
            Files.setPosixFilePermissions(f.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
        }.onFailure {
            f.setReadable(false, false); f.setReadable(true, true)
            f.setWritable(false, false); f.setWritable(true, true)
        }
    }
}
