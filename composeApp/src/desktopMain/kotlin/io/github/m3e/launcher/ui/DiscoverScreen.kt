package io.github.m3e.launcher.ui

import io.github.m3e.launcher.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import io.github.m3e.launcher.api.ContentKind
import io.github.m3e.launcher.api.ProjectFile
import io.github.m3e.launcher.api.ProjectHit
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.model.Instance
import kotlinx.coroutines.delay

@Composable
fun DiscoverScreen(state: AppState) {
    var providerId by remember { mutableStateOf("modrinth") }
    var kind by remember { mutableStateOf(ContentKind.MOD) }
    var query by remember { mutableStateOf(state.discoverQuery) }
    val target = state.instance(state.discoverTarget) ?: state.instances.firstOrNull()
    val results = remember { mutableStateListOf<ProjectHit>() }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<ProjectHit?>(null) }

    LaunchedEffect(providerId, kind, query, target?.id, target?.mcVersion, target?.loader) {
        delay(350) // debounce typing
        loading = true; error = null
        val p = state.mods.provider(providerId)
        runCatching { p.search(query, kind, target?.mcVersion, target?.loader) }
            .onSuccess { results.clear(); results.addAll(it) }
            .onFailure { results.clear(); error = it.message }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tr("コンテンツを探す"), target?.let { tr("インストール先: {0} ({1} · {2})", it.name, it.mcVersion, it.loader.displayName) })
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ConnectedChoice(listOf("modrinth", "curseforge"), providerId, { if (it == "modrinth") "Modrinth" else "CurseForge" }, { providerId = it })
            if (state.instances.isNotEmpty()) Dropdown(tr("インストール先"), state.instances.toList(), target, { it.name }, { state.discoverTarget = it.id }, Modifier.width(280.dp))
        }
        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ContentKind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, label = { Text(k.label) }) }
        }
        OutlinedTextField(query, { query = it; state.discoverQuery = it }, Modifier.fillMaxWidth(), placeholder = { Text(tr("検索…")) }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
            singleLine = true, shape = MaterialTheme.shapes.extraLarge)
        ProgressPanel(state.progress["modpack"], Modifier.padding(top = 8.dp))
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) {
            when {
                loading -> ContainedLoadingIndicator(Modifier.align(Alignment.Center).size(72.dp))
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(results, key = { it.provider + it.id }) { hit -> HitCard(state, hit, kind, target) { selected = hit } }
                }
            }
        }
    }
    selected?.let { hit -> VersionsDialog(state, hit, kind, target) { selected = null } }
}

@Composable
private fun HitCard(state: AppState, hit: ProjectHit, kind: ContentKind, target: Instance?, onClick: () -> Unit) {
    ElevatedCard(onClick = onClick, shape = MaterialTheme.shapes.large) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            RemoteIcon(state.http, hit.iconUrl, hit.title, 64.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(hit.title, style = MaterialTheme.typography.titleMedium)
                if (hit.author.isNotBlank()) Text("by ${hit.author}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(hit.description, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(16.dp)); Text(formatCount(hit.downloads), style = MaterialTheme.typography.labelLarge)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { Platform.openInBrowser(hit.pageUrl) }) { Icon(Icons.Outlined.OpenInNew, tr("ページを開く")) }
                    val busy = state.progress.containsKey("quick:${hit.id}") || state.progress.containsKey("mod:${hit.id}")
                    androidx.compose.material3.FilledTonalButton(
                        onClick = { state.quickInstall(hit, kind, target) },
                        enabled = !busy && (kind == ContentKind.MODPACK || target != null),
                    ) {
                        if (busy) androidx.compose.material3.LoadingIndicator(Modifier.size(20.dp))
                        else Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("インストール"))
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionsDialog(state: AppState, hit: ProjectHit, kind: ContentKind, target: Instance?, onDismiss: () -> Unit) {
    val versions = remember { mutableStateListOf<ProjectFile>() }
    var loading by remember { mutableStateOf(true) }
    var allVersions by remember { mutableStateOf(false) }
    var showTest by remember { mutableStateOf(false) }
    LaunchedEffect(allVersions) {
        loading = true
        val mc = if (allVersions || kind == ContentKind.MODPACK) null else target?.mcVersion
        val loader = if (allVersions || kind == ContentKind.MODPACK) null else target?.loader
        runCatching { state.mods.provider(hit.provider).versions(hit.id, mc, loader, kind) }
            .onSuccess { versions.clear(); versions.addAll(it) }
            .onFailure { state.notify(it.message ?: tr("取得に失敗しました")) }
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(hit.title) },
        text = {
            Column(Modifier.width(560.dp).heightIn(max = 480.dp)) {
                Text(if (kind == ContentKind.MODPACK) tr("新しいインスタンスとしてインストールします") else tr("インストール先: {0}", target?.name ?: tr("(インスタンスがありません)")),
                    style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(showTest, { showTest = !showTest }, label = { Text(tr("テスト版も表示")) })
                    FilterChip(allVersions, { allVersions = !allVersions }, label = { Text(tr("非対応バージョンも表示")) })
                }
                if (loading) ContainedLoadingIndicator(Modifier.align(Alignment.CenterHorizontally))
                else if (versions.isEmpty()) Text(tr("対応するバージョンがありません"), color = MaterialTheme.colorScheme.error)
                val mcForPick = if (allVersions || kind == ContentKind.MODPACK) null else target?.mcVersion
                val recommended = io.github.m3e.launcher.api.VersionPicker.recommended(versions, mcForPick)
                val shown = versions.filter { showTest || !io.github.m3e.launcher.api.VersionPicker.isTestBuild(it) || it == recommended }
                    .sortedByDescending { it == recommended }
                if (!loading && versions.isNotEmpty() && shown.size < versions.size)
                    Text(tr("テスト版 {0} 件を非表示", versions.size - shown.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn {
                    items(shown, key = { it.versionId }) { v ->
                        val isRec = v == recommended
                        ListItem(
                            overlineContent = if (isRec) ({ Text(tr("★ おすすめ"), color = MaterialTheme.colorScheme.primary, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }) else null,
                            headlineContent = { Text(v.name) },
                            supportingContent = {
                                Text((v.gameVersions.take(4) + v.loaders).joinToString(", ") +
                                    (if (v.channel != "release") "  ·  ${v.channel}" else "") +
                                    if (v.url == null) tr("  ·  手動ダウンロード") else "")
                            },
                            trailingContent = {
                                val install = {
                                    if (kind == ContentKind.MODPACK) state.installModpackFromProvider(v, hit.title)
                                    else state.installContent(target!!, v, kind, hit.title)
                                    onDismiss()
                                }
                                if (isRec) androidx.compose.material3.Button(enabled = kind == ContentKind.MODPACK || target != null, onClick = install) { Text(tr("インストール")) }
                                else TextButton(enabled = kind == ContentKind.MODPACK || target != null, onClick = install) { Text(tr("インストール")) }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("閉じる")) } },
    )
}
