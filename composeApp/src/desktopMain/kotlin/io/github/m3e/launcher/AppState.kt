package io.github.m3e.launcher

import io.github.m3e.launcher.i18n.tr

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.m3e.launcher.api.ContentKind
import io.github.m3e.launcher.api.CurseForgeApi
import io.github.m3e.launcher.api.DeviceCode
import io.github.m3e.launcher.api.LoaderMeta
import io.github.m3e.launcher.api.AuthMethod
import io.github.m3e.launcher.api.MicrosoftAuth
import io.github.m3e.launcher.api.MojangApi
import io.github.m3e.launcher.api.ModrinthApi
import io.github.m3e.launcher.api.ProjectFile
import io.github.m3e.launcher.api.VersionManifest
import io.github.m3e.launcher.api.createHttpClient
import io.github.m3e.launcher.core.Downloader
import io.github.m3e.launcher.core.GameInstaller
import io.github.m3e.launcher.core.GameLauncher
import io.github.m3e.launcher.core.ImportCandidate
import io.github.m3e.launcher.core.Importer
import io.github.m3e.launcher.core.InstallResult
import io.github.m3e.launcher.core.JavaManager
import io.github.m3e.launcher.core.ModManager
import io.github.m3e.launcher.core.ModpackManager
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.core.Progress
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import io.github.m3e.launcher.model.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class Destination { HOME, INSTANCES, DISCOVER, IMPORT, ACCOUNTS, SETTINGS, RECORDS }

/**
 * How to start a game. With [onExit] the caller handles the end itself (it gets true after a crash) and the usual
 * crash dialog is not shown.
 */
class GameRun(val checkMods: Boolean = true, val onExit: ((crashed: Boolean) -> Unit)? = null)

class AppState(internal val scope: CoroutineScope, val storage: Storage = Storage()) {
    val http = createHttpClient()
    val snackbar = SnackbarHostState()

    var settings by mutableStateOf(storage.loadSettings()); private set
    val accounts = mutableStateListOf<Account>().apply { addAll(storage.loadAccounts()) }
    val instances = mutableStateListOf<Instance>().apply { addAll(storage.loadInstances()) }
    var manifest by mutableStateOf<VersionManifest?>(null); private set

    var destination by mutableStateOf(Destination.HOME)
    var openInstanceId by mutableStateOf<String?>(null)
    /** Instance the Discover screen installs into. */
    var discoverTarget by mutableStateOf<String?>(null)
    var discoverQuery by mutableStateOf("")
    var showOnboarding by mutableStateOf(false)
    fun finishOnboarding() { showOnboarding = false; updateSettings { it.copy(onboardingDone = true) } }

    /** True when Mojang's servers could not be reached at startup. */
    var offline by mutableStateOf(false)


    /** Progress of running jobs keyed by instance id (or "login", "import"). */
    val progress = mutableStateMapOf<String, Progress>()
    val running = mutableStateMapOf<String, Process>()
    val logs = mutableStateMapOf<String, List<String>>()

    var deviceCode by mutableStateOf<DeviceCode?>(null); private set
    private var loginJob: Job? = null

    internal val mojang = MojangApi(http)
    val loaderMeta = LoaderMeta(http)
    internal val downloader = Downloader(http) { settings.maxConcurrentDownloads }
    internal val java = JavaManager(storage, http, mojang, downloader)
    internal val installer = GameInstaller(storage, mojang, loaderMeta, downloader, java)
    private val launcher = GameLauncher(storage)
    private var cfApi = CurseForgeApi(http, settings.curseForgeApiKey)
    val curseForge get() = cfApi
    val modrinth = ModrinthApi(http)
    val mods = ModManager(storage, downloader, modrinth) { cfApi }
    val modpacks = ModpackManager(storage, downloader) { cfApi }
    val importer = Importer(storage)
    val tools = io.github.m3e.launcher.core.InstanceTools(storage)
    val javaInstalls by lazy { java.detectInstalled() }
    /** Set by the window: "MINIMIZE" / "CLOSE" / "RESTORE". */
    var windowAction: (String) -> Unit = {}
    val updater = io.github.m3e.launcher.core.Updater(http, downloader, storage.cache)
    var appUpdate by mutableStateOf<io.github.m3e.launcher.core.AppUpdate?>(null); private set

    /** Microsoft sign-in (and therefore playing) needs an approved Azure client ID. */
    val loginAvailable: Boolean get() = settings.msaClientId.isNotBlank() || settings.compatLoginAccepted

