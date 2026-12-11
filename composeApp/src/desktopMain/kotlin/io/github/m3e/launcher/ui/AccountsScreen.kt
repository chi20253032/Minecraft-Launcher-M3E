package io.github.m3e.launcher.ui

import io.github.m3e.launcher.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Login
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.Destination
import io.github.m3e.launcher.core.Platform

@Composable
fun AccountsScreen(state: AppState) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle(tr("アカウント"), tr("Microsoft アカウントで公式にログインします")) {
            Button(onClick = state::startLogin, enabled = state.loginAvailable && state.deviceCode == null && !state.progress.containsKey("login"), shapes = ButtonDefaults.shapes()) {
                Icon(Icons.Outlined.Login, null); Spacer(Modifier.width(8.dp)); Text(tr("Microsoft でログイン"))
            }
        }
        if (!state.loginAvailable) LoginUnavailableCard(state)
        state.accounts.forEach { a ->
            val selected = state.selectedAccount?.uuid == a.uuid
            Card(
                onClick = { state.selectAccount(a) }, shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected, { state.selectAccount(a) })
                    SkinFace(state.http, a.skinUrl, a.name, 56.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.name, style = MaterialTheme.typography.titleLarge)
                        Text(a.uuid, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (selected) Icon(Icons.Outlined.CheckCircle, tr("選択中"), tint = MaterialTheme.colorScheme.primary)
                    IconButton(onClick = { state.removeAccount(a) }) { Icon(Icons.Outlined.Delete, tr("ログアウト")) }
                }
            }
        }
        if (state.accounts.isEmpty() && state.loginAvailable) Text(tr("ログインしているアカウントはありません"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.selectedAccount?.let { SkinSection(state, it) }
    }

    state.deviceCode?.let { code ->
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = {},
            title = { Text(tr("Microsoft でサインイン")) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(tr("ブラウザで {0} を開き、次のコードを入力してください。", code.verificationUri))
                    if (state.preferredAuthMethod == io.github.m3e.launcher.api.AuthMethod.COMPAT)
                        Text(tr("互換ログインのため、サインイン画面には「Minecraft for Nintendo Switch」と表示されます。"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer {
                        Text(code.userCode, fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 6.sp,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { clipboard.setText(AnnotatedString(code.userCode)) }) {
                            Icon(Icons.Outlined.ContentCopy, null); Spacer(Modifier.width(6.dp)); Text(tr("コピー"))
                        }
                        Button(onClick = { clipboard.setText(AnnotatedString(code.userCode)); Platform.openInBrowser(code.verificationUri) }) { Text(tr("コピーしてブラウザを開く")) }
                    }
                    ContainedLoadingIndicator(Modifier.size(64.dp))
                    Text(tr("サインインの完了を待っています…"), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = state::cancelLogin) { Text(tr("キャンセル")) } },
        )
    }
}

@Composable
private fun SkinSection(state: AppState, a: io.github.m3e.launcher.model.Account) {
    androidx.compose.runtime.LaunchedEffect(a.uuid) { if (state.profiles.byAccount[a.uuid] == null) state.profiles.loadProfile(a) }
    val profile = state.profiles.byAccount[a.uuid]
    val skin = rememberRemoteImage(state.http, profile?.activeSkin?.url ?: a.skinUrl)
    val cape = rememberRemoteImage(state.http, profile?.activeCape?.url)
    val slimNow = profile?.activeSkin?.variant.equals("SLIM", ignoreCase = true)
    var slim by androidx.compose.runtime.remember(slimNow) { androidx.compose.runtime.mutableStateOf(slimNow) }
    Text(tr("スキンとマント"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp))
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { SkinPreview(skin, cape, slimNow, back = false); Text(tr("前"), style = MaterialTheme.typography.labelSmall) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { SkinPreview(skin, cape, slimNow, back = true); Text(tr("後ろ"), style = MaterialTheme.typography.labelSmall) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("腕の太さ"), style = MaterialTheme.typography.labelLarge)
                ConnectedChoice(listOf(false, true), slim, { if (it) tr("細い (Alex)") else tr("標準 (Steve)") }, { slim = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { pickFile(tr("スキン画像 (64×64 PNG) を選択"), listOf("png"))?.let { state.profiles.uploadSkin(a, it, slim) } }) { Text(tr("スキンをアップロード")) }
                    TextButton(onClick = { state.profiles.resetSkin(a) }) { Text(tr("初期スキンに戻す")) }
                }
                ProgressPanel(state.progress["profile"])
                Text(tr("マント"), style = MaterialTheme.typography.labelLarge)
                val capes = profile?.capes.orEmpty()
                if (capes.isEmpty()) Text(tr("持っているマントはありません"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(profile?.activeCape == null, { state.profiles.setCape(a, null) }, label = { Text(tr("なし")) })
                    capes.forEach { c -> androidx.compose.material3.FilterChip(c.state == "ACTIVE", { state.profiles.setCape(a, c.id) }, label = { Text(c.alias.ifBlank { c.id.take(8) }) }) }
                }
                Text(tr("プレビューは平面表示です。変更はゲームとサーバーに数分で反映されます。"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
