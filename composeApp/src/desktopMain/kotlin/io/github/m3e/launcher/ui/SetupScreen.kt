package io.github.m3e.launcher.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.core.SelfInstall
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.core.Updater
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.ui.theme.LauncherTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val SetupSeed = Color(0xFF6750A4)

private sealed interface Step {
    data object Options : Step
    data object Working : Step
    data object Done : Step
    data class Failed(val message: String) : Step
}

/** The M3E setup wizard, shown when the launcher is started with --setup (by the Windows setup .exe). */
@Composable
@Suppress("CyclomaticComplexMethod")
fun SetupScreen(onExit: () -> Unit, migrate: Boolean = false, onLater: () -> Unit = onExit) = LauncherTheme(seed = SetupSeed) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Options) }
    var dir by remember { mutableStateOf((if (migrate) SelfInstall.defaultDir() else SelfInstall.installedDir() ?: SelfInstall.defaultDir()).path) }
    var desktop by remember { mutableStateOf(true) }
    var startMenu by remember { mutableStateOf(true) }
    var launchAfter by remember { mutableStateOf(true) }
    var progress by remember { mutableFloatStateOf(0f) }
    val upgrading = remember { !migrate && SelfInstall.installedDir() != null }

    SetupFrame(icon = Icons.Default.SportsEsports, title = "M3E Launcher", subtitle = tr("セットアップ") + " · " + Updater.currentVersion) {
        AnimatedContent(step, label = "setup") { s ->
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (s) {
                    Step.Options -> {
                        if (migrate) Text(tr("インストール方式を新しい形式に移行します。データはそのまま残ります。"))
                        else Text(if (upgrading) tr("インストール済みの M3E Launcher を新しいバージョンに更新します。") else tr("M3E Launcher をこのパソコンにインストールします。管理者権限は不要です。"))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(dir, { dir = it }, label = { Text(tr("インストール先")) }, singleLine = true, modifier = Modifier.weight(1f))
                            FilledTonalButton(onClick = { pickDirectory(tr("インストール先")) ?.let { dir = File(it, SelfInstall.APP_NAME).path } }) {
                                Icon(Icons.Default.Folder, null); Spacer(Modifier.width(6.dp)); Text(tr("参照"))
                            }
                        }
                        CheckRow(tr("デスクトップにショートカットを作成"), desktop) { desktop = it }
                        CheckRow(tr("スタートメニューに追加"), startMenu) { startMenu = it }
                        CheckRow(tr("完了後に起動する"), launchAfter) { launchAfter = it }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = onLater) { Text(if (migrate) tr("あとで") else tr("キャンセル")) }
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = {
                                step = Step.Working
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        runCatching { SelfInstall.install(SelfInstall.Options(File(dir), desktop, startMenu)) { d, t -> progress = d.toFloat() / t } }
                                    }
                                    step = r.fold({ Step.Done }, { Step.Failed(it.message ?: it.toString()) })
                                }
                            }, enabled = dir.isNotBlank()) { Text(if (migrate) tr("移行する") else if (upgrading) tr("更新") else tr("インストール")) }
                        }
                    }
                    Step.Working -> {
                        Text(tr("インストール中…"), style = MaterialTheme.typography.titleMedium)
                        LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                    }
                    Step.Done -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                            Text(tr("インストールが完了しました"), style = MaterialTheme.typography.titleLarge)
                        }
                        Text(tr("今後のアップデートは、変更されたファイルだけを自動で入れ替えます。"))
                        if (migrate && io.github.m3e.launcher.core.Platform.os == io.github.m3e.launcher.core.Os.WINDOWS) Text(tr("「完了」を押すと古いバージョンを自動で削除し、新しいほうを起動します。"))
                        if (migrate && io.github.m3e.launcher.core.Platform.os == io.github.m3e.launcher.core.Os.LINUX) Text(tr("古い .deb 版は不要です。sudo apt remove m3e-launcher で削除できます。"))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Button(onClick = {
                                if (migrate) io.github.m3e.launcher.core.Migration.finish(File(dir))
                                else if (launchAfter) SelfInstall.launch(File(dir))
                                onExit()
                            }) { Text(tr("完了")) }
                        }
                    }
                    is Step.Failed -> {
                        Text(tr("インストールに失敗しました"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.error)
                        Text(s.message)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = onLater) { Text(tr("閉じる")) }
                            Button(onClick = { step = Step.Options }) { Text(tr("戻る")) }
                        }
                    }
                }
            }
        }
    }
}

/** Shown for --uninstall (Windows "Installed apps" → Uninstall). */
@Composable
fun UninstallScreen(onExit: () -> Unit) = LauncherTheme(seed = SetupSeed) {
    var deleteData by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SetupFrame(icon = Icons.Default.DeleteForever, title = tr("M3E Launcher のアンインストール"), subtitle = Updater.currentVersion) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(tr("M3E Launcher をこのパソコンから削除します。"))
            CheckRow(tr("インスタンス・ワールド・設定などのデータも削除する"), deleteData) { deleteData = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (working) ContainedLoadingIndicator(Modifier.size(40.dp))
                TextButton(onClick = onExit, enabled = !working) { Text(tr("キャンセル")) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    working = true
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { SelfInstall.uninstall(deleteData, Storage.defaultRoot()) } }
                        onExit()
                    }
                }, enabled = !working, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(tr("アンインストール")) }
            }
        }
    }
}

@Composable
private fun SetupFrame(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, content: @Composable () -> Unit) {
    // Scrolls when the window is small or Windows display scaling is large, so the buttons are always reachable
    val scroll = androidx.compose.foundation.rememberScrollState()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
      Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.VerticalScrollbar(
            androidx.compose.foundation.rememberScrollbarAdapter(scroll),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        )
        Column(Modifier.verticalScroll(scroll).padding(horizontal = 28.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(64.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                }
                Column {
                    Text(title, style = MaterialTheme.typography.headlineMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.padding(20.dp)) { content() }
            }
        }
      }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange); Text(label)
    }
}
