package io.github.m3e.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.DataController
import io.github.m3e.launcher.core.FullBackup
import io.github.m3e.launcher.core.StorageCleaner
import io.github.m3e.launcher.i18n.tr
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

/** Settings: full backup, restore and storage clean-up. */
@Composable
fun DataSection(state: AppState) {
    var worldBackups by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf<Pair<File, FullBackup.Info>?>(null) }
    var cleaning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val busy = state.progress.containsKey(DataController.KEY)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("バックアップと引っ越し"), style = MaterialTheme.typography.titleMedium)
        Text(tr("全インスタンスと設定を 1 つのファイルにまとめ、別のパソコンでも復元できます。ログイン情報と API キーは入りません。"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CheckLine(tr("ワールドの過去のバックアップも含める"), worldBackups) { worldBackups = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(enabled = !busy, onClick = {
                saveFile(tr("バックアップの保存先"), "m3e-backup-${SimpleDateFormat("yyyyMMdd").format(Date())}.zip")?.let { state.data.createBackup(it, worldBackups) }
            }) { Text(tr("バックアップを作成")) }
            OutlinedButton(enabled = !busy, onClick = {
                val f = pickFile(tr("バックアップを選択"), listOf("zip")) ?: return@OutlinedButton
                scope.launch { runCatching { state.data.backupInfo(f) }.onSuccess { restoring = f to it }.onFailure { state.notify(it.message ?: it.toString()) } }
            }) { Text(tr("バックアップから復元")) }
        }
        ProgressPanel(state.progress[DataController.KEY])
        Text(tr("容量の整理"), style = MaterialTheme.typography.titleMedium)
        Text(tr("どのインスタンスも使っていないバージョン、Java、一時ファイルを探して削除します。ワールドや Mod は対象外です。"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { state.data.scanStorage(); cleaning = true }) { Text(tr("使っていないファイルを探す")) }
    }
    restoring?.let { (file, info) -> RestoreDialog(info, onDismiss = { restoring = null }) { withSettings -> state.data.restoreBackup(file, withSettings) } }
    if (cleaning) CleanDialog(state) { cleaning = false }
}

@Composable
private fun CheckLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Checkbox(checked, onChange); Text(label)
}

@Composable
private fun RestoreDialog(info: FullBackup.Info, onDismiss: () -> Unit, onRestore: (Boolean) -> Unit) {
    var withSettings by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("バックアップから復元")) },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("作成日時: {0}", SimpleDateFormat("yyyy/MM/dd HH:mm").format(Date(info.createdAt))))
                Text(tr("インスタンス {0} 件: {1}", info.instances.size, info.instances.joinToString(", ")), maxLines = 6)
                Text(tr("今あるインスタンスは上書きせず、別のインスタンスとして追加します。"), style = MaterialTheme.typography.bodySmall)
                CheckLine(tr("設定も復元する"), withSettings) { withSettings = it }
            }
        },
        confirmButton = { Button({ onRestore(withSettings); onDismiss() }) { Text(tr("復元")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("キャンセル")) } },
    )
}

@Composable
private fun CleanDialog(state: AppState, onDismiss: () -> Unit) {
    val found = state.data.cleanable
    val busy = state.progress["scan"]
    val chosen = remember(found) { mutableStateListOf<StorageCleaner.Item>().apply { addAll(found.orEmpty()) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("容量の整理")) },
        text = {
            Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProgressPanel(busy)
                if (busy == null && found != null) {
                    Text(if (found.isEmpty()) tr("使っていないファイルはありません") else tr("必要になったら自動でダウンロードし直します。"))
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(found, key = { it.dir.path }) { i ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(i in chosen, { on -> if (on) chosen += i else chosen -= i })
                                Column(Modifier.weight(1f)) {
                                    Text(i.dir.name)
                                    Text(kindLabel(i.kind), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(formatBytes(i.bytes), Modifier.padding(end = 12.dp), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (busy == null && !found.isNullOrEmpty()) Button({ state.data.clean(chosen.toList()) }, enabled = chosen.isNotEmpty()) { Text(tr("{0} を削除", formatBytes(chosen.sumOf { it.bytes }))) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("閉じる")) } },
    )
}

private fun kindLabel(k: StorageCleaner.Kind) = when (k) {
    StorageCleaner.Kind.VERSION -> tr("ゲームのバージョン")
    StorageCleaner.Kind.JAVA -> "Java"
    StorageCleaner.Kind.CACHE -> tr("一時ファイル")
}
