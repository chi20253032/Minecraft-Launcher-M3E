package io.github.m3e.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.core.Migration
import io.github.m3e.launcher.core.SelfInstall
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.ui.theme.LauncherTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The only screen of an old-format copy (MSI / dmg / deb): nothing else of the launcher is usable until it has
 * moved to the new format. The action button sits in a bar pinned to the bottom, outside the scrolling text,
 * so it stays visible at any window size or display scaling.
 */
@Composable
fun MigrationScreen(
    onExit: () -> Unit,
    install: (File, (Float) -> Unit) -> File = { dir, p -> SelfInstall.install(SelfInstall.Options(dir)) { d, t -> p(d.toFloat() / t) } },
    finish: (File) -> Unit = Migration::finish,
) = LauncherTheme(seed = Color(0xFF6750A4)) {
    val scope = rememberCoroutineScope()
    var dir by remember { mutableStateOf(SelfInstall.targetFor(SelfInstall.defaultDir())) }
    var working by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 640.dp).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(if (done) Icons.Default.CheckCircle else Icons.Default.SystemUpdateAlt, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        if (done) tr("移行が完了しました") else tr("新しいバージョンへの移行が必要です"),
                        style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
                    )
                    Text(
                        tr("旧形式 (MSI など) のため、移行するまでほかの機能は使えません。データは引き継がれます。"),
                        textAlign = TextAlign.Center,
                    )
                    Text(tr("移行先: {0}", dir.path), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (working) LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    error?.let { Text(tr("移行に失敗しました") + ": " + it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                    Button(
                        onClick = {
                            if (done) { finish(dir); onExit(); return@Button }
                            working = true; error = null
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { runCatching { install(dir) { progress = it } } }
                                working = false
                                r.onSuccess { dir = it; done = true }.onFailure { error = it.message ?: it.toString() }
                            }
                        },
                        enabled = !working,
                        modifier = Modifier.testTag("migrate"),
                    ) { Text(if (done) tr("新しいバージョンを起動") else tr("移行する"), style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
    }
}
