package io.github.m3e.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.core.ServerEntry
import io.github.m3e.launcher.core.ServerPing
import io.github.m3e.launcher.core.ServerStatus
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Instance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ServersTab(state: AppState, inst: Instance) {
    var tab by remember { mutableIntStateOf(0) }
    Column {
        SecondaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            Tab(tab == 0, { tab = 0 }, text = { Text(tr("マルチプレイ")) })
            Tab(tab == 1, { tab = 1 }, text = { Text(tr("自分のサーバー")) })
        }
        Column(Modifier.padding(top = 12.dp)) { if (tab == 0) MultiplayerList(state, inst) else OwnServer(state, inst) }
    }
}

@Composable
private fun MultiplayerList(state: AppState, inst: Instance) {
    val list = remember(inst.id) { mutableStateListOf<ServerEntry>().apply { addAll(state.servers.serverList(inst)) } }
    val status = remember(inst.id) { mutableStateMapOf<String, Result<ServerStatus>>() }
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var round by remember { mutableIntStateOf(0) }
    fun save() = state.servers.saveServerList(inst, list.toList())
    LaunchedEffect(round, list.size) {
        list.toList().forEach { s -> launch { status[s.ip] = withContext(Dispatchers.IO) { runCatching { ServerPing.ping(s.ip) } } } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(name, { name = it }, label = { Text(tr("名前")) }, singleLine = true, modifier = Modifier.width(200.dp))
        OutlinedTextField(address, { address = it }, label = { Text(tr("アドレス")) }, singleLine = true, modifier = Modifier.weight(1f))
        FilledTonalButton(enabled = address.isNotBlank(), onClick = {
            list += ServerEntry(name.ifBlank { address.trim() }, address.trim()); save(); name = ""; address = ""
        }) { Text(tr("追加")) }
        IconButton(onClick = { status.clear(); round++ }) { Icon(Icons.Outlined.Refresh, tr("再読み込み")) }
    }
    Text(tr("ゲーム内のサーバー一覧 (servers.dat) と同じものです。"), Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn {
        items(list.toList(), key = { it.ip + it.name }) { s ->
            val st = status[s.ip]
            ListItem(
                headlineContent = { Text(s.name) },
                supportingContent = {
                    Text(when {
                        st == null -> tr("{0} — 確認中…", s.ip)
                        st.isFailure -> tr("{0} — 接続できません", s.ip)
                        else -> st.getOrThrow().let { "${s.ip} — ${it.motd.lines().firstOrNull().orEmpty()}" }
                    }, maxLines = 2)
                },
                leadingContent = {
                    val fav = (st?.getOrNull()?.favicon ?: s.icon?.let { "data:image/png;base64,$it" })
                    val img = remember(fav) { fav?.substringAfter("base64,")?.let { b -> runCatching { org.jetbrains.skia.Image.makeFromEncoded(java.util.Base64.getMimeDecoder().decode(b)).toComposeImageBitmap() }.getOrNull() } }
                    if (img != null) androidx.compose.foundation.Image(img, null, Modifier.height(40.dp).width(40.dp)) else ShapeAvatar(s.name, 40.dp)
                },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        st?.getOrNull()?.let { Text("${it.online}/${it.max} · ${if (it.pingMs >= 0) "${it.pingMs} ms" else "-"}", style = MaterialTheme.typography.labelMedium) }
                        Button(onClick = { state.servers.joinServer(inst, s.ip) }) { Text(tr("参加")) }
                        IconButton(onClick = { list.remove(s); save() }) { Icon(Icons.Outlined.Delete, tr("削除")) }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            )
        }
    }
}

@Composable
private fun OwnServer(state: AppState, inst: Instance) {
    val running = state.servers.serverProcs.containsKey(inst.id)
    var eula by remember { mutableStateOf(state.servers.serverEulaAccepted(inst)) }
    var memory by remember { mutableStateOf(2048f) }
    var sync by remember { mutableStateOf(true) }
    var command by remember { mutableStateOf("") }
    val logs = state.servers.serverLogs[inst.id].orEmpty()
    val listState = rememberLazyListState()
    LaunchedEffect(logs.size) { if (logs.isNotEmpty()) listState.scrollToItem(logs.lastIndex) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("このインスタンスと同じバージョン・ローダーのサーバーをこの PC で動かします。同じネットワークの友達は「この PC の IP アドレス:25565」で参加できます。"),
            style = MaterialTheme.typography.bodySmall)
        if (!state.servers.serverEulaAccepted(inst)) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(eula, { eula = it })
            Text(tr("Minecraft EULA に同意します"))
            TextButton(onClick = { Platform.openInBrowser("https://aka.ms/MinecraftEULA") }) { Text(tr("EULA を読む")) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("メモリ: {0} MB", memory.toInt()))
            androidx.compose.material3.Slider(memory, { memory = (it / 512).toInt() * 512f }, valueRange = 1024f..16384f, modifier = Modifier.width(240.dp), enabled = !running)
            if (inst.loader != io.github.m3e.launcher.model.LoaderType.VANILLA) {
                Checkbox(sync, { sync = it }, enabled = !running); Text(tr("Mod と設定をコピー (クライアント専用 Mod は除く)"))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!running) Button(enabled = eula || state.servers.serverEulaAccepted(inst), onClick = { state.servers.startServer(inst, eula, memory.toInt(), sync) }) { Text(tr("サーバーを起動")) }
            else Button(onClick = { state.servers.stopServer(inst) }) { Text(tr("停止")) }
            OutlinedButton(onClick = { Platform.openFolder(state.servers.serverDir(inst).apply { mkdirs() }) }) { Icon(Icons.Outlined.FolderOpen, null); Text(tr("サーバーフォルダ")) }
        }
        ProgressPanel(state.progress["server:${inst.id}"])
        Card(Modifier.fillMaxWidth().weight(1f, fill = false).height(320.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
            SelectionContainer {
                LazyColumn(Modifier.padding(12.dp).fillMaxSize(), state = listState) {
                    items(logs.size) { i -> Text(logs[i], fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        if (running) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(command, { command = it }, placeholder = { Text(tr("コマンド (例: op プレイヤー名)")) }, singleLine = true, modifier = Modifier.weight(1f))
            FilledTonalButton(enabled = command.isNotBlank(), onClick = { state.servers.serverCommand(inst, command); command = "" }) { Text(tr("送信")) }
        }
    }
}
