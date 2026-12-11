package io.github.m3e.launcher.ui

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.core.SourceLauncher

@Composable
fun ImportScreen(state: AppState) {
    val checked = remember { mutableStateMapOf<String, Boolean>() }
    val versionOverride = remember { mutableStateMapOf<String, String>() }
    var link by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf(SourceLauncher.PRISM) }
    LaunchedEffect(Unit) { if (state.importCandidates.isEmpty()) state.scanImports() }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tr("他のランチャーから引き継ぐ"), tr("公式ランチャー・Prism・MultiMC・CurseForge・Modrinth・ATLauncher・GDLauncher に対応")) {
            OutlinedButton(onClick = { state.scanImports() }) { Icon(Icons.Outlined.Refresh, null); Spacer(Modifier.width(6.dp)); Text(tr("再検索")) }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), shape = MaterialTheme.shapes.large) {
            Text(tr("ワールド・Mod・設定・リソースパックを取り込みます。ログイン情報は安全のため引き継がれません。取り込み後にこのランチャーで Microsoft アカウントにログインしてください。"),
                Modifier.padding(16.dp))
        }
        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Dropdown(tr("場所を指定して検索"), SourceLauncher.entries, source, { it.label }, { source = it }, Modifier.width(260.dp))
            FilledTonalButton(onClick = { pickDirectory(tr("{0} のデータフォルダを選択", source.label))?.let { state.scanImports(mapOf(source to it)) } }) {
                Icon(Icons.Outlined.FolderOpen, null); Spacer(Modifier.width(6.dp)); Text(tr("フォルダを選択"))
            }
            Spacer(Modifier.weight(1f))
            if (Platform.os != io.github.m3e.launcher.core.Os.WINDOWS) {
                Switch(link, { link = it }); Text(tr("コピーせずリンクする"))
            }
        }
        ProgressPanel(state.progress["import"])
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.importCandidates, key = { it.gameDir.path + it.name }) { c ->
                val key = c.gameDir.path + c.name
                Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Row(Modifier.padding(12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked[key] == true, { checked[key] = it })
                        ShapeAvatar(c.name, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium)
                            Text(tr("{0}  ·  Mod {1} 件  ·  {2}", c.source.label, c.modCount, formatBytes(c.sizeBytes)), style = MaterialTheme.typography.bodySmall)
                            Text(c.gameDir.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LoaderBadge(c.loader, c.loaderVersion)
                        Spacer(Modifier.width(12.dp))
                        OutlinedTextField(versionOverride[key] ?: c.mcVersion.orEmpty(), { versionOverride[key] = it }, Modifier.width(140.dp),
                            label = { Text(tr("MC バージョン")) }, singleLine = true, isError = (versionOverride[key] ?: c.mcVersion).isNullOrBlank())
                    }
                }
            }
        }
        val selected = state.importCandidates.filter { checked[it.gameDir.path + it.name] == true }
        Button(
            enabled = selected.isNotEmpty() && selected.all { !(versionOverride[it.gameDir.path + it.name] ?: it.mcVersion).isNullOrBlank() } && !state.progress.containsKey("import"),
            onClick = { state.runImport(selected.map { it to (versionOverride[it.gameDir.path + it.name] ?: it.mcVersion) }, link); checked.clear() },
            modifier = Modifier.align(Alignment.End).padding(top = 12.dp),
        ) { Text(tr("{0} 件を取り込む", selected.size)) }
    }
}
