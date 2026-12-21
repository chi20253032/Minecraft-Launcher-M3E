package io.github.m3e.launcher.ui

import io.github.m3e.launcher.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.Destination
import io.github.m3e.launcher.model.Instance

@Composable
fun HomeScreen(state: AppState) {
    val account = state.selectedAccount
    val last = state.instances.maxByOrNull { maxOf(it.lastPlayed, it.createdAt) }
    val feed by androidx.compose.runtime.produceState<HomeFeed?>(null, state.instances.toList(), state.running.isEmpty()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { loadHomeFeed(state) }.getOrNull() }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text(if (account != null) tr("おかえりなさい、{0}", account.name) else tr("ようこそ"), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)

        state.appUpdate?.let { u ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), shape = MaterialTheme.shapes.large) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("新しいバージョン {0} があります", u.version), style = MaterialTheme.typography.titleMedium)
                        if (u.notes.isNotBlank()) Text(u.notes.lines().filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("**Full") }.take(3)
                            .joinToString("\n") { it.replace(Regex(" by @\\S+ in https?://\\S+$"), "") }, style = MaterialTheme.typography.bodySmall)
                    }
                    FilledTonalButton(onClick = state::installAppUpdate, enabled = !state.progress.containsKey("update")) { Text(tr("アップデート")) }
                }
            }
            ProgressPanel(state.progress["update"])
        }

        // Hero card
        Card(
            Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Row(Modifier.padding(32.dp), verticalAlignment = Alignment.CenterVertically) {
                ShapeAvatar(last?.name ?: "M", 112.dp, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(28.dp))
                Column(Modifier.weight(1f)) {
                    if (last == null) {
                        Text(tr("最初のインスタンスを作成しましょう"), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { state.destination = Destination.INSTANCES }) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text(tr("インスタンスを作成")) }
                    } else {
                        Text(tr("前回のプレイ"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(last.name, style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Minecraft ${last.mcVersion}", color = MaterialTheme.colorScheme.onPrimaryContainer)
                            LoaderBadge(last.loader, last.loaderVersion)
                        }
                        Spacer(Modifier.height(20.dp))
                        PlayButton(state, last, large = true)
                    }
                }
            }
        }
        ProgressPanel(last?.let { state.progress[it.id] })

        ContinueRow(state, feed?.places.orEmpty())
        ScreenshotRow(feed?.shots.orEmpty())

        if (state.instances.size > 1) {
            Text(tr("最近のインスタンス"), style = MaterialTheme.typography.titleLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(state.instances.filter { it.id != last?.id }.take(10), key = { it.id }) { inst ->
                    ElevatedCard(
                        onClick = { state.destination = Destination.INSTANCES; state.openInstanceId = inst.id },
                        modifier = Modifier.width(220.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ShapeAvatar(inst.name, 48.dp)
                            Text(inst.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            LoaderBadge(inst.loader, null)
                            PlayButton(state, inst, large = false)
                        }
                    }
                }
            }
        }
        if (!state.loginAvailable) {
            LoginUnavailableCard(state)
        } else if (account == null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), shape = MaterialTheme.shapes.large) {
                Row(Modifier.padding(20.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("プレイするには Minecraft を所有している Microsoft アカウントでログインしてください"), Modifier.weight(1f))
                    FilledTonalButton(onClick = { state.destination = Destination.ACCOUNTS }) { Text(tr("ログイン")) }
                }
            }
        }
    }
}

@Composable
fun PlayButton(state: AppState, inst: Instance, large: Boolean) {
    val isRunning = state.running.containsKey(inst.id)
    val busy = state.progress.containsKey(inst.id)
    // Without a client ID nobody can sign in, so the main action becomes "install".
    val installMode = !state.loginAvailable && !isRunning
    val installed = inst.installedVersionId != null
    val icon = when { isRunning -> Icons.Filled.Stop; installMode -> Icons.Outlined.Download; else -> Icons.Filled.PlayArrow }
    val label = when {
        isRunning -> tr("終了")
        busy -> if (large) tr("準備中…") else tr("準備中")
        installMode -> if (installed) tr("インストール済み") else tr("インストール")
        else -> tr("プレイ")
    }
    val onClick: () -> Unit = { if (isRunning) state.kill(inst) else if (installMode) state.installOnly(inst) else state.play(inst) }
    val enabled = !busy && !(installMode && installed)
    if (large) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.height(64.dp),
            contentPadding = ButtonDefaults.contentPaddingFor(64.dp),
        ) {
            Icon(icon, null, Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Text(label, style = MaterialTheme.typography.titleLarge)
        }
    } else {
        FilledTonalButton(onClick = onClick, enabled = enabled, shapes = ButtonDefaults.shapes()) {
            Icon(icon, null)
            Spacer(Modifier.width(6.dp))
            Text(label)
        }
    }
}

/** Shown while sign-in is unavailable: explains what works and offers the two ways to enable sign-in. */
@Composable
fun LoginUnavailableCard(state: AppState) {
    var consent by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("ゲームの起動は現在使えません"), style = MaterialTheme.typography.titleMedium)
            Text(tr("Microsoft ログインには、Mojang に承認された Azure アプリのクライアント ID が必要です。クライアント ID を設定するとプレイできるようになります。"),
                style = MaterialTheme.typography.bodyMedium)
            Text(tr("今使える機能: インスタンスの作成、Mod・Modpack の導入と更新、他のランチャーからの引き継ぎ、ゲームのインストール"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { state.destination = Destination.SETTINGS }) { Text(tr("クライアント ID を設定")) }
                androidx.compose.material3.OutlinedButton(onClick = { consent = true }) { Text(tr("互換ログインを使う")) }
            }
        }
    }
    if (consent) CompatLoginConsentDialog(onAccept = { state.setCompatLogin(true); consent = false }, onDismiss = { consent = false })
}

@Composable
fun CompatLoginConsentDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("互換ログインについて")) },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("互換ログインは、Minecraft for Nintendo Switch のクライアント ID を使ってログインします。いくつかの有名なランチャーも使っている方法ですが、Microsoft がサードパーティのランチャー向けに許可したものではありません。"))
                Text(tr("・サインイン画面やメールに「Minecraft for Nintendo Switch」と表示されます"))
                Text(tr("・Microsoft が仕様を変えると、予告なく使えなくなることがあります"))
                Text(tr("・Microsoft のサービス規約に反する可能性があり、自己責任での利用になります"))
                Text(tr("・ゲームの所有確認は通常どおり行います。ログイン情報はこのパソコンの中だけに保存します"))
                Text(tr("Azure アプリのクライアント ID を設定すると、そちらが優先されます。設定画面からいつでも無効にできます。"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onAccept) { Text(tr("理解して使う")) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(tr("キャンセル")) } },
    )
}
