package io.github.m3e.launcher.ui

import io.github.m3e.launcher.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.core.Platform

private val seeds = listOf(0xFF3F7D3A, 0xFF6750A4, 0xFF006A6A, 0xFFB3261E, 0xFF8B5000, 0xFF1F5FAF, 0xFF7D5260, 0xFF5D5F5F)

@Composable
fun SettingsScreen(state: AppState) {
    val s = state.settings
    var memory by remember { mutableStateOf(s.defaultMemoryMb.toFloat()) }
    var compatConsent by remember { mutableStateOf(false) }
    Column(Modifier.width(640.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ScreenTitle(tr("設定"))

        Text(tr("外観"), style = MaterialTheme.typography.titleLarge)
        Text(tr("言語"), style = MaterialTheme.typography.labelLarge)
        ConnectedChoice(listOf<String?>(null) + io.github.m3e.launcher.i18n.I18n.supported.map { it.first }, s.language,
            { code -> if (code == null) tr("システム") else io.github.m3e.launcher.i18n.I18n.supported.first { it.first == code }.second },
            { v -> state.updateSettings { it.copy(language = v) } })
        Text(tr("テーマ"), style = MaterialTheme.typography.labelLarge)
        ConnectedChoice(listOf<Boolean?>(null, false, true), s.darkTheme, { when (it) { null -> tr("システム"); false -> tr("ライト"); true -> tr("ダーク") } },
            { v -> state.updateSettings { it.copy(darkTheme = v) } })
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            seeds.forEach { c ->
                val sel = s.seedColor == c
                Box(Modifier.size(if (sel) 44.dp else 36.dp).clip(CircleShape).background(Color(c.toInt()))
                    .border(if (sel) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    .clickable { state.updateSettings { it.copy(seedColor = c) } })
            }
        }

        Text(tr("ゲーム"), style = MaterialTheme.typography.titleLarge)
        Text(tr("既定のメモリ: {0} MB", memory.toInt()))
        Slider(memory, { memory = (it / 512).toInt() * 512f }, valueRange = 1024f..32768f,
            onValueChangeFinished = { state.updateSettings { it.copy(defaultMemoryMb = memory.toInt()) } })
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField(tr("ウィンドウ幅"), s.windowWidth) { v -> state.updateSettings { it.copy(windowWidth = v) } }
            NumberField(tr("ウィンドウ高さ"), s.windowHeight) { v -> state.updateSettings { it.copy(windowHeight = v) } }
            NumberField(tr("同時ダウンロード数"), s.maxConcurrentDownloads) { v -> state.updateSettings { it.copy(maxConcurrentDownloads = v.coerceIn(1, 64)) } }
        }

        Text(tr("API 設定"), style = MaterialTheme.typography.titleLarge)
        Text(tr("Microsoft ログインには、Azure に登録し Mojang に Minecraft API の利用を承認されたアプリのクライアント ID が必要です。"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(s.msaClientId, { v -> state.updateSettings { it.copy(msaClientId = v.trim()) } }, Modifier.fillMaxWidth(),
            label = { Text(tr("Azure アプリ (クライアント) ID")) }, singleLine = true)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            androidx.compose.material3.Switch(s.compatLoginAccepted, { v -> if (v) compatConsent = true else state.setCompatLogin(false) })
            Text(tr("互換ログイン (クライアント ID が未設定のときに使用)"), Modifier.padding(start = 12.dp))
        }
        if (compatConsent) CompatLoginConsentDialog(onAccept = { state.setCompatLogin(true); compatConsent = false }, onDismiss = { compatConsent = false })
        Text(tr("CurseForge の検索・ダウンロードには console.curseforge.com で発行した API キーが必要です。"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(s.curseForgeApiKey, { v -> state.updateSettings { it.copy(curseForgeApiKey = v.trim()) } }, Modifier.fillMaxWidth(),
            label = { Text(tr("CurseForge API キー")) }, singleLine = true, visualTransformation = PasswordVisualTransformation())

        Text(tr("アップデート"), style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(tr("現在のバージョン: {0}", io.github.m3e.launcher.core.Updater.currentVersion))
            OutlinedButton(onClick = { state.checkForAppUpdate(manual = true) }) { Text(tr("アップデートを確認")) }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            androidx.compose.material3.Switch(s.autoCheckUpdates, { v -> state.updateSettings { it.copy(autoCheckUpdates = v) } })
            Text(tr("起動時にアップデートを確認"), Modifier.padding(start = 12.dp))
        }

        Text(tr("データ"), style = MaterialTheme.typography.titleLarge)
        Text(tr("ログイン情報の保存先: {0}", state.storage.secrets.name), style = MaterialTheme.typography.bodySmall)
        Text(state.storage.root.path, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { Platform.openFolder(state.storage.root) }) { Text(tr("データフォルダを開く")) }
    }
}

@Composable
private fun NumberField(label: String, value: Int, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(text, { t -> text = t.filter(Char::isDigit); text.toIntOrNull()?.let(onChange) }, Modifier.width(180.dp),
        label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}
