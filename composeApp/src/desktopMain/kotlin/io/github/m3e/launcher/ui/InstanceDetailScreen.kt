package io.github.m3e.launcher.ui

import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.github.m3e.launcher.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.Destination
import io.github.m3e.launcher.api.ContentKind
import io.github.m3e.launcher.core.LocalContent
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.core.UpdateInfo
import io.github.m3e.launcher.model.Instance
import kotlinx.coroutines.launch
import java.io.File

private val tabs = listOf("Mod", "リソースパック", "シェーダー", "ワールド", "サーバー", "スクリーンショット", "ログ", "設定")

@Composable
fun InstanceDetailScreen(state: AppState, id: String) {
    val inst = state.instance(id) ?: run { state.openInstanceId = null; return }
    var tab by remember { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var safeMode by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { state.openInstanceId = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("戻る")) }
            Spacer(Modifier.width(8.dp))
            InstanceIcon(inst, 64.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(inst.name, style = MaterialTheme.typography.headlineMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Minecraft ${inst.mcVersion}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LoaderBadge(inst.loader, inst.loaderVersion)
                    if (inst.playTimeMs > 0) Text(tr("プレイ時間 {0}", io.github.m3e.launcher.core.InstanceTools.formatPlayTime(inst.playTimeMs)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = { state.installOnly(inst) }, enabled = !state.progress.containsKey(inst.id)) {
                Icon(Icons.Outlined.Download, tr("ログインせずにインストールだけ行う"))
            }
            IconButton(onClick = { state.repair(inst) }, enabled = !state.progress.containsKey(inst.id)) {
                Icon(Icons.Outlined.Build, tr("ファイルを修復"))
            }
            if (state.trouble.hasMods(inst)) IconButton(onClick = { safeMode = true }, enabled = !state.running.containsKey(inst.id) && !state.trouble.searches.containsKey(inst.id)) {
                Icon(Icons.Outlined.HealthAndSafety, tr("セーフモードで起動"))
            }
            IconButton(onClick = { state.duplicateInstance(inst) }) { Icon(Icons.Outlined.ContentCopy, tr("複製")) }
            IconButton(onClick = { Platform.openFolder(state.storage.gameDir(inst)) }) { Icon(Icons.Outlined.FolderOpen, tr("フォルダを開く")) }
            IconButton(onClick = { exporting = true }) { Icon(Icons.Outlined.Upload, tr("書き出し")) }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, tr("削除")) }
            Spacer(Modifier.width(8.dp))
            PlayButton(state, inst, large = true)
        }
        ProgressPanel(state.progress[inst.id], Modifier.padding(top = 12.dp))
        if (state.trouble.searches.containsKey(inst.id)) SearchCard { state.trouble.openSearch = inst.id }
        if (inst.pack != null) PackUpdateCard(state, inst)
        PrimaryTabRow(selectedTabIndex = tab, Modifier.padding(top = 12.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(tr(t)) }) }
        }
        Column(Modifier.padding(top = 16.dp).weight(1f)) {
            when (tab) {
                0 -> ContentTab(state, inst, ContentKind.MOD)
                1 -> ContentTab(state, inst, ContentKind.RESOURCEPACK)
                2 -> ContentTab(state, inst, ContentKind.SHADER)
                3 -> WorldsTab(state, inst)
                4 -> ServersTab(state, inst)
                5 -> ScreenshotsTab(state, inst)
                6 -> LogTab(state, inst)
                7 -> InstanceSettingsTab(state, inst)
            }
        }
    }
    if (safeMode) SafeModeDialog(onStart = { state.trouble.safeMode(inst) }) { safeMode = false }
    if (exporting) ExportDialog(state, inst) { exporting = false }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("「{0}」を削除しますか？", inst.name)) },
        text = { Text(tr("ワールドや Mod を含むインスタンスのフォルダがすべて削除されます。元に戻せません。")) },
        confirmButton = { TextButton(onClick = { state.deleteInstance(inst); confirmDelete = false }) { Text(tr("削除"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("キャンセル")) } },
    )
}