    /** Own Azure app when configured, otherwise the opt-in compatibility login. */
    val preferredAuthMethod: AuthMethod get() = if (settings.msaClientId.isNotBlank()) AuthMethod.AZURE else AuthMethod.COMPAT

    internal fun auth(method: AuthMethod) = MicrosoftAuth(http, settings.msaClientId, method)

    fun setCompatLogin(accepted: Boolean) = updateSettings { it.copy(compatLoginAccepted = accepted) }

    val selectedAccount: Account? get() = accounts.firstOrNull { it.uuid == settings.selectedAccount } ?: accounts.firstOrNull()

    /** Error shown in a dialog with copy / open-log buttons. */
    var errorDialog by mutableStateOf<String?>(null)
    /** Crash diagnosis of the last abnormal exit: (instance, findings). */
    var crashDialog by mutableStateOf<Pair<Instance, List<io.github.m3e.launcher.core.Diagnosis>>?>(null)
    /** True when [crashDialog] comes from the pre-launch check rather than a crash. */
    var precheckTitle by mutableStateOf(false)
    private val skipPrecheck = HashMap<String, Boolean>()

    init {
        io.github.m3e.launcher.core.Log.init(File(storage.root, "logs"))
        io.github.m3e.launcher.core.Log.i("M3E Launcher ${io.github.m3e.launcher.core.Updater.currentVersion} on ${System.getProperty("os.name")} / Java ${System.getProperty("java.version")}")
        applyLanguage()
        showOnboarding = !settings.onboardingDone && accounts.isEmpty() && instances.isEmpty()
        if (settings.autoCheckUpdates) checkForAppUpdate(manual = false)
        scope.launch {
            val cacheFile = File(storage.cache, "version_manifest_v2.json")
            val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            runCatching { manifest = mojang.manifest() }
                .onSuccess { runCatching { cacheFile.parentFile.mkdirs(); cacheFile.writeText(json.encodeToString(VersionManifest.serializer(), manifest!!)) } }
                .onFailure { e ->
                    // Offline: use the copy from the last successful start so installed versions still launch.
                    manifest = runCatching { json.decodeFromString(VersionManifest.serializer(), cacheFile.readText()) }.getOrNull()
                    offline = true
                    notify(if (manifest != null) tr("オフラインです。保存済みのバージョン一覧を使います") else tr("バージョン一覧を取得できません: {0}", e.message))
                }
        }
    }


    /** Ctrl+K command palette. */
    var paletteOpen by mutableStateOf(false)

