package io.github.m3e.launcher.ui

import io.github.m3e.launcher.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumExtendedFloatingActionButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.model.LoaderType

@Composable
fun InstancesScreen(state: AppState) {
    var creating by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val compact = state.settings.compactLayout
    val sorted = state.instances.filter { query.isBlank() || query.lowercase() in (it.name + " " + it.mcVersion + " " + it.group).lowercase() }.let { list ->
        when (state.settings.instanceSort) {
            "NAME" -> list.sortedBy { it.name.lowercase() }
            "VERSION" -> list.sortedByDescending { it.mcVersion }
            "PLAYTIME" -> list.sortedByDescending { it.playTimeMs }
            else -> list.sortedByDescending { maxOf(it.lastPlayed, it.createdAt) }
        }
    }
    val groups = sorted.groupBy { it.group }.toSortedMap(compareBy { if (it.isBlank()) "\uFFFF" else it.lowercase() })
    Box(Modifier.fillMaxSize()) {
        Column {
            ScreenTitle(tr("インスタンス"), tr("{0} 個", state.instances.size)) {
                OutlinedButton(onClick = { pickFile(tr("Modpack を選択"), listOf(".mrpack", ".zip"))?.let(state::importModpack) }) {
                    Icon(Icons.Outlined.FileOpen, null); Spacer(Modifier.width(8.dp)); Text(tr("Modpack を読み込む"))
                }
            }
            ProgressPanel(state.progress["modpack"], Modifier.padding(bottom = 12.dp))
            Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(query, { query = it }, placeholder = { Text(tr("インスタンスを検索")) }, singleLine = true, modifier = Modifier.weight(1f))
                ConnectedChoice(listOf("RECENT", "NAME", "VERSION", "PLAYTIME"), state.settings.instanceSort,
                    { when (it) { "NAME" -> tr("名前"); "VERSION" -> tr("バージョン"); "PLAYTIME" -> tr("プレイ時間"); else -> tr("最近") } },
                    { v -> state.updateSettings { it.copy(instanceSort = v) } })
            }
            LazyVerticalGrid(GridCells.Adaptive(if (compact) 190.dp else 240.dp), horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp)) {
              groups.forEach { (group, list) ->
                if (groups.size > 1 || group.isNotBlank()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }, key = "g:$group") {
                    Text(group.ifBlank { tr("グループなし") }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
                }
                items(list, key = { it.id }) { inst ->
                    ElevatedCard(onClick = { state.openInstanceId = inst.id }, shape = MaterialTheme.shapes.large) {
                        Column(Modifier.padding(if (compact) 12.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                InstanceIcon(inst, if (compact) 40.dp else 56.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(inst.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(inst.mcVersion, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LoaderBadge(inst.loader, inst.loaderVersion)
                            }
                            inst.importedFrom?.let { Text(tr("{0} から", tr(it)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            PlayButton(state, inst, large = false)
                            ProgressPanel(state.progress[inst.id])
                        }
                    }
                }
              }
            }
        }
        MediumExtendedFloatingActionButton(
            text = { Text(tr("新規作成")) },
            icon = { Icon(Icons.Outlined.Add, null) },
            onClick = { creating = true },
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
    if (creating) CreateInstanceDialog(state) { creating = false }
}

@Composable
fun CreateInstanceDialog(state: AppState, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var showSnapshots by remember { mutableStateOf(false) }
    val versions = state.manifest?.versions.orEmpty().filter { showSnapshots || it.type == "release" }.map { it.id }
    var mc by remember { mutableStateOf(state.manifest?.latest?.release) }
    var loader by remember { mutableStateOf(LoaderType.VANILLA) }
    val loaderVersions = remember { mutableStateListOf<String>() }
    var loaderVersion by remember { mutableStateOf<String?>(null) }
    var loadingLoaders by remember { mutableStateOf(false) }
    var withApi by remember { mutableStateOf(true) }

    LaunchedEffect(mc, loader) {
        loaderVersions.clear(); loaderVersion = null
        val v = mc ?: return@LaunchedEffect
        if (loader == LoaderType.VANILLA) return@LaunchedEffect
        loadingLoaders = true
        runCatching { state.loaderMeta.loaderVersions(loader, v) }
            .onSuccess { loaderVersions.addAll(it); loaderVersion = it.firstOrNull() }
            .onFailure { state.notify(tr("{0} のバージョン取得に失敗: {1}", loader.displayName, it.message)) }
        loadingLoaders = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("インスタンスを作成")) },
        text = {
            Column(Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("名前")) }, placeholder = { Text(mc ?: "") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Dropdown(tr("Minecraft バージョン"), versions, mc, { it }, { mc = it }, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(showSnapshots, { showSnapshots = it }); Text(tr("スナップショットも表示"))
                }
                Text(tr("Mod ローダー"), style = MaterialTheme.typography.labelLarge)
                ConnectedChoice(LoaderType.entries, loader, { it.displayName }, { loader = it })
                if (loader != LoaderType.VANILLA) {
                    if (!loadingLoaders && loaderVersions.isEmpty()) Text(tr("このバージョンに対応する {0} はありません", loader.displayName), color = MaterialTheme.colorScheme.error)
                    Dropdown(tr("{0} バージョン", loader.displayName), loaderVersions, loaderVersion, { it }, { loaderVersion = it }, Modifier.fillMaxWidth(), enabled = !loadingLoaders)
                    state.apiProjectFor(loader)?.let { (_, title) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(withApi, { withApi = it }); Text(tr("{0} も入れる (ほとんどの Mod に必要)", title))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        },
        confirmButton = {
            TextButton(
                enabled = mc != null && (loader == LoaderType.VANILLA || loaderVersion != null),
                onClick = { state.createInstance(name.ifBlank { mc!! }, mc!!, loader, loaderVersion, withApi && state.apiProjectFor(loader) != null); onDismiss() },
            ) { Text(tr("作成")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("キャンセル")) } },
    )
}
