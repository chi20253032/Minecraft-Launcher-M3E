package io.github.m3e.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.core.CrashFix
import io.github.m3e.launcher.core.Diagnosis
import io.github.m3e.launcher.core.ModTrial
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Instance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shown after a crash, or before the start when mods are missing. */
@Composable
fun CrashDialog(state: AppState, inst: Instance, found: List<Diagnosis>) {
    val plan = remember(found) { state.trouble.plan(inst, found) }
    val modded = remember(found) { state.trouble.hasMods(inst) }
    var search by remember { mutableStateOf(false) }
    var safe by remember { mutableStateOf(false) }
    val close = { state.crashDialog = null }
    AlertDialog(
        onDismissRequest = close,
        icon = { Icon(Icons.Rounded.BugReport, null) },
        title = { Text(if (state.precheckTitle) tr("「{0}」に足りない Mod があります", inst.name) else tr("「{0}」がクラッシュしました", inst.name)) },
        text = {
            Column(Modifier.width(560.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (plan.isNotEmpty()) RepairCard(plan) { state.trouble.repair(inst, plan) }
                found.forEach { d ->
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(d.title, style = MaterialTheme.typography.titleMedium)
                            if (d.detail.isNotBlank()) Text(d.detail, style = MaterialTheme.typography.bodySmall)
                            d.fix?.let { fix -> FilledTonalButton({ state.applyFix(inst, fix) }) { Text(fixLabel(fix)) } }
                        }
                    }
                }
                if (modded && !state.precheckTitle) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ search = true }) { Text(tr("原因の Mod を探す")) }
                    OutlinedButton({ safe = true }) { Text(tr("セーフモードで起動")) }
                }
            }
        },
        confirmButton = { TextButton(close) { Text(tr("閉じる")) } },
    )
    if (search) SearchIntroDialog(onStart = { state.trouble.startSearch(inst) }) { search = false }
    if (safe) SafeModeDialog(onStart = { close(); state.trouble.safeMode(inst) }) { safe = false }
}

@Composable
private fun RepairCard(plan: List<CrashFix>, onRepair: () -> Unit) {
    androidx.compose.material3.Card(Modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("まとめて直して、もう一度起動します"), style = MaterialTheme.typography.titleMedium)
            plan.forEachIndexed { i, f -> Text("${i + 1}. ${fixLabel(f)}", style = MaterialTheme.typography.bodyMedium) }
            Button(onRepair) { Icon(Icons.Outlined.HealthAndSafety, null); Text(tr("ワンクリックで修理"), Modifier.padding(start = 8.dp)) }
        }
    }
}

fun fixLabel(f: CrashFix) = when (f) {
    is CrashFix.InstallMod -> tr("「{0}」を追加", f.modId)
    CrashFix.MoreMemory -> tr("メモリを増やす")
    CrashFix.UseRecommendedJava -> tr("Java を自動に戻す")
    CrashFix.OpenModsFolder -> tr("mods フォルダを開く")
    CrashFix.Repair -> tr("ファイルを修復")
    CrashFix.RollbackMods -> tr("Mod を前のスナップショットに戻す")
    CrashFix.LaunchAnyway -> tr("このまま起動")
}

/** Asked before a start without mods. */
@Composable
fun SafeModeDialog(onStart: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Icon(Icons.Outlined.HealthAndSafety, null) },
    title = { Text(tr("セーフモードで起動")) },
    text = {
        Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("今回だけ、すべての Mod を無効にして起動します。ゲームを閉じると元に戻ります。設定は変わりません。"))
            WorldWarning()
        }
    },
    confirmButton = { Button({ onStart(); onDismiss() }) { Text(tr("起動")) } },
    dismissButton = { TextButton(onDismiss) { Text(tr("キャンセル")) } },
)

/** Asked before the search for the mod at fault. */
@Composable
fun SearchIntroDialog(onStart: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Icon(Icons.Outlined.TravelExplore, null) },
    title = { Text(tr("原因の Mod を探す")) },
    text = {
        Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Mod を半分ずつ有効にしてゲームを何度か起動し、原因の Mod を絞り込みます。100 個でも 8 回ほどです。"))
            WorldWarning()
        }
    },
    confirmButton = { Button({ onStart(); onDismiss() }) { Text(tr("始める")) } },
    dismissButton = { TextButton(onDismiss) { Text(tr("キャンセル")) } },
)

