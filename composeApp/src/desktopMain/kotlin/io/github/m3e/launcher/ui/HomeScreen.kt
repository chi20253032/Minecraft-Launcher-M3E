package io.github.m3e.launcher.ui

import io.github.m3e.launcher.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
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
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text(if (account != null) tr("おかえりなさい、{0}", account.name) else tr("ようこそ"), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)

        state.appUpdate?.let { u ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), shape = MaterialTheme.shapes.large) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("新しいバージョン {0} があります", u.version), style = MaterialTheme.typography.titleMedium)
                        if (u.notes.isNotBlank()) Text(u.notes.lines().take(3).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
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
        if (account == null) {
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
    if (large) {
        Button(
            onClick = { if (isRunning) state.kill(inst) else state.play(inst) },
            enabled = !busy,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.height(64.dp),
            contentPadding = ButtonDefaults.contentPaddingFor(64.dp),
        ) {
            Icon(if (isRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Text(if (isRunning) tr("終了") else if (busy) tr("準備中…") else tr("プレイ"), style = MaterialTheme.typography.titleLarge)
        }
    } else {
        FilledTonalButton(
            onClick = { if (isRunning) state.kill(inst) else state.play(inst) },
            enabled = !busy,
            shapes = ButtonDefaults.shapes(),
        ) {
            Icon(if (isRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow, null)
            Spacer(Modifier.width(6.dp))
            Text(if (isRunning) tr("終了") else if (busy) tr("準備中") else tr("プレイ"))
        }
    }
}

