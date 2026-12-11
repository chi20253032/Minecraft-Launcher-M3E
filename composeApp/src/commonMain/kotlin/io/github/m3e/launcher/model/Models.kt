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
    val notes: String = "",
    val group: String = "",
    /** Path of a custom icon image (png), or null for the generated shape avatar. */
    val iconPath: String? = null,
    val playTimeMs: Long = 0,
    /** Join on launch: "world:<folder>" or "server:<host[:port]>". */
    val quickPlay: String? = null,
    /** Zip worlds into backups/ before each launch. */
    val autoBackup: Boolean = false,
    /** Modpack this instance came from, to offer pack updates. */
    val pack: PackOrigin? = null,
)

@Serializable
data class PackOrigin(
    val provider: String,
    val projectId: String,
    val versionId: String,
    val versionName: String,
    /** Files (relative to the game dir) that the pack installed; replaced on update. */
    val files: List<String> = emptyList(),
)

@Serializable
data class ModSet(val name: String, val projects: List<SavedProject>)

@Serializable
data class SavedProject(val provider: String, val id: String, val title: String, val kind: String = "MOD", val iconUrl: String? = null)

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
    /** KEEP, MINIMIZE or CLOSE the launcher window once the game starts. */
    val afterLaunch: String = "KEEP",
    val fontScale: Float = 1f,
    val highContrast: Boolean = false,
    val compactLayout: Boolean = false,
    /** Derive the theme colour from the signed-in player's skin. */
    val skinTheme: Boolean = false,
    val onboardingDone: Boolean = false,
    /** Offer pre-release launcher updates. */
    val betaUpdates: Boolean = false,
    val favorites: List<SavedProject> = emptyList(),
    val recent: List<SavedProject> = emptyList(),
    val modSets: List<ModSet> = emptyList(),
    /** Instance sort: RECENT, NAME, VERSION, PLAYTIME. */
    val instanceSort: String = "RECENT",
    /** World backups kept per world. */
    val backupKeep: Int = 10,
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
