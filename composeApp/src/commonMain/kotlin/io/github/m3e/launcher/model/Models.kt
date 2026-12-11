package io.github.m3e.launcher.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    encodeDefaults = true
    prettyPrint = true
}

@Serializable
enum class LoaderType(val displayName: String, val modrinthId: String?, val curseForgeId: Int) {
    VANILLA("Vanilla", null, 0),
    FABRIC("Fabric", "fabric", 4),
    QUILT("Quilt", "quilt", 5),
    FORGE("Forge", "forge", 1),
    NEOFORGE("NeoForge", "neoforge", 6);
}

@Serializable
data class Account(
    val uuid: String,
    val name: String,
    val refreshToken: String,
    val accessToken: String = "",
    val accessTokenExpiresAt: Long = 0,
    val skinUrl: String? = null,
    /** [io.github.m3e.launcher.api.AuthMethod] name used to sign in; refresh must use the same one. */
    val authMethod: String = "AZURE",
)

@Serializable
data class Instance(
    val id: String,
    val name: String,
    val mcVersion: String,
    val loader: LoaderType = LoaderType.VANILLA,
    val loaderVersion: String? = null,
    /** Version id under versions/ that is actually launched (set after install). */
    val installedVersionId: String? = null,
    val memoryMb: Int? = null,
    val jvmArgs: String = "",
    val javaPath: String? = null,
    val createdAt: Long = 0,
    val lastPlayed: Long = 0,
    val importedFrom: String? = null,
)

@Serializable
data class Settings(
    val msaClientId: String = "",
    val curseForgeApiKey: String = "",
    val defaultMemoryMb: Int = 4096,
    val windowWidth: Int = 854,
    val windowHeight: Int = 480,
    val maxConcurrentDownloads: Int = 16,
    val darkTheme: Boolean? = null,
    val seedColor: Long = 0xFF3F7D3A,
    val selectedAccount: String? = null,
    /** null = follow the OS language. */
    val language: String? = null,
    val autoCheckUpdates: Boolean = true,
    /** User accepted the risks of the compatibility login (used only when no Azure client ID is set). */
    val compatLoginAccepted: Boolean = false,
)

/** Mod metadata stored next to installed files (mods/.m3e/<file>.json). */
@Serializable
data class InstalledContent(
    val fileName: String,
    val provider: String,
    val projectId: String,
    val versionId: String,
    val title: String,
    val versionName: String,
    val sha1: String? = null,
    val folder: String = "mods",
)