@Composable
private fun WorldWarning() = Text(
    tr("確認には新しいワールドを使ってください。Mod のブロックは消えることがあります。先に全ワールドをバックアップします。"),
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** The search for the mod at fault. Closing the dialog keeps the search; the instance page shows how to go on. */
@Composable
fun ModSearchDialog(state: AppState) {
    val inst = state.instance(state.trouble.openSearch) ?: return
    val trial = state.trouble.searches[inst.id]
    val running = state.running.containsKey(inst.id)
    val busy = state.progress[inst.id] ?: state.progress["mods:${inst.id}"]
    val close = { state.trouble.openSearch = null }
    AlertDialog(
        onDismissRequest = close,
        icon = { Icon(Icons.Outlined.TravelExplore, null) },
        title = { Text(tr("原因の Mod を探す")) },
        text = {
            Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    trial == null -> if (busy == null) Text(tr("探せませんでした。もう一度やり直してください。"))
                    trial.result != null -> SearchResult(state, inst, trial)
                    else -> SearchRound(state, inst, trial, running, busy != null)
                }
                ProgressPanel(busy)
            }
        },
        confirmButton = {
            if (trial != null && busy == null) TextButton({ state.trouble.endSearch(inst) }) { Text(if (trial.result == null) tr("中止して元に戻す") else tr("すべての Mod を元に戻す")) }
        },
        dismissButton = { TextButton(close) { Text(tr("閉じる")) } },
    )
}

@Composable
private fun ColumnScope.SearchRound(state: AppState, inst: Instance, t: ModTrial, running: Boolean, busy: Boolean) {
    Text(if (t.round == 1) tr("まず Mod なしで起動して、Mod が原因かどうかを確かめます。") else tr("候補 {0} 件のうち {1} 件を有効にして試しています。", t.suspects.size, t.testing.size))
    LinearWavyProgressIndicator(progress = { (t.round - 1f) / (t.round - 1 + t.roundsLeft).coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
    Text(tr("{0} 回目 · 残り最大 {1} 回", t.round, t.roundsLeft), style = MaterialTheme.typography.labelLarge)
    Text(if (running) tr("ゲームで問題が起きるか確かめて、答えてください。クラッシュした場合は自動で次へ進みます。") else tr("ゲームを閉じました。問題は起きましたか？"))
    WorldWarning()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ state.trouble.answer(inst, problem = true) }, enabled = !busy) { Text(tr("問題が起きた")) }
        FilledTonalButton({ state.trouble.answer(inst, problem = false) }, enabled = !busy) { Text(tr("起きなかった")) }
        if (!running) OutlinedButton({ state.trouble.launchRound(inst) }, enabled = !busy) { Text(tr("もう一度起動")) }
    }
}

@Composable
private fun SearchResult(state: AppState, inst: Instance, t: ModTrial) {
    val culprit = t.culprit
    if (culprit == null) {
        Text(tr("Mod なしでも問題が起きました"), style = MaterialTheme.typography.titleLarge)
        Text(tr("原因は Mod ではなさそうです。ファイルの修復、Java やメモリの設定、グラフィックドライバーを確認してください。"))
        FilledTonalButton({ state.trouble.endSearch(inst); state.repair(inst) }) { Text(tr("ファイルを修復")) }
        return
    }
    val title = remember(culprit) { state.mods.index(inst)["mods/$culprit"]?.title }
    val dependents by produceState<List<String>?>(null, culprit) { value = withContext(Dispatchers.IO) { state.trouble.dependentsOf(inst, culprit) } }
    Text(tr("原因の Mod が見つかりました"), style = MaterialTheme.typography.titleMedium)
    Text(title ?: culprit, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
    if (title != null) Text(culprit, style = MaterialTheme.typography.bodySmall)
    Text(tr("ほかの Mod との組み合わせで起きている場合もあります。更新版があるか確認するのもおすすめです。"), style = MaterialTheme.typography.bodySmall)
    val also = dependents ?: return
    if (also.isNotEmpty()) Text(tr("この Mod が必要なため、一緒に無効にします: {0}", also.joinToString(", ")), style = MaterialTheme.typography.bodySmall)
    Button({ state.trouble.endSearch(inst, without = also + culprit) }) { Text(tr("この Mod を無効にして終了")) }
}
