package io.github.m3e.launcher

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

    val selectedAccount: Account? get() = accounts.firstOrNull { it.uuid == settings.selectedAccount } ?: accounts.firstOrNull()

    init {
        scope.launch { runCatching { manifest = mojang.manifest() }.onFailure { notify("バージョン一覧を取得できません: ${it.message}") } }
    }

    fun notify(msg: String) { scope.launch { snackbar.showSnackbar(msg, withDismissAction = true) } }

    private fun guarded(key: String?, block: suspend () -> Unit) = scope.launch {
        try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
            e.printStackTrace(); notify(e.message ?: e.toString())
        } finally { if (key != null) progress.remove(key) }
    }

    // ------------------------------------------------------------ settings

    fun updateSettings(transform: (Settings) -> Settings) {
        val old = settings
        settings = transform(settings)
        storage.saveSettings(settings)
        if (old.curseForgeApiKey != settings.curseForgeApiKey) cfApi = CurseForgeApi(http, settings.curseForgeApiKey)
    }

    // ------------------------------------------------------------ accounts

    fun startLogin() {
        loginJob?.cancel()
        loginJob = guarded("login") {
            val auth = MicrosoftAuth(http, settings.msaClientId)
            val code = auth.requestDeviceCode()
            deviceCode = code
            try {
                val account = auth.completeDeviceCode(code)
                saveAccount(account)
                updateSettings { it.copy(selectedAccount = account.uuid) }
                notify("${account.name} としてログインしました")
            } finally { deviceCode = null }
        }
    }

    fun cancelLogin() { loginJob?.cancel(); deviceCode = null }

    private fun saveAccount(a: Account) {
        val i = accounts.indexOfFirst { it.uuid == a.uuid }
        if (i >= 0) accounts[i] = a else accounts += a
        storage.saveAccounts(accounts.toList())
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

    fun createInstance(name: String, mc: String, loader: LoaderType, loaderVersion: String?) {
        val inst = Instance(storage.newInstanceId(name), name.ifBlank { mc }, mc, loader, loaderVersion, createdAt = System.currentTimeMillis())
        saveInstance(inst)
        notify("「${inst.name}」を作成しました")
    }

    fun deleteInstance(inst: Instance) {
        storage.deleteInstance(inst.id); instances.removeAll { it.id == inst.id }
        if (openInstanceId == inst.id) openInstanceId = null
    }

    fun play(inst: Instance) {
        if (running.containsKey(inst.id) || progress.containsKey(inst.id)) return
        val account = selectedAccount ?: run { notify("先に Microsoft アカウントでログインしてください"); destination = Destination.ACCOUNTS; return }
        guarded(inst.id) {
            progress[inst.id] = Progress("アカウントを確認中")
            val fresh = MicrosoftAuth(http, settings.msaClientId).ensureFresh(account)
            if (fresh !== account) saveAccount(fresh)
            val (installed, version) = installer.install(inst) { progress[inst.id] = it }
            val updated = installed.copy(lastPlayed = System.currentTimeMillis())
            saveInstance(updated)
            progress[inst.id] = Progress("起動中")
            val cmd = launcher.buildCommand(updated, version, fresh, settings)
            val proc = withContext(Dispatchers.IO) { launcher.start(updated, cmd) }
            running[inst.id] = proc
            logs[inst.id] = listOf("> " + launcher.redact(cmd, fresh).joinToString(" "))
            progress.remove(inst.id)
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
                if (code != 0) {
                    val crash = File(storage.gameDir(updated), "crash-reports").listFiles()?.maxByOrNull { it.lastModified() }
                    notify("ゲームが異常終了しました (exit $code)" + (crash?.let { " — ${it.name}" } ?: ""))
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

    fun kill(inst: Instance) { running[inst.id]?.destroy() }

    // ------------------------------------------------------------ content

    fun installContent(inst: Instance, file: ProjectFile, kind: ContentKind, title: String, onDone: (InstallResult) -> Unit = {}) =
        guarded("mod:${file.projectId}") {
            progress["mod:${file.projectId}"] = Progress("$title をインストール中")
            val r = mods.install(inst, file, kind, title)
            r.warnings.forEach(::notify)
            if (r.manual.isNotEmpty()) {
                notify("${r.manual.size} 件は作者の設定で自動ダウンロードできません。ブラウザで開きます")
                r.manual.forEach { m -> m.manualUrl?.let(Platform::openInBrowser) }
                Platform.openFolder(File(storage.gameDir(inst), kind.folder.ifEmpty { "mods" }))
            } else notify("$title をインストールしました" + if (r.installed.size > 1) " (前提 Mod ${r.installed.size - 1} 件)" else "")
            onDone(r)
        }

    fun importModpack(file: File) = guarded("modpack") {
        progress["modpack"] = Progress("Modpack を読み込み中")
        val r = modpacks.import(file) { progress["modpack"] = it }
        instances.add(0, r.instance)
        if (r.manual.isNotEmpty()) {
            notify("${r.manual.size} 件は手動ダウンロードが必要です。mods フォルダに入れてください")
            r.manual.forEach { m -> m.manualUrl?.let(Platform::openInBrowser) }
            Platform.openFolder(File(storage.gameDir(r.instance), "mods"))
        } else notify("「${r.instance.name}」を読み込みました")
    }

    fun installModpackFromProvider(file: ProjectFile, title: String) = guarded("modpack") {
        val url = file.url ?: run { file.manualUrl?.let(Platform::openInBrowser); notify("この Modpack はブラウザからダウンロードしてください"); return@guarded }
        progress["modpack"] = Progress("$title をダウンロード中")
        val tmp = File(storage.cache, "modpacks/${file.fileName}")
        downloader.download(io.github.m3e.launcher.core.DownloadTask(url, tmp, file.sha1))
        val r = modpacks.import(tmp, title) { progress["modpack"] = it }
        instances.add(0, r.instance)
        r.manual.forEach { m -> m.manualUrl?.let(Platform::openInBrowser) }
        notify("「${r.instance.name}」をインストールしました")
    }

    fun exportMrpack(inst: Instance, out: File) = guarded("export") {
        progress["export"] = Progress("書き出し中")
        val idx = mods.index(inst)
        val urls = mutableMapOf<String, String>()
        for ((path, meta) in idx) if (meta.provider == "modrinth") modrinth.version(meta.versionId)?.url?.let { urls[path] = it }
        modpacks.exportMrpack(inst, idx, urls, out)
        notify("${out.name} に書き出しました")
    }

    // ------------------------------------------------------------ import

    val importCandidates = mutableStateListOf<ImportCandidate>()
    fun scanImports(extra: Map<io.github.m3e.launcher.core.SourceLauncher, File> = emptyMap()) = guarded("import") {
        progress["import"] = Progress("他のランチャーを検索中")
        val found = importer.scanAll(extra)
        importCandidates.clear(); importCandidates.addAll(found)
        if (found.isEmpty()) notify("取り込めるインスタンスが見つかりませんでした")
    }

    fun runImport(items: List<Pair<ImportCandidate, String?>>, link: Boolean) = guarded("import") {
        for ((i, pair) in items.withIndex()) {
            val (c, mc) = pair
            progress["import"] = Progress("「${c.name}」を取り込み中", i, items.size)
            val inst = importer.import(c, mc, link)
            instances.add(0, inst)
            runCatching { mods.identify(inst) }
        }
        notify("${items.size} 件のインスタンスを取り込みました。アカウントは安全のため引き継がれません")
        destination = Destination.INSTANCES
    }
}
