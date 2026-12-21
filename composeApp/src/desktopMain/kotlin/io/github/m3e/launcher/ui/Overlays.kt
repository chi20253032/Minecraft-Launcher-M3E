package io.github.m3e.launcher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.Destination
import io.github.m3e.launcher.i18n.tr

private data class Command(val title: String, val hint: String, val run: () -> Unit)

/** Ctrl+K: jump to an instance, a page, or search mods. */
@Composable
fun CommandPalette(state: AppState) {
    var query by remember { mutableStateOf("") }
    var index by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val pages = listOf(
        Destination.HOME to "ホーム", Destination.INSTANCES to "インスタンス", Destination.DISCOVER to "探す",
        Destination.IMPORT to "引き継ぎ", Destination.ACCOUNTS to "アカウント", Destination.SETTINGS to "設定",
        Destination.RECORDS to "プレイ記録",
    )
    val all = buildList {
        state.instances.forEach { inst ->
            add(Command(tr("▶ {0} をプレイ", inst.name), inst.mcVersion) { state.play(inst) })
            add(Command(inst.name, tr("インスタンスを開く")) { state.destination = Destination.INSTANCES; state.openInstanceId = inst.id })
        }
        pages.forEach { (d, label) -> add(Command(tr(label), tr("ページ")) { state.destination = d; state.openInstanceId = null }) }
        if (query.isNotBlank()) add(Command(tr("「{0}」を Mod 検索", query), tr("探す")) { state.discoverQuery = query; state.destination = Destination.DISCOVER })
    }
    val hits = all.filter { query.isBlank() || query.lowercase() in (it.title + " " + it.hint).lowercase() }.take(30)
    fun runAt(i: Int) { hits.getOrNull(i)?.let { state.paletteOpen = false; it.run() } }
    AlertDialog(
        onDismissRequest = { state.paletteOpen = false },
        confirmButton = {},
        text = {
            Column(Modifier.width(560.dp)) {
                OutlinedTextField(query, { query = it; index = 0 }, singleLine = true, placeholder = { Text(tr("インスタンス・ページ・Mod を検索 (Ctrl+K)")) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> { index = (index + 1).coerceAtMost(hits.lastIndex); true }
                            Key.DirectionUp -> { index = (index - 1).coerceAtLeast(0); true }
                            Key.Enter -> { runAt(index); true }
                            Key.Escape -> { state.paletteOpen = false; true }
                            else -> false
                        }
                    })
                LazyColumn(Modifier.heightIn(max = 420.dp).padding(top = 8.dp)) {
                    items(hits.size) { i ->
                        val c = hits[i]
                        ListItem(
                            headlineContent = { Text(c.title) },
                            supportingContent = { Text(c.hint) },
                            modifier = Modifier.clickable { runAt(i) },
                            colors = androidx.compose.material3.ListItemDefaults.colors(
                                containerColor = if (i == index) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            ),
                        )
                    }
                }
            }
        },
    )
}

/** First-run guide: sign in, then make or import an instance. */
@Composable
fun OnboardingDialog(state: AppState) {
    var step by remember { mutableIntStateOf(0) }
    val steps = listOf(
        "M3E Launcher へようこそ" to "Minecraft Java Edition を、Mod や Modpack と一緒に起動できるランチャーです。3 ステップで準備しましょう。",
        "1. Microsoft アカウントでログイン" to "購入済みの Minecraft アカウントでログインします。Azure のクライアント ID がない場合は、設定で互換ログインを有効にできます。",
        "2. インスタンスを作る" to "遊びたいバージョンと Mod ローダー (Fabric など) を選んで作成します。Modpack ファイルや他のランチャーからの引き継ぎもできます。",
        "3. Mod を探して遊ぶ" to "「探す」で Modrinth / CurseForge の Mod を検索し、ワンクリックで導入できます。困ったら Ctrl+K で何でも検索できます。",
    )
    AlertDialog(
        onDismissRequest = {},
        title = { Text(tr(steps[step].first)) },
        text = {
            Column(Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(tr(steps[step].second))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (step) {
                        1 -> Button(onClick = { state.finishOnboarding(); state.destination = Destination.ACCOUNTS }) { Text(tr("ログインへ")) }
                        2 -> {
                            Button(onClick = { state.finishOnboarding(); state.destination = Destination.INSTANCES }) { Text(tr("インスタンスへ")) }
                            TextButton(onClick = { state.finishOnboarding(); state.destination = Destination.IMPORT }) { Text(tr("引き継ぎ")) }
                        }
                        3 -> Button(onClick = { state.finishOnboarding(); state.destination = Destination.DISCOVER }) { Text(tr("Mod を探す")) }
                    }
                }
                LinearStepper(step, steps.size)
            }
        },
        confirmButton = {
            if (step < steps.lastIndex) TextButton(onClick = { step++ }) { Text(tr("次へ")) }
            else TextButton(onClick = { state.finishOnboarding() }) { Text(tr("はじめる")) }
        },
        dismissButton = {
            Row {
                if (step > 0) TextButton(onClick = { step-- }) { Text(tr("戻る")) }
                TextButton(onClick = { state.finishOnboarding() }) { Text(tr("スキップ")) }
            }
        },
    )
}

@Composable
private fun LinearStepper(step: Int, count: Int) {
    androidx.compose.material3.LinearWavyProgressIndicator(progress = { (step + 1f) / count }, modifier = Modifier.fillMaxWidth())
}

/** Every running job (installs, downloads, imports) with a cancel button. */
@Composable
fun DownloadQueue(state: AppState, modifier: Modifier = Modifier) {
    val jobs = state.progress.entries.toList()
    if (jobs.isEmpty()) return
    ElevatedCard(modifier.width(360.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("実行中 ({0})", jobs.size), style = MaterialTheme.typography.titleSmall)
            jobs.take(5).forEach { (key, p) ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    ProgressPanel(p, Modifier.weight(1f))
                    if (key != "login") IconButton(onClick = { state.cancelJob(key) }) { Icon(Icons.Outlined.Close, tr("キャンセル")) }
                }
            }
            if (jobs.size > 5) Text(tr("ほか {0} 件", jobs.size - 5), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun OfflineChip(state: AppState, modifier: Modifier = Modifier) {
    if (!state.offline) return
    androidx.compose.material3.AssistChip(onClick = {}, label = { Text(tr("オフライン"), style = MaterialTheme.typography.labelSmall) }, modifier = modifier,
        leadingIcon = { Icon(Icons.Outlined.CloudOff, null) })
}