/** Mods are switched off by an unfinished search; without this the player would wonder where they went. */
@Composable
private fun SearchCard(onOpen: () -> Unit) = Card(Modifier.padding(top = 12.dp).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("原因の Mod を探している途中です。一部の Mod を一時的に無効にしています。"), Modifier.weight(1f))
        FilledTonalButton(onClick = onOpen) { Text(tr("続ける")) }
    }
}

@Composable
private fun ContentTab(state: AppState, inst: Instance, kind: ContentKind) {
    var refresh by remember { mutableIntStateOf(0) }
    val busyKey = "mods:${inst.id}"
    val all = remember(refresh, inst.id, kind, state.progress.containsKey(busyKey)) { state.mods.list(inst, kind) }
    val updates = remember { mutableStateListOf<UpdateInfo>() }
    var busy by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var onlyDisabled by remember { mutableStateOf(false) }
    var showUpdates by remember { mutableStateOf(false) }
    var showSnapshots by remember { mutableStateOf(false) }
    var showSets by remember { mutableStateOf(false) }
    var askSearch by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun run(label: String, block: suspend () -> Unit) {
        busy = label
        scope.launch { try { block() } catch (e: Exception) { state.notify(e.message ?: e.toString()) } finally { busy = null; refresh++ } }
    }
    val items = all.filter { (query.isBlank() || query.lowercase() in (it.displayName + " " + it.file.name).lowercase()) && (!onlyDisabled || !it.enabled) }
    Column {
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = { state.discoverTarget = inst.id; state.destination = Destination.DISCOVER }) {
                Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("{0}を追加", kind.label))
            }
            if (kind == ContentKind.MOD) {
                OutlinedButton(enabled = busy == null, onClick = {
                    run(tr("更新を確認中")) { updates.clear(); updates.addAll(state.mods.checkUpdates(inst)); if (updates.isEmpty()) state.notify(tr("すべて最新です")) else showUpdates = true }
                }) { Icon(Icons.Outlined.SystemUpdateAlt, null); Spacer(Modifier.width(6.dp)); Text(tr("更新を確認")) }
                OutlinedButton(enabled = busy == null, onClick = {
                    run(tr("識別中")) { val n = state.mods.identify(inst); state.notify(tr("{0} 件の Mod を識別しました", n)) }
                }) { Icon(Icons.Outlined.Search, null); Spacer(Modifier.width(6.dp)); Text(tr("Mod を識別")) }
                OutlinedButton(onClick = { showSnapshots = true }) { Text(tr("スナップショット")) }
                OutlinedButton(onClick = { showSets = true }) { Text(tr("Mod セット")) }
                OutlinedButton(enabled = state.trouble.hasMods(inst), onClick = { askSearch = true }) { Text(tr("原因の Mod を探す")) }
            }
            OutlinedButton(onClick = { Platform.openFolder(File(state.storage.gameDir(inst), kind.folder)) }) { Text(tr("フォルダ")) }
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, placeholder = { Text(tr("絞り込み")) }, singleLine = true, modifier = Modifier.weight(1f))
            androidx.compose.material3.FilterChip(onlyDisabled, { onlyDisabled = !onlyDisabled }, label = { Text(tr("無効のみ")) })
            TextButton(onClick = { state.mods.setEnabledAll(inst, items, true); refresh++ }) { Text(tr("すべて有効")) }
            TextButton(onClick = { state.mods.setEnabledAll(inst, items, false); refresh++ }) { Text(tr("すべて無効")) }
            Text(tr("{0} 件", items.size), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        busy?.let { ProgressPanel(io.github.m3e.launcher.core.Progress(it), Modifier.padding(top = 8.dp)) }
        ProgressPanel(state.progress[busyKey], Modifier.padding(top = 8.dp))
        if (updates.isNotEmpty()) Card(Modifier.padding(top = 12.dp).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("{0} 件の更新があります", updates.size), Modifier.weight(1f))
                FilledTonalButton(onClick = { showUpdates = true }) { Text(tr("選んで更新")) }
            }
        }
        LazyColumn(Modifier.padding(top = 8.dp)) {
            items(items, key = { it.file.name }) { c ->
                ContentRow(c, updates.firstOrNull { it.content.baseName == c.baseName }, onToggle = { state.mods.setEnabled(inst, c, it); refresh++ }, onDelete = { state.mods.delete(inst, c); refresh++ })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (showUpdates) UpdatesDialog(state, updates.toList(), onDismiss = { showUpdates = false }) { chosen ->
        showUpdates = false
        state.updateMods(inst, chosen) { updates.removeAll(chosen) }
    }
    if (showSnapshots) SnapshotsDialog(state, inst) { showSnapshots = false }
    if (askSearch) SearchIntroDialog(onStart = { state.trouble.startSearch(inst) }) { askSearch = false }
    if (showSets) ModSetsDialog(state, inst) { showSets = false }
}

@Composable
private fun UpdatesDialog(state: AppState, updates: List<UpdateInfo>, onDismiss: () -> Unit, onApply: (List<UpdateInfo>) -> Unit) {
    val chosen = remember { mutableStateListOf<UpdateInfo>().apply { addAll(updates) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Mod の更新")) },
        text = {
            LazyColumn(Modifier.width(620.dp).heightIn(max = 520.dp)) {
                items(updates, key = { it.content.file.name }) { u ->
                    var open by remember { mutableStateOf(false) }
                    var log by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(open) { if (open && log == null) log = runCatching { state.mods.provider(u.latest.provider).changelog(u.latest) }.getOrNull() ?: tr("変更履歴はありません") }
                    ListItem(
                        headlineContent = { Text(u.content.displayName) },
                        supportingContent = { Text("${u.content.meta?.versionName ?: "?"} → ${u.latest.name}") },
                        leadingContent = { androidx.compose.material3.Checkbox(u in chosen, { if (it) chosen += u else chosen -= u }) },
                        trailingContent = { TextButton(onClick = { open = !open }) { Text(if (open) tr("閉じる") else tr("変更履歴")) } },
                    )
                    if (open) Text(log?.let(::cleanMarkdown) ?: "…", Modifier.padding(start = 56.dp, end = 16.dp, bottom = 8.dp).heightIn(max = 200.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { onApply(chosen.toList()) }) { Text(tr("{0} 件を更新", chosen.size)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("キャンセル")) } },
    )
}

@Composable
private fun SnapshotsDialog(state: AppState, inst: Instance, onDismiss: () -> Unit) {
    var refresh by remember { mutableIntStateOf(0) }
    val snaps = remember(refresh) { state.mods.snapshots(inst) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Mod のスナップショット")) },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("更新や移行の前に自動で保存されます。問題が起きたら前の状態に戻せます。"), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { state.mods.snapshot(inst, "manual"); refresh++ }) { Text(tr("今の状態を保存")) }
                if (snaps.isEmpty()) Text(tr("スナップショットはありません"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(snaps, key = { it.name }) { f ->
                        ListItem(
                            headlineContent = { Text(f.nameWithoutExtension) },
                            supportingContent = { Text(formatBytes(f.length())) },
                            trailingContent = {
                                Row {
                                    TextButton(onClick = { state.rollbackMods(inst, f); onDismiss() }) { Text(tr("この状態に戻す")) }
                                    IconButton(onClick = { f.delete(); refresh++ }) { Icon(Icons.Outlined.Delete, tr("削除")) }
                                }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("閉じる")) } },
    )
}

@Composable
private fun ModSetsDialog(state: AppState, inst: Instance, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Mod セット")) },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("よく使う Mod の組み合わせを保存し、別のインスタンスにまとめて入れられます (そのバージョンに合う版を自動で選びます)。"), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, placeholder = { Text(inst.name) }, singleLine = true, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = { state.library.saveModSet(inst, name) }) { Text(tr("この Mod 構成を保存")) }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(state.settings.modSets, key = { it.name }) { set ->
                        ListItem(
                            headlineContent = { Text(set.name) },
                            supportingContent = { Text(set.projects.joinToString(", ") { it.title }, maxLines = 2) },
                            trailingContent = {
                                Row {
                                    TextButton(onClick = { state.library.applyModSet(inst, set); onDismiss() }) { Text(tr("適用")) }
                                    IconButton(onClick = { state.library.deleteModSet(set) }) { Icon(Icons.Outlined.Delete, tr("削除")) }
                                }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("閉じる")) } },
    )
}

@Composable
private fun ContentRow(c: LocalContent, update: UpdateInfo?, onToggle: (Boolean) -> Unit, onDelete: () -> Unit) {
    ListItem(
        headlineContent = { Text(c.displayName) },
        supportingContent = {
            Text(buildString {
                append(c.meta?.versionName ?: c.baseName)
                c.meta?.provider?.let { append("  ·  ").append(if (it == "modrinth") "Modrinth" else "CurseForge") }
                update?.let { append(tr("  ·  更新: ")).append(it.latest.name) }
            })
        },
        leadingContent = { ShapeAvatar(c.displayName, 40.dp) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(c.enabled, onToggle)
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, tr("削除")) }
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    )
}

@Composable
private fun WorldsTab(state: AppState, inst: Instance) {
    var refresh by remember { mutableIntStateOf(0) }
    val saves = remember(refresh, inst.id, state.progress["backup"]) { state.tools.worlds(inst) }
    val backups = remember(refresh, inst.id, state.progress["backup"]) { state.tools.backups(inst) }
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { pickFile(tr("ワールドの zip を選択"), listOf("zip"))?.let { state.importWorld(inst, it) } }) { Text(tr("zip から読み込む")) }
            OutlinedButton(onClick = { Platform.openFolder(state.tools.backupDir(inst)) }) { Text(tr("バックアップフォルダ")) }
            Spacer(Modifier.weight(1f))
            Text(tr("起動前に自動バックアップ"))
            Spacer(Modifier.width(8.dp))
            Switch(inst.autoBackup, { state.saveInstance(inst.copy(autoBackup = it)) })
            Spacer(Modifier.width(12.dp))
            Dropdown(tr("保存する世代"), listOf(3, 5, 10, 20, 50), state.settings.backupKeep, { "$it" }, { v -> state.updateSettings { it.copy(backupKeep = v) } }, Modifier.width(140.dp))
        }
        ProgressPanel(state.progress["backup"], Modifier.padding(top = 8.dp))
        if (saves.isEmpty()) Text(tr("ワールドはまだありません"), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.padding(top = 8.dp)) {
            items(saves, key = { "w:" + it.name }) { w ->
                val qp = "world:${w.name}"
                ListItem(
                    headlineContent = { Text(w.name) },
                    supportingContent = { Text(java.text.SimpleDateFormat("yyyy/MM/dd HH:mm").format(java.util.Date(w.lastModified()))) },
                    leadingContent = { ShapeAvatar(w.name, 40.dp, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.FilterChip(inst.quickPlay == qp, { state.saveInstance(inst.copy(quickPlay = if (inst.quickPlay == qp) null else qp)) }, label = { Text(tr("直接起動")) })
                            IconButton(onClick = { state.backupWorld(inst, w) }) { Icon(Icons.Outlined.Backup, tr("バックアップ")) }
                            IconButton(onClick = { Platform.openFolder(w) }) { Icon(Icons.Outlined.FolderOpen, tr("開く")) }
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                )
            }
            if (backups.isNotEmpty()) item { Text(tr("バックアップ"), Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium) }
            items(backups, key = { "b:" + it.name }) { b ->
                ListItem(
                    headlineContent = { Text(b.nameWithoutExtension) },
                    supportingContent = { Text(formatBytes(b.length())) },
                    trailingContent = {
                        Row {
                            TextButton(onClick = { state.restoreWorld(inst, b) }) { Text(tr("復元")) }
                            IconButton(onClick = { b.delete(); refresh++ }) { Icon(Icons.Outlined.Delete, tr("削除")) }
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                )
            }
        }
    }
}

@Composable
private fun ScreenshotsTab(state: AppState, inst: Instance) {
    var refreshShots by remember { mutableIntStateOf(0) }
    val shots = remember(inst.id, refreshShots) { state.tools.screenshots(inst) }
    if (shots.isEmpty()) { Text(tr("スクリーンショットはまだありません (F2 で撮影)"), color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(220.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(shots.size, key = { shots[it].name }) { i ->
            val f = shots[i]
            val img = remember(f) { runCatching { org.jetbrains.skia.Image.makeFromEncoded(f.readBytes()).toComposeImageBitmap() }.getOrNull() }
            Card(onClick = { Platform.openFile(f) }, shape = MaterialTheme.shapes.large) {
                if (img != null) androidx.compose.foundation.Image(img, f.name, Modifier.fillMaxWidth().aspectRatio(16f / 9f), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.nameWithoutExtension, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelMedium)
                    IconButton(onClick = { Platform.copyImage(f) }) { Icon(Icons.Outlined.ContentCopy, tr("コピー")) }
                    IconButton(onClick = { f.delete(); refreshShots++ }) { Icon(Icons.Outlined.Delete, tr("削除")) }
                }
            }
        }
    }
}

@Composable
private fun LogTab(state: AppState, inst: Instance) {
    val lines = state.logs[inst.id].orEmpty()
    val list = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.scrollToItem(lines.lastIndex) }
    Card(Modifier.fillMaxSize(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        if (lines.isEmpty()) Text(tr("ゲームを起動するとログが表示されます"), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer {
            LazyColumn(Modifier.padding(12.dp), state = list) {
                items(lines.size) { i ->
                    val l = lines[i]
                    val color = when {
                        "ERROR" in l || "FATAL" in l || "Exception" in l -> MaterialTheme.colorScheme.error
                        "WARN" in l -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Text(l, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = color)
                }
            }
        }
    }
}

@Composable
private fun InstanceSettingsTab(state: AppState, inst: Instance) {
    var name by remember(inst.id) { mutableStateOf(inst.name) }
    var memory by remember(inst.id) { mutableStateOf((inst.memoryMb ?: state.settings.defaultMemoryMb).toFloat()) }
    var jvmArgs by remember(inst.id) { mutableStateOf(inst.jvmArgs) }
    var javaPath by remember(inst.id) { mutableStateOf(inst.javaPath.orEmpty()) }
    var mc by remember(inst.id) { mutableStateOf(inst.mcVersion) }
    var group by remember(inst.id) { mutableStateOf(inst.group) }
    var notes by remember(inst.id) { mutableStateOf(inst.notes) }
    var server by remember(inst.id) { mutableStateOf(inst.quickPlay?.takeIf { it.startsWith("server:") }?.removePrefix("server:").orEmpty()) }
    var iconPath by remember(inst.id) { mutableStateOf(inst.iconPath) }
    val total = remember { state.tools.totalMemoryMb() }
    val recommended = remember(inst.id) { state.tools.recommendedMemoryMb(inst) }
    val maxMem = (total?.toFloat() ?: 32768f).coerceIn(2048f, 65536f)
    Column(Modifier.width(620.dp).androidxScroll(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InstanceIcon(inst.copy(iconPath = iconPath), 56.dp, shared = false)
            OutlinedButton(onClick = { pickFile(tr("アイコン画像を選択"), listOf("png", "jpg", "jpeg"))?.let { iconPath = it.path } }) { Text(tr("アイコンを変更")) }
            if (iconPath != null) TextButton(onClick = { iconPath = null }) { Text(tr("既定に戻す")) }
        }
        OutlinedTextField(name, { name = it }, label = { Text(tr("名前")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(group, { group = it }, label = { Text(tr("グループ")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Dropdown(tr("Minecraft バージョン"), state.manifest?.versions.orEmpty().map { it.id }, mc, { it }, { mc = it }, Modifier.fillMaxWidth())
        if (mc != inst.mcVersion && inst.loader != io.github.m3e.launcher.model.LoaderType.VANILLA) {
            Text(tr("Mod ごと移行すると、対応版がある Mod は更新し、ない Mod は無効にします (前の状態はスナップショットに保存)。"), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            FilledTonalButton(onClick = { state.planUpgrade(inst, mc) }) { Text(tr("Mod ごと {0} に移行", mc)) }
            ProgressPanel(state.progress["mods:${inst.id}"])
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("メモリ: {0} MB", memory.toInt()), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { memory = recommended.toFloat() }) { Text(tr("おすすめ: {0} MB", recommended)) }
        }
        Slider(memory, { memory = (it / 512).toInt() * 512f }, valueRange = 1024f..maxMem)
        if (total != null && memory > total * 0.75f) Text(tr("PC のメモリの 3/4 を超えています。ゲームや OS が重くなることがあります"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        total?.let { Text(tr("この PC のメモリ: {0} MB", it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Dropdown(tr("JVM 引数のプリセット"), io.github.m3e.launcher.core.InstanceTools.jvmPresets, io.github.m3e.launcher.core.InstanceTools.jvmPresets.firstOrNull { it.second == jvmArgs }, { tr(it.first) }, { jvmArgs = it.second }, Modifier.fillMaxWidth())
        OutlinedTextField(jvmArgs, { jvmArgs = it }, label = { Text(tr("追加の JVM 引数")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Dropdown(tr("見つかった Java"), listOf<io.github.m3e.launcher.core.DetectedJava?>(null) + state.javaInstalls, state.javaInstalls.firstOrNull { it.executable.path == javaPath },
            { it?.let { j -> "Java ${j.version} — ${j.executable.path}" } ?: tr("自動 (おすすめ)") }, { javaPath = it?.executable?.path.orEmpty() }, Modifier.fillMaxWidth())
        OutlinedTextField(javaPath, { javaPath = it }, label = { Text(tr("Java のパス (空欄で自動)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(server, { server = it }, label = { Text(tr("起動時に接続するサーバー (例: play.example.com)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(notes, { notes = it }, label = { Text(tr("メモ")) }, minLines = 3, modifier = Modifier.fillMaxWidth())
        FilledTonalButton(onClick = {
            val changedVersion = mc != inst.mcVersion
            val qp = when {
                server.isNotBlank() -> "server:" + server.trim()
                inst.quickPlay?.startsWith("server:") == true -> null
                else -> inst.quickPlay
            }
            state.saveInstance(inst.copy(
                name = name, memoryMb = memory.toInt(), jvmArgs = jvmArgs, javaPath = javaPath.ifBlank { null }, mcVersion = mc,
                installedVersionId = if (changedVersion) null else inst.installedVersionId,
                loaderVersion = if (changedVersion) null else inst.loaderVersion,
                group = group.trim(), notes = notes, quickPlay = qp, iconPath = iconPath,
            ))
            state.notify(tr("保存しました"))
        }) { Text(tr("保存")) }
    }
}

@Composable
private fun PackUpdateCard(state: AppState, inst: Instance) {
    val pack = inst.pack ?: return
    var latest by remember(inst.id, pack.versionId) { mutableStateOf<io.github.m3e.launcher.api.ProjectFile?>(null) }
    var checked by remember(inst.id, pack.versionId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Card(Modifier.padding(top = 12.dp).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("Modpack: {0}", pack.versionName), Modifier.weight(1f))
            ProgressPanel(state.progress["modpack"], Modifier.width(220.dp))
            when {
                latest != null -> FilledTonalButton(onClick = { state.updatePack(inst, latest!!); latest = null }) { Text(tr("{0} に更新", latest!!.name)) }
                checked -> Text(tr("最新です"), color = MaterialTheme.colorScheme.onSecondaryContainer)
                else -> OutlinedButton(onClick = {
                    scope.launch { latest = runCatching { state.checkPackUpdate(inst) }.onFailure { state.notify(it.message ?: "") }.getOrNull(); checked = true }
                }) { Text(tr("更新を確認")) }
            }
        }
    }
}

@Composable
private fun ExportDialog(state: AppState, inst: Instance, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("「{0}」を書き出す", inst.name)) },
        text = {
            Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExportOption(tr("Modrinth 形式 (.mrpack)"), tr("M3E・Prism・Modrinth App などで読み込めます。Modrinth の Mod は URL だけを含むので小さく、それ以外は中に同梱します。")) {
                    saveFile(tr("Modrinth 形式で書き出し"), "${inst.name}.mrpack")?.let { state.exportMrpack(inst, it); onDismiss() }
                }
                ExportOption(tr("CurseForge 形式 (.zip)"), tr("CurseForge アプリで読み込めます。CurseForge の Mod はファイル ID で参照し、それ以外は overrides に入れます。")) {
                    saveFile(tr("CurseForge 形式で書き出し"), "${inst.name}.zip")?.let { state.exportCurseForge(inst, it); onDismiss() }
                }
                ExportOption(tr("サーバーパック (.zip)"), tr("サーバーに必要な Mod と設定だけをまとめます。Modrinth で「クライアント専用」とされた Mod は除外します。")) {
                    saveFile(tr("サーバーパックを書き出し"), "${inst.name}-server.zip")?.let { state.exportServerPack(inst, it); onDismiss() }
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)) {
                    Text(tr("共有するとき: 友達には .mrpack を渡すのがおすすめです。同梱した Mod (overrides) は再配布にあたるため、公開配布する場合は各 Mod のライセンスを確認してください。ワールドやスクリーンショットは含まれません。"),
                        Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("閉じる")) } },
    )
}

@Composable
private fun ExportOption(title: String, desc: String, onClick: () -> Unit) {
    androidx.compose.material3.OutlinedCard(onClick = onClick, Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun UpgradeDialog(state: AppState) {
    val (inst, mc, plan) = state.upgradePlan ?: return
    AlertDialog(
        onDismissRequest = { state.upgradePlan = null },
        title = { Text(tr("「{0}」を {1} に移行", inst.name, mc)) },
        text = {
            LazyColumn(Modifier.width(560.dp).heightIn(max = 480.dp)) {
                item { Text(tr("更新できる Mod: {0} 件", plan.updates.size), style = MaterialTheme.typography.titleSmall) }
                items(plan.updates, key = { "u" + it.content.file.name }) { Text("  ✓ ${it.content.displayName} → ${it.latest.name}", style = MaterialTheme.typography.bodySmall) }
                item { Text(tr("対応版がなく無効にする Mod: {0} 件", plan.unavailable.size), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error) }
                items(plan.unavailable, key = { "x" + it.file.name }) { Text("  ✗ ${it.displayName}", style = MaterialTheme.typography.bodySmall) }
                if (plan.unknown.isNotEmpty()) {
                    item { Text(tr("出所不明でそのままにする Mod: {0} 件 (「Mod を識別」で調べられます)", plan.unknown.size), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall) }
                    items(plan.unknown, key = { "?" + it.file.name }) { Text("  ? ${it.displayName}", style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { state.applyUpgrade() }) { Text(tr("移行する")) } },
        dismissButton = { TextButton(onClick = { state.upgradePlan = null }) { Text(tr("キャンセル")) } },
    )
}

@Composable
private fun Modifier.androidxScroll() = verticalScroll(rememberScrollState())
