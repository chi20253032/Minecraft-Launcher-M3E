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

enum class Destination { HOME, INSTANCES, DISCOVER, IMPORT, ACCOUNTS, SETTINGS }

class AppState(private val scope: CoroutineScope, val storage: Storage = Storage()) {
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

    private val mojang = MojangApi(http)
    val loaderMeta = LoaderMeta(http)
    private val downloader = Downloader(http) { settings.maxConcurrentDownloads }
    private val java = JavaManager(storage, http, mojang, downloader)
    private val installer = GameInstaller(storage, mojang, loaderMeta, downloader, java)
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

    private fun auth(method: AuthMethod) = MicrosoftAuth(http, settings.msaClientId, method)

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
    fun onKey(e: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return false
        val ctrl = e.isCtrlPressed || e.isMetaPressed
        val k = e.key
        return when {
            ctrl && k == Key.K -> { paletteOpen = !paletteOpen; true }
            ctrl && k in navKeys -> { destination = Destination.entries[navKeys.indexOf(k)]; openInstanceId = null; true }
            ctrl && k == Key.Enter -> { instances.maxByOrNull { it.lastPlayed }?.let(::play); true }
            k == Key.Escape && paletteOpen -> { paletteOpen = false; true }
            k == Key.Escape && openInstanceId != null -> { openInstanceId = null; true }
            else -> false
        }
    }
    private val navKeys = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six)

    fun notify(msg: String) { scope.launch { snackbar.showSnackbar(msg, withDismissAction = true) } }

    private val jobs = HashMap<String, Job>()

    /** Cancels a running download / install job shown in the queue. */
    fun cancelJob(key: String) { jobs[key]?.cancel(); progress.remove(key); running[key]?.destroy() }

    private fun guarded(key: String?, block: suspend () -> Unit): Job = scope.launch {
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
            updater.install(u) { progress["update"] = it }
            if (Platform.os != io.github.m3e.launcher.core.Os.LINUX) kotlin.system.exitProcess(0)
            else notify(tr("ダウンロードした .deb をパッケージマネージャーでインストールしてください"))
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

    private fun saveAccount(a: Account) {
        val i = accounts.indexOfFirst { it.uuid == a.uuid }
        if (i >= 0) accounts[i] = a else accounts += a
        storage.saveAccounts(accounts.toList())
    }

    // ------------------------------------------------------------ servers

    private val localServer = io.github.m3e.launcher.core.LocalServer(storage, http, installer, java, downloader, loaderMeta)
    val serverProcs = mutableStateMapOf<String, Process>()
    val serverLogs = mutableStateMapOf<String, List<String>>()
    fun serverDir(inst: Instance) = localServer.dir(inst)
    fun serverEulaAccepted(inst: Instance) = localServer.eulaAccepted(inst)

    fun startServer(inst: Instance, eulaTicked: Boolean, memoryMb: Int, syncMods: Boolean) {
        if (serverProcs.containsKey(inst.id)) return
        val key = "server:${inst.id}"
        guarded(key) {
            if (!localServer.eulaAccepted(inst)) {
                if (!eulaTicked) throw io.github.m3e.launcher.api.ApiException(tr("Minecraft EULA に同意する必要があります"))
                localServer.acceptEula(inst)
            }
            val cmd = localServer.prepare(inst, memoryMb) { progress[key] = it }
            if (syncMods && inst.loader != LoaderType.VANILLA) {
                progress[key] = Progress(tr("Mod をサーバーへコピー中"))
                val idx = mods.index(inst)
                val clientOnly = runCatching { modrinth.serverSides(idx.values.filter { it.provider == "modrinth" }.map { it.projectId }) }
                    .getOrDefault(emptyMap()).filterValues { it == "unsupported" }.keys
                withContext(Dispatchers.IO) { localServer.syncMods(inst, clientOnly, idx) }
            }
            val proc = withContext(Dispatchers.IO) { localServer.start(inst, cmd) }
            serverProcs[inst.id] = proc
            serverLogs[inst.id] = listOf("> " + cmd.joinToString(" "))
            progress.remove(key)
            scope.launch(Dispatchers.IO) {
                val buf = ArrayList<String>(); var last = 0L
                proc.inputStream.bufferedReader().useLines { lines ->
                    for (l in lines) { buf += l; val now = System.currentTimeMillis(); if (now - last > 250) { serverLogs[inst.id] = (serverLogs[inst.id].orEmpty() + buf).takeLast(3000); buf.clear(); last = now } }
                }
                serverLogs[inst.id] = (serverLogs[inst.id].orEmpty() + buf + tr("— サーバーが停止しました (exit {0})", proc.waitFor())).takeLast(3000)
                serverProcs.remove(inst.id)
            }
        }
    }

    fun serverCommand(inst: Instance, command: String) {
        val p = serverProcs[inst.id] ?: return
        scope.launch(Dispatchers.IO) { runCatching { p.outputStream.write((command.trim() + "\n").toByteArray()); p.outputStream.flush() } }
        serverLogs[inst.id] = serverLogs[inst.id].orEmpty() + "> $command"
    }

    fun stopServer(inst: Instance) {
        serverCommand(inst, "stop")
        val p = serverProcs[inst.id] ?: return
        scope.launch(Dispatchers.IO) { if (!p.waitFor(30, TimeUnit.SECONDS)) p.destroyForcibly() }
    }

    fun serverList(inst: Instance) = io.github.m3e.launcher.core.ServersDat.read(storage.gameDir(inst))
    fun saveServerList(inst: Instance, list: List<io.github.m3e.launcher.core.ServerEntry>) = io.github.m3e.launcher.core.ServersDat.write(storage.gameDir(inst), list)

    /** Launches straight into a server (quick play) without changing the instance's saved setting. */
    fun joinServer(inst: Instance, address: String) = play(inst.copy(quickPlay = "server:$address"))

    // ------------------------------------------------------------ skins & capes

    private val profileApi = io.github.m3e.launcher.api.ProfileApi(http)
    val profiles = mutableStateMapOf<String, io.github.m3e.launcher.api.FullProfile>()

    private suspend fun freshToken(a: Account): String {
        val method = runCatching { AuthMethod.valueOf(a.authMethod) }.getOrDefault(AuthMethod.AZURE)
        val fresh = auth(method).ensureFresh(a)
        if (fresh !== a) saveAccount(fresh)
        return fresh.accessToken
    }

    private fun applyProfile(a: Account, p: io.github.m3e.launcher.api.FullProfile) {
        profiles[a.uuid] = p
        val url = p.activeSkin?.url
        if (url != a.skinUrl) accounts.firstOrNull { it.uuid == a.uuid }?.let { saveAccount(it.copy(skinUrl = url)) }
    }

    fun loadProfile(a: Account) = guarded("profile") { applyProfile(a, profileApi.profile(freshToken(a))) }

    fun uploadSkin(a: Account, png: File, slim: Boolean) = guarded("profile") {
        progress["profile"] = Progress(tr("スキンをアップロード中"))
        val bytes = png.readBytes()
        val img = withContext(Dispatchers.IO) { javax.imageio.ImageIO.read(png) } ?: throw io.github.m3e.launcher.api.ApiException(tr("PNG 画像を選んでください"))
        if (img.width != 64 || (img.height != 64 && img.height != 32)) throw io.github.m3e.launcher.api.ApiException(tr("スキンは 64×64 (または 64×32) の PNG にしてください"))
        applyProfile(a, profileApi.uploadSkin(freshToken(a), bytes, slim))
        notify(tr("スキンを変更しました"))
    }

    fun resetSkin(a: Account) = guarded("profile") { applyProfile(a, profileApi.resetSkin(freshToken(a))); notify(tr("スキンを初期状態に戻しました")) }

    fun setCape(a: Account, capeId: String?) = guarded("profile") {
        val t = freshToken(a)
        applyProfile(a, if (capeId == null) profileApi.hideCape(t) else profileApi.showCape(t, capeId))
    }

    fun removeAccount(a: Account) { accounts.removeAll { it.uuid == a.uuid }; storage.saveAccounts(accounts.toList()) }
    fun selectAccount(a: Account) = updateSettings { it.copy(selectedAccount = a.uuid) }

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

    fun play(inst: Instance) {
        if (running.containsKey(inst.id) || progress.containsKey(inst.id)) return
        val account = selectedAccount ?: run { notify(tr("先に Microsoft アカウントでログインしてください")); destination = Destination.ACCOUNTS; return }
        guarded(inst.id) {
            progress[inst.id] = Progress(tr("アカウントを確認中"))
            val method = runCatching { AuthMethod.valueOf(account.authMethod) }.getOrDefault(AuthMethod.AZURE)
            val fresh = auth(method).ensureFresh(account)
            if (fresh !== account) saveAccount(fresh)
            val (installed, version) = installer.install(inst) { progress[inst.id] = it }
            if (inst.loader != LoaderType.VANILLA && skipPrecheck.remove(inst.id) == null) {
                val missing = withContext(Dispatchers.IO) { io.github.m3e.launcher.core.ModMetadata.missing(File(storage.gameDir(inst), "mods")) }
                if (missing.isNotEmpty()) {
                    saveInstance(installed)
                    crashDialog = installed to (missing.map { m ->
                        io.github.m3e.launcher.core.Diagnosis(tr("前提 Mod「{0}」がありません", m.modId), tr("必要としている Mod: {0}", m.requiredBy.joinToString(", ")),
                            io.github.m3e.launcher.core.CrashFix.InstallMod(m.modId))
                    } + io.github.m3e.launcher.core.Diagnosis(tr("このまま起動する"), tr("検出が間違っている場合はこちら"), io.github.m3e.launcher.core.CrashFix.LaunchAnyway))
                    precheckTitle = true
                    return@guarded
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
            val proc = withContext(Dispatchers.IO) { launcher.start(updated, cmd) }
            running[inst.id] = proc
            logs[inst.id] = listOf("> " + launcher.redact(cmd, fresh).joinToString(" "))
            progress.remove(inst.id)
            io.github.m3e.launcher.core.Log.i("launched ${inst.id} (${version.id})")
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
                instance(inst.id)?.let { saveInstance(it.copy(playTimeMs = it.playTimeMs + (System.currentTimeMillis() - startedAt))) }
                if (settings.afterLaunch != "KEEP" && running.isEmpty()) windowAction("RESTORE")
                io.github.m3e.launcher.core.Log.i("${inst.id} exited with $code")
                if (code != 0) {
                    val crash = File(storage.gameDir(updated), "crash-reports").listFiles()
                        ?.filter { it.lastModified() >= updated.lastPlayed!! }?.maxByOrNull { it.lastModified() }
                    val found = io.github.m3e.launcher.core.CrashAnalyzer.analyze(logs[inst.id].orEmpty(), crash)
                    if (found.isNotEmpty()) { precheckTitle = false; crashDialog = updated to found }
                    else notify(tr("ゲームが異常終了しました (exit {0})", code) + (crash?.let { " — ${it.name}" } ?: ""))
                }
            }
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
            io.github.m3e.launcher.core.CrashFix.MoreMemory -> {
                val mb = ((inst.memoryMb ?: settings.defaultMemoryMb) + 2048).coerceAtMost(16384)
                saveInstance(inst.copy(memoryMb = mb))
                notify(tr("メモリを {0} MB にしました", mb))
            }
            io.github.m3e.launcher.core.CrashFix.UseRecommendedJava -> { saveInstance(inst.copy(javaPath = null)); notify(tr("Java を自動選択に戻しました")) }
            io.github.m3e.launcher.core.CrashFix.OpenModsFolder -> Platform.openFolder(File(storage.gameDir(inst), "mods").apply { mkdirs() })
            io.github.m3e.launcher.core.CrashFix.Repair -> repair(inst)
            io.github.m3e.launcher.core.CrashFix.LaunchAnyway -> { skipPrecheck[inst.id] = true; play(inst) }
        }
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
    private fun watchDownloads(inst: Instance, files: List<ProjectFile>, kind: ContentKind) {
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

    // ------------------------------------------------------------ favorites, recent, sets

    fun isFavorite(hit: io.github.m3e.launcher.api.ProjectHit) = settings.favorites.any { it.id == hit.id && it.provider == hit.provider }

    fun toggleFavorite(hit: io.github.m3e.launcher.api.ProjectHit, kind: ContentKind) = updateSettings { s ->
        if (s.favorites.any { it.id == hit.id && it.provider == hit.provider }) s.copy(favorites = s.favorites.filterNot { it.id == hit.id && it.provider == hit.provider })
        else s.copy(favorites = listOf(hit.toSaved(kind)) + s.favorites)
    }

    private fun rememberRecent(hit: io.github.m3e.launcher.api.ProjectHit, kind: ContentKind) = updateSettings { s ->
        s.copy(recent = (listOf(hit.toSaved(kind)) + s.recent.filterNot { it.id == hit.id && it.provider == hit.provider }).take(20))
    }

    private fun io.github.m3e.launcher.api.ProjectHit.toSaved(kind: ContentKind) = io.github.m3e.launcher.model.SavedProject(provider, id, title, kind.name, iconUrl)

    fun saveModSet(inst: Instance, name: String) {
        val set = io.github.m3e.launcher.model.ModSet(name.ifBlank { inst.name }, mods.savedProjects(inst))
        updateSettings { s -> s.copy(modSets = s.modSets.filterNot { it.name == set.name } + set) }
        notify(tr("Mod セット「{0}」を保存しました ({1} 件)", set.name, set.projects.size))
    }

    fun deleteModSet(set: io.github.m3e.launcher.model.ModSet) = updateSettings { s -> s.copy(modSets = s.modSets - set) }

    /** Installs the recommended version of every project in the set; reports the ones without a compatible version. */
    fun applyModSet(inst: Instance, set: io.github.m3e.launcher.model.ModSet) = guarded("mods:${inst.id}") {
        val missing = mutableListOf<String>()
        set.projects.forEachIndexed { i, p ->
            progress["mods:${inst.id}"] = Progress(tr("{0} をインストール中", p.title), i + 1, set.projects.size)
            val prov = mods.provider(p.provider)
            if (!prov.available) { missing += p.title; return@forEachIndexed }
            val f = runCatching { io.github.m3e.launcher.api.VersionPicker.recommended(prov.versions(p.id, inst.mcVersion, inst.loader), inst.mcVersion) }.getOrNull()
            if (f == null) missing += p.title else runCatching { mods.install(inst, f, ContentKind.MOD, p.title) }.onFailure { missing += p.title }
        }
        notify(if (missing.isEmpty()) tr("Mod セットを適用しました") else tr("対応版がなかった Mod: {0}", missing.joinToString(", ")))
    }

    fun kill(inst: Instance) { running[inst.id]?.destroy() }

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
        rememberRecent(hit, kind)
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