    /** Global shortcuts: Ctrl+K palette, Ctrl+1…6 pages, Ctrl+Enter play last instance, Esc back. */
    @Suppress("CyclomaticComplexMethod")
    fun onKey(e: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return false
        val ctrl = e.isCtrlPressed || e.isMetaPressed
        val k = e.key
        return when {
            ctrl && k == Key.K -> { paletteOpen = !paletteOpen; true }
            ctrl && k in navKeys -> { destination = Destination.entries[navKeys.indexOf(k)]; openInstanceId = null; true }
            ctrl && k == Key.Enter -> { instances.maxByOrNull { it.lastPlayed }?.let { play(it) }; true }
            k == Key.Escape && paletteOpen -> { paletteOpen = false; true }
            k == Key.Escape && openInstanceId != null -> { openInstanceId = null; true }
            else -> false
        }
    }
    private val navKeys = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven)

    fun notify(msg: String) { scope.launch { snackbar.showSnackbar(msg, withDismissAction = true) } }

    private val jobs = HashMap<String, Job>()

    /** Cancels a running download / install job shown in the queue. */
    fun cancelJob(key: String) { jobs[key]?.cancel(); progress.remove(key); instance(key)?.let(::kill) }

    internal fun guarded(key: String?, block: suspend () -> Unit): Job = scope.launch {
        try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
            io.github.m3e.launcher.core.Log.e("[$key] ${e.message}", e)
            val msg = e.message ?: e.toString()
            if (msg.length > 120 || e !is io.github.m3e.launcher.api.ApiException) errorDialog = msg else notify(msg)
        } finally { if (key != null) { progress.remove(key); jobs.remove(key) } }
    }.also { j -> if (key != null) jobs[key] = j }

    // ------------------------------------------------------------ settings

    fun updateSettings(transform: (Settings) -> Settings) {
        val old = settings
        settings = transform(settings)
        storage.saveSettings(settings)
        if (old.curseForgeApiKey != settings.curseForgeApiKey) cfApi = CurseForgeApi(http, settings.curseForgeApiKey)
        if (old.language != settings.language) applyLanguage()
    }

    private fun applyLanguage() {
        io.github.m3e.launcher.i18n.I18n.language = settings.language
            ?: if (Locale.getDefault().language == "ja") "ja" else "en"
    }

    // ------------------------------------------------------------ app updates

    fun checkForAppUpdate(manual: Boolean) = scope.launch {
        val u = runCatching { updater.check(beta = settings.betaUpdates) }.getOrNull()
        appUpdate = u
        if (manual) notify(if (u != null) tr("新しいバージョン {0} があります", u.version) else tr("最新のバージョンです ({0})", io.github.m3e.launcher.core.Updater.currentVersion))
    }

    fun installAppUpdate() {
        val u = appUpdate ?: return
        guarded("update") {
            when (updater.install(u) { progress["update"] = it }) {
                io.github.m3e.launcher.core.UpdateResult.RESTART_NOW -> { io.github.m3e.launcher.core.Updater.relaunch(); kotlin.system.exitProcess(0) }
                io.github.m3e.launcher.core.UpdateResult.RESTARTED_LATER -> kotlin.system.exitProcess(0) // a hidden helper swaps the files and restarts
                io.github.m3e.launcher.core.UpdateResult.OPENED_INSTALLER ->
                    if (Platform.os == io.github.m3e.launcher.core.Os.WINDOWS) kotlin.system.exitProcess(0)
                    else notify(tr("ダウンロードした zip を展開して起動すると、インストール画面が出ます"))
                io.github.m3e.launcher.core.UpdateResult.OPENED_PAGE -> Unit
            }
        }
    }

    // ------------------------------------------------------------ accounts

    fun startLogin() {
        loginJob?.cancel()
        loginJob = guarded("login") {
            if (!loginAvailable) throw io.github.m3e.launcher.api.ApiException(tr("Azure アプリのクライアント ID が未設定です。設定画面で入力してください"))
            val auth = auth(preferredAuthMethod)
            val code = auth.requestDeviceCode()
            deviceCode = code
            try {
                val account = auth.completeDeviceCode(code)
                saveAccount(account)
                updateSettings { it.copy(selectedAccount = account.uuid) }
                notify(tr("{0} としてログインしました", account.name))
            } finally { deviceCode = null }
        }
    }

    fun cancelLogin() { loginJob?.cancel(); deviceCode = null }

    internal fun saveAccount(a: Account) {
        val i = accounts.indexOfFirst { it.uuid == a.uuid }
        if (i >= 0) accounts[i] = a else accounts += a
        storage.saveAccounts(accounts.toList())
    }

    fun removeAccount(a: Account) { accounts.removeAll { it.uuid == a.uuid }; storage.saveAccounts(accounts.toList()) }
    fun selectAccount(a: Account) = updateSettings { it.copy(selectedAccount = a.uuid) }

    /** Games the player stopped: their exit code is no crash. */
    private val stopped: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun kill(inst: Instance) { running[inst.id]?.let { stopped += inst.id; it.destroy() } }

    // ------------------------------------------------------------ controllers

    /** Multiplayer list, server ping and the local server. */
    val servers = ServerController(this)
    /** Skins and capes. */
    val profiles = ProfileController(this)
    /** Favourites, recently viewed projects and mod sets. */
    val library = LibraryController(this)
    /** Repair, safe mode and the search for a broken mod. */
    val trouble = TroubleController(this)
    /** Play records, full backup and clean-up. */
    val data = DataController(this)

    // ------------------------------------------------------------ instances

    fun instance(id: String?) = instances.firstOrNull { it.id == id }

    fun saveInstance(inst: Instance) {
        storage.saveInstance(inst)
        val i = instances.indexOfFirst { it.id == inst.id }
        if (i >= 0) instances[i] = inst else instances.add(0, inst)
    }

    fun createInstance(name: String, mc: String, loader: LoaderType, loaderVersion: String?, withApi: Boolean = false) {
        val inst = Instance(storage.newInstanceId(name), name.ifBlank { mc }, mc, loader, loaderVersion, createdAt = System.currentTimeMillis())
        saveInstance(inst)
        notify(tr("「{0}」を作成しました", inst.name))
        if (withApi) apiProjectFor(loader)?.let { (id, title) ->
            guarded("api:${inst.id}") {
                progress["api:${inst.id}"] = Progress(tr("{0} をインストール中", title))
                val f = io.github.m3e.launcher.api.VersionPicker.recommended(modrinth.versions(id, mc, loader), mc) ?: return@guarded
                mods.install(inst, f, ContentKind.MOD, title)
            }
        }
    }

    /** Fabric API / QFAPI: almost every Fabric or Quilt mod needs it. */
    fun apiProjectFor(loader: LoaderType): Pair<String, String>? = when (loader) {
        LoaderType.FABRIC -> "P7dR8mSH" to "Fabric API"
        LoaderType.QUILT -> "qvIfYCYJ" to "QFAPI / QSL"
        else -> null
    }

    fun deleteInstance(inst: Instance) {
        storage.deleteInstance(inst.id); instances.removeAll { it.id == inst.id }
        if (openInstanceId == inst.id) openInstanceId = null
    }

    /** Starts the game. Returns the job that prepares and starts it, or null when that is not possible now. */
    @Suppress("ReturnCount")
    fun play(inst: Instance, run: GameRun = GameRun()): Job? {
        if (running.containsKey(inst.id) || progress.containsKey(inst.id)) return null
        if (run.onExit == null && trouble.searches.containsKey(inst.id)) { trouble.openSearch = inst.id; return null }
        val account = selectedAccount ?: kotlin.run { notify(tr("先に Microsoft アカウントでログインしてください")); destination = Destination.ACCOUNTS; return null }
        return guarded(inst.id) {
            val game = prepareGame(inst, account, run) ?: return@guarded
            val proc = withContext(Dispatchers.IO) { launcher.start(game.instance, game.command) }
            stopped -= inst.id
            running[inst.id] = proc
            logs[inst.id] = listOf("> " + game.shown)
            progress.remove(inst.id)
            io.github.m3e.launcher.core.Log.i("launched ${inst.id} (${game.instance.installedVersionId})")
            when (settings.afterLaunch) { "MINIMIZE" -> windowAction("MINIMIZE"); "CLOSE" -> windowAction("HIDE") }
            val startedAt = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                val buf = ArrayList<String>()
                var lastFlush = 0L
                proc.inputStream.bufferedReader().useLines { lines ->
                    for (l in lines) {
                        buf += l
                        val now = System.currentTimeMillis()
                        if (now - lastFlush > 250) { flushLog(inst.id, buf); lastFlush = now }
                    }
                }
                flushLog(inst.id, buf)
                val code = proc.waitFor()
                running.remove(inst.id)
                onGameExit(game.instance, startedAt, code, run)
            }
        }
    }

    /** Command line of a game that is ready to start. [shown] is the same without the access token. */
    internal class PreparedGame(val instance: Instance, val command: List<String>, val shown: String)

    /** Replaced in tests, which have neither an account nor the game. */
    internal var prepareGame: suspend (Instance, Account, GameRun) -> PreparedGame? = ::prepare

    /** Signs in, downloads what is missing and checks the mods. Null when mods are missing and the player has to decide. */
    private suspend fun prepare(inst: Instance, account: Account, run: GameRun): PreparedGame? {
        progress[inst.id] = Progress(tr("アカウントを確認中"))
        val method = runCatching { AuthMethod.valueOf(account.authMethod) }.getOrDefault(AuthMethod.AZURE)
        val fresh = auth(method).ensureFresh(account)
        if (fresh !== account) saveAccount(fresh)
        val (installed, version) = installer.install(inst) { progress[inst.id] = it }
        if (run.checkMods && inst.loader != LoaderType.VANILLA && skipPrecheck.remove(inst.id) == null) {
            val missing = withContext(Dispatchers.IO) { io.github.m3e.launcher.core.ModMetadata.missing(File(storage.gameDir(inst), "mods")) }
            if (missing.isNotEmpty()) {
                saveInstance(installed)
                crashDialog = installed to (missing.map { m ->
                    io.github.m3e.launcher.core.Diagnosis(tr("前提 Mod「{0}」がありません", m.modId), tr("必要としている Mod: {0}", m.requiredBy.joinToString(", ")),
                        io.github.m3e.launcher.core.CrashFix.InstallMod(m.modId))
                } + io.github.m3e.launcher.core.Diagnosis(tr("このまま起動する"), tr("検出が間違っている場合はこちら"), io.github.m3e.launcher.core.CrashFix.LaunchAnyway))
                precheckTitle = true
                return null
            }
        }
        val updated = installed.copy(lastPlayed = System.currentTimeMillis())
        saveInstance(instance(inst.id)?.let { saved -> updated.copy(quickPlay = saved.quickPlay) } ?: updated)
        if (updated.autoBackup) {
            progress[inst.id] = Progress(tr("ワールドをバックアップ中"))
            withContext(Dispatchers.IO) { tools.backupAll(updated, settings.backupKeep) }
        }
        progress[inst.id] = Progress(tr("起動中"))
        val cmd = launcher.buildCommand(updated, version, fresh, settings) + tools.quickPlayArgs(updated)
        return PreparedGame(updated, cmd, launcher.redact(cmd, fresh).joinToString(" "))
    }

    private fun onGameExit(inst: Instance, startedAt: Long, code: Int, run: GameRun) {
        val playedMs = System.currentTimeMillis() - startedAt
        instance(inst.id)?.let { saveInstance(it.copy(playTimeMs = it.playTimeMs + playedMs)) }
        data.addSession(inst, startedAt, playedMs)
        if (settings.afterLaunch != "KEEP" && running.isEmpty()) windowAction("RESTORE")
        io.github.m3e.launcher.core.Log.i("${inst.id} exited with $code")
        val crashed = !stopped.remove(inst.id) && code != 0
        when {
            run.onExit != null -> run.onExit.invoke(crashed)
            crashed -> showCrash(inst, code)
            else -> trouble.forget(inst)
        }
    }

    private fun showCrash(inst: Instance, code: Int) {
        val crash = File(storage.gameDir(inst), "crash-reports").listFiles()
            ?.filter { it.lastModified() >= inst.lastPlayed }?.maxByOrNull { it.lastModified() }
        val exit = tr("ゲームが異常終了しました (exit {0})", code) + (crash?.let { " — ${it.name}" } ?: "")
        val found = io.github.m3e.launcher.core.CrashAnalyzer.analyze(logs[inst.id].orEmpty(), crash)
        if (found.isEmpty() && !trouble.hasMods(inst)) { notify(exit); return }
        precheckTitle = false
        crashDialog = inst to found.ifEmpty {
            listOf(io.github.m3e.launcher.core.Diagnosis(tr("原因を自動で特定できませんでした"), exit + "\n" + tr("「原因の Mod を探す」で、問題を起こしている Mod を絞り込めます。")))
        }
    }

    private fun flushLog(id: String, buf: MutableList<String>) {
        if (buf.isEmpty()) return
        val merged = (logs[id].orEmpty() + buf).takeLast(5000)
        buf.clear()
        logs[id] = merged
    }

    /** Downloads and installs everything without signing in (useful to test loaders before login works). */
    fun installOnly(inst: Instance) {
        if (progress.containsKey(inst.id)) return
        guarded(inst.id) {
            val (installed, _) = installer.install(inst) { progress[inst.id] = it }
            saveInstance(installed)
            notify(tr("「{0}」のインストールが完了しました", inst.name))
        }
    }

    /** Re-checks every file by SHA-1 and re-downloads broken ones. */
    fun repair(inst: Instance) {
        if (progress.containsKey(inst.id)) return
        guarded(inst.id) {
            val (installed, _) = installer.install(inst, repair = true) { progress[inst.id] = it }
            saveInstance(installed)
            notify(tr("「{0}」のファイルを確認・修復しました", inst.name))
        }
    }

    fun applyFix(inst: Instance, fix: io.github.m3e.launcher.core.CrashFix) {
        crashDialog = null
        when (fix) {
            is io.github.m3e.launcher.core.CrashFix.InstallMod -> guarded("fix") {
                val hit = modrinth.project(fix.modId) ?: throw io.github.m3e.launcher.api.ApiException(tr("「{0}」が Modrinth で見つかりません", fix.modId))
                quickInstall(hit, ContentKind.MOD, inst)
            }
            io.github.m3e.launcher.core.CrashFix.MoreMemory -> addMemory(inst)
            io.github.m3e.launcher.core.CrashFix.UseRecommendedJava -> { saveInstance(inst.copy(javaPath = null)); notify(tr("Java を自動選択に戻しました")) }
            io.github.m3e.launcher.core.CrashFix.OpenModsFolder -> Platform.openFolder(File(storage.gameDir(inst), "mods").apply { mkdirs() })
            io.github.m3e.launcher.core.CrashFix.Repair -> repair(inst)
            io.github.m3e.launcher.core.CrashFix.RollbackMods -> trouble.repair(inst, listOf(fix))
            io.github.m3e.launcher.core.CrashFix.LaunchAnyway -> { skipPrecheck[inst.id] = true; play(inst) }
        }
    }

    internal fun addMemory(inst: Instance) {
        val mb = ((inst.memoryMb ?: settings.defaultMemoryMb) + 2048).coerceAtMost(16384)
        saveInstance(inst.copy(memoryMb = mb))
        notify(tr("メモリを {0} MB にしました", mb))
    }

    fun duplicateInstance(inst: Instance) = guarded(inst.id) {
        progress[inst.id] = Progress(tr("コピー中"))
        val copy = withContext(Dispatchers.IO) { tools.duplicate(inst, tr("{0} のコピー", inst.name)) }
        instances.add(0, copy)
        notify(tr("「{0}」を作成しました", copy.name))
    }

    fun backupWorld(inst: Instance, world: File) = guarded("backup") {
        progress["backup"] = Progress(tr("ワールドをバックアップ中"))
        val f = withContext(Dispatchers.IO) { tools.backupWorld(inst, world, settings.backupKeep) }
        notify(tr("{0} を作成しました", f.name))
    }

    fun restoreWorld(inst: Instance, zip: File) = guarded("backup") {
        progress["backup"] = Progress(tr("復元中"))
        val w = withContext(Dispatchers.IO) { tools.restore(inst, zip) }
        notify(tr("「{0}」を復元しました", w.name))
    }

    fun importWorld(inst: Instance, zip: File) = guarded("backup") {
        progress["backup"] = Progress(tr("ワールドを読み込み中"))
        val w = withContext(Dispatchers.IO) { tools.importWorldZip(inst, zip) }
        notify(tr("「{0}」を読み込みました", w.name))
    }

    // ------------------------------------------------------------ mod tools

    fun updateMods(inst: Instance, list: List<io.github.m3e.launcher.core.UpdateInfo>, onDone: () -> Unit = {}) = guarded("mods:${inst.id}") {
        progress["mods:${inst.id}"] = Progress(tr("更新中"))
        withContext(Dispatchers.IO) { mods.snapshot(inst, "before update") }
        list.forEachIndexed { i, u -> progress["mods:${inst.id}"] = Progress(tr("更新中") + ": " + u.content.displayName, i + 1, list.size); mods.applyUpdate(inst, u) }
        notify(tr("{0} 件の Mod を更新しました (元に戻すにはスナップショットから復元)", list.size))
        onDone()
    }

    fun rollbackMods(inst: Instance, snap: File) = guarded("mods:${inst.id}") {
        withContext(Dispatchers.IO) { mods.rollback(inst, snap) }
        notify(tr("スナップショット「{0}」に戻しました", snap.nameWithoutExtension))
    }

    var upgradePlan by mutableStateOf<Triple<Instance, String, io.github.m3e.launcher.core.ModManager.UpgradePlan>?>(null)

    fun planUpgrade(inst: Instance, mc: String) = guarded("mods:${inst.id}") {
        progress["mods:${inst.id}"] = Progress(tr("{0} 向けの Mod を確認中", mc))
        upgradePlan = Triple(inst, mc, mods.planUpgrade(inst, mc))
    }

    fun applyUpgrade() {
        val (inst, mc, plan) = upgradePlan ?: return
        upgradePlan = null
        guarded("mods:${inst.id}") {
            progress["mods:${inst.id}"] = Progress(tr("{0} へ移行中", mc))
            val moved = inst.copy(mcVersion = mc, installedVersionId = null,
                loaderVersion = if (inst.loader == LoaderType.VANILLA) null else runCatching { loaderMeta.loaderVersions(inst.loader, mc).firstOrNull() }.getOrNull())
            mods.applyUpgrade(moved, plan)
            saveInstance(moved)
            notify(tr("Minecraft {0} に移行しました: 更新 {1} 件、無効化 {2} 件", mc, plan.updates.size, plan.unavailable.size))
        }
    }

    /**
     * Mods whose authors forbid third-party downloads open in the browser. Watch the Downloads folder for
     * ten minutes and move matching files into the instance.
     */
    internal fun watchDownloads(inst: Instance, files: List<ProjectFile>, kind: ContentKind) {
        val wanted = files.associateBy { it.fileName }.toMutableMap()
        val dl = File(System.getProperty("user.home"), "Downloads")
        if (!dl.isDirectory || wanted.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val until = System.currentTimeMillis() + 10 * 60_000
            while (wanted.isNotEmpty() && System.currentTimeMillis() < until) {
                kotlinx.coroutines.delay(2000)
                for (name in wanted.keys.toList()) {
                    val f = File(dl, name)
                    if (!f.isFile || File(dl, "$name.crdownload").exists() || File(dl, "$name.part").exists()) continue
                    val pf = wanted.remove(name)!!
                    val target = File(storage.gameDir(inst), "${kind.folder.ifEmpty { "mods" }}/$name").apply { parentFile.mkdirs() }
                    if (!f.renameTo(target)) { f.copyTo(target, overwrite = true); f.delete() }
                    val idx = mods.index(inst)
                    idx["${kind.folder.ifEmpty { "mods" }}/$name"] = io.github.m3e.launcher.model.InstalledContent(name, pf.provider, pf.projectId, pf.versionId, pf.name, pf.name, pf.sha1, kind.folder.ifEmpty { "mods" })
                    mods.saveIndexPublic(inst, idx)
                    notify(tr("ダウンロードフォルダから「{0}」を取り込みました", name))
                }
            }
        }
    }

    // ------------------------------------------------------------ content

    fun installContent(inst: Instance, file: ProjectFile, kind: ContentKind, title: String, onDone: (InstallResult) -> Unit = {}) =
        guarded("mod:${file.projectId}") {
            progress["mod:${file.projectId}"] = Progress(tr("{0} をインストール中", title))
            val r = mods.install(inst, file, kind, title)
            r.warnings.forEach(::notify)
            if (r.manual.isNotEmpty()) {
                notify(tr("{0} 件は作者の設定で自動ダウンロードできません。ブラウザでダウンロードすると自動で取り込みます", r.manual.size))
                r.manual.forEach { m -> m.manualUrl?.let(Platform::openInBrowser) }
                watchDownloads(inst, r.manual, kind)
            } else notify(tr("{0} をインストールしました", title) + if (r.installed.size > 1) tr(" (前提 Mod {0} 件)", r.installed.size - 1) else "")
            onDone(r)
        }

    /** Installs the recommended version of a search result in one click. */
    fun quickInstall(hit: io.github.m3e.launcher.api.ProjectHit, kind: ContentKind, target: Instance?) = guarded("quick:${hit.id}") {
        library.rememberRecent(hit, kind)
        progress["quick:${hit.id}"] = Progress(tr("{0} をインストール中", hit.title))
        val isPack = kind == ContentKind.MODPACK
        if (!isPack && target == null) throw io.github.m3e.launcher.api.ApiException(tr("先にインスタンスを作成してください"))
        val files = mods.provider(hit.provider).versions(hit.id, if (isPack) null else target?.mcVersion, if (isPack) null else target?.loader, kind)
        val pick = io.github.m3e.launcher.api.VersionPicker.recommended(files, if (isPack) null else target?.mcVersion)
            ?: throw io.github.m3e.launcher.api.ApiException(tr("{0} に対応するバージョンがありません", target?.name ?: hit.title))
        progress.remove("quick:${hit.id}")
        if (isPack) installModpackFromProvider(pick, hit.title) else installContent(target!!, pick, kind, hit.title)
    }

    fun importModpack(file: File) = guarded("modpack") {
        progress["modpack"] = Progress(tr("Modpack を読み込み中"))
        val r = modpacks.import(file) { progress["modpack"] = it }
        instances.add(0, r.instance)
        if (r.manual.isNotEmpty()) {
            notify(tr("{0} 件は手動ダウンロードが必要です。mods フォルダに入れてください", r.manual.size))
            r.manual.forEach { m -> m.manualUrl?.let(Platform::openInBrowser) }
            Platform.openFolder(File(storage.gameDir(r.instance), "mods"))
        } else notify(tr("「{0}」を読み込みました", r.instance.name))
    }

    fun installModpackFromProvider(file: ProjectFile, title: String) = guarded("modpack") {
        val url = file.url ?: run { file.manualUrl?.let(Platform::openInBrowser); notify(tr("この Modpack はブラウザからダウンロードしてください")); return@guarded }
        progress["modpack"] = Progress(tr("{0} をダウンロード中", title))
        val tmp = File(storage.cache, "modpacks/${file.fileName}")
        downloader.download(io.github.m3e.launcher.core.DownloadTask(url, tmp, file.sha1))
        val r = modpacks.import(tmp, title) { progress["modpack"] = it }
        val withOrigin = r.instance.copy(pack = io.github.m3e.launcher.model.PackOrigin(file.provider, file.projectId, file.versionId, file.name, r.files))
        storage.saveInstance(withOrigin)
        instances.add(0, withOrigin)
        if (r.manual.isNotEmpty()) { r.manual.forEach { m -> m.manualUrl?.let(Platform::openInBrowser) }; watchDownloads(withOrigin, r.manual, ContentKind.MOD) }
        notify(tr("「{0}」をインストールしました", r.instance.name))
    }

    /** Newest recommended version of the pack the instance came from, or null when it is up to date. */
    suspend fun checkPackUpdate(inst: Instance): ProjectFile? {
        val origin = inst.pack ?: return null
        val files = mods.provider(origin.provider).versions(origin.projectId, null, null, ContentKind.MODPACK)
        val latest = io.github.m3e.launcher.api.VersionPicker.recommended(files, null) ?: return null
        return latest.takeIf { it.versionId != origin.versionId }
    }

    /** Updates a modpack instance in place: pack files are replaced, the player's own mods, worlds and changed configs stay. */
    fun updatePack(inst: Instance, file: ProjectFile) = guarded("modpack") {
        val origin = inst.pack ?: return@guarded
        val url = file.url ?: run { file.manualUrl?.let(Platform::openInBrowser); notify(tr("この Modpack はブラウザからダウンロードしてください")); return@guarded }
        progress["modpack"] = Progress(tr("{0} をダウンロード中", file.name))
        val tmp = File(storage.cache, "modpacks/${file.fileName}")
        downloader.download(io.github.m3e.launcher.core.DownloadTask(url, tmp, file.sha1))
        withContext(Dispatchers.IO) {
            mods.snapshot(inst, "before pack update")
            tools.backupAll(inst, settings.backupKeep)
            modpacks.removePackFiles(inst, origin.files)
        }
        val r = modpacks.import(tmp, into = inst) { progress["modpack"] = it }
        saveInstance(r.instance.copy(pack = origin.copy(versionId = file.versionId, versionName = file.name, files = r.files)))
        notify(tr("Modpack を {0} に更新しました", file.name))
    }

    fun exportMrpack(inst: Instance, out: File) = guarded("export") {
        progress["export"] = Progress(tr("書き出し中"))
        val idx = mods.index(inst)
        val urls = mutableMapOf<String, String>()
        for ((path, meta) in idx) if (meta.provider == "modrinth") modrinth.version(meta.versionId)?.url?.let { urls[path] = it }
        modpacks.exportMrpack(inst, idx, urls, out)
        notify(tr("{0} に書き出しました", out.name))
    }

    fun exportCurseForge(inst: Instance, out: File) = guarded("export") {
        progress["export"] = Progress(tr("書き出し中"))
        modpacks.exportCurseForge(inst, mods.index(inst), out)
        notify(tr("{0} に書き出しました", out.name))
    }

    fun exportServerPack(inst: Instance, out: File) = guarded("export") {
        progress["export"] = Progress(tr("書き出し中"))
        val idx = mods.index(inst)
        val ids = idx.values.filter { it.provider == "modrinth" }.map { it.projectId }
        val clientOnly = runCatching { modrinth.serverSides(ids) }.getOrDefault(emptyMap()).filterValues { it == "unsupported" }.keys
        modpacks.exportServerPack(inst, idx, clientOnly, out)
        notify(tr("{0} に書き出しました (クライアント専用 Mod {1} 件を除外)", out.name, clientOnly.size))
    }

    // ------------------------------------------------------------ import

    val importCandidates = mutableStateListOf<ImportCandidate>()
    fun scanImports(extra: Map<io.github.m3e.launcher.core.SourceLauncher, File> = emptyMap()) = guarded("import") {
        progress["import"] = Progress(tr("他のランチャーを検索中"))
        val found = importer.scanAll(extra)
        importCandidates.clear(); importCandidates.addAll(found)
        if (found.isEmpty()) notify(tr("取り込めるインスタンスが見つかりませんでした"))
    }

    fun runImport(items: List<Pair<ImportCandidate, String?>>, link: Boolean) = guarded("import") {
        for ((i, pair) in items.withIndex()) {
            val (c, mc) = pair
            progress["import"] = Progress(tr("「{0}」を取り込み中", c.name), i, items.size)
            val inst = importer.import(c, mc, link)
            instances.add(0, inst)
            runCatching { mods.identify(inst) }
        }
        notify(tr("{0} 件のインスタンスを取り込みました。アカウントは安全のため引き継がれません", items.size))
        destination = Destination.INSTANCES
    }
}
