package io.github.m3e.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.core.InstanceTools.Companion.formatPlayTime
import io.github.m3e.launcher.core.PlayLog
import io.github.m3e.launcher.core.PlaySession
import io.github.m3e.launcher.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

private val barShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
private const val MAX_INSTANCES = 12

/** Play time by day and by instance. */
@Composable
fun RecordsScreen(state: AppState) {
    var days by remember { mutableIntStateOf(14) }
    val sessions by produceState<List<PlaySession>?>(null, state.data.playLogVersion) { value = withContext(Dispatchers.IO) { state.data.sessions() } }
    val list = sessions ?: return
    val today = LocalDate.now()
    val perDay = remember(list, days, today) { PlayLog.perDay(list, today, days) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        ScreenTitle(tr("プレイ記録"), tr("記録はこのパソコンの中だけに保存されます"))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat(tr("今日"), formatPlayTime(perDay.last().second))
            Stat(tr("直近 7 日"), formatPlayTime(perDay.takeLast(7).sumOf { it.second }))
            Stat(tr("連続プレイ"), tr("{0} 日", remember(list, today) { PlayLog.streak(list, today) }))
            Stat(tr("合計"), formatPlayTime(state.instances.sumOf { it.playTimeMs }))
        }
        Panel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr("日ごとのプレイ時間"), style = MaterialTheme.typography.titleLarge)
                ConnectedChoice(listOf(7, 14, 30), days, { tr("{0} 日", it) }, { days = it })
            }
            if (list.isEmpty()) Text(tr("日ごとの記録は、このバージョンで遊んだ分から付きます。"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            DayChart(perDay)
        }
        val top = state.instances.filter { it.playTimeMs > 0 }.sortedByDescending { it.playTimeMs }
        if (top.isNotEmpty()) Panel {
            Text(tr("インスタンスごとの合計"), style = MaterialTheme.typography.titleLarge)
            val max = top.first().playTimeMs
            top.take(MAX_INSTANCES).forEach { InstanceBar(it.name, it.playTimeMs, max) }
            if (top.size > MAX_INSTANCES) InstanceBar(tr("その他 {0} 件", top.size - MAX_INSTANCES), top.drop(MAX_INSTANCES).sumOf { it.playTimeMs }, max)
        }
    }
}

@Composable
private fun panelColors() = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)

@Composable
private fun Panel(content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = panelColors()) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

@Composable
private fun RowScope.Stat(label: String, value: String) = Card(Modifier.weight(1f), shape = MaterialTheme.shapes.large, colors = panelColors()) {
    Column(Modifier.padding(20.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.headlineMedium, maxLines = 1)
    }
}

/** One bar per day. The line above names the hovered day, or the best day when none is hovered. */
@Composable
private fun DayChart(days: List<Pair<LocalDate, Long>>) {
    var hovered by remember(days.size) { mutableStateOf<Int?>(null) }
    val best = days.indices.maxBy { days[it].second }
    val max = days[best].second.coerceAtLeast(1)
    val shown = hovered ?: best
    Text(
        if (hovered == null) tr("いちばん遊んだ日: {0}", "${label(days[shown].first)} · ${formatPlayTime(days[shown].second)}")
        else "${label(days[shown].first)} · ${formatPlayTime(days[shown].second)}",
        style = MaterialTheme.typography.labelLarge,
    )
    Column {
    Row(Modifier.fillMaxWidth().height(180.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        days.forEachIndexed { i, (day, ms) ->
            val source = remember { MutableInteractionSource() }
            val over by source.collectIsHoveredAsState()
            androidx.compose.runtime.LaunchedEffect(over) { if (over) hovered = i else if (hovered == i) hovered = null }
            Box(
                Modifier.weight(1f).fillMaxHeight().hoverable(source).semantics { contentDescription = "${label(day)} ${formatPlayTime(ms)}" },
                contentAlignment = Alignment.BottomCenter,
            ) {
                val color = MaterialTheme.colorScheme.primary
                val fill = if (hovered == null || hovered == i) color else color.copy(alpha = 0.5f)
                if (ms > 0) Box(Modifier.fillMaxWidth(BAR_WIDTH).fillMaxHeight((ms.toFloat() / max).coerceAtLeast(0.02f)).background(fill, barShape))
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
    }
    val step = if (days.size > 14) 5 else if (days.size > 7) 2 else 1
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        days.forEachIndexed { i, (day, _) ->
            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                if ((days.lastIndex - i) % step == 0) Text(label(day), Modifier.wrapContentWidth(unbounded = true),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
            }
        }
    }
}

private const val BAR_WIDTH = 0.7f
private fun label(d: LocalDate) = "${d.monthValue}/${d.dayOfMonth}"

@Composable
private fun InstanceBar(name: String, ms: Long, max: Long) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(name, Modifier.width(200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Box(Modifier.weight(1f)) {
        Box(Modifier.fillMaxWidth((ms.toFloat() / max).coerceIn(0.005f, 1f)).height(16.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
    }
    Text(formatPlayTime(ms), Modifier.width(88.dp), style = MaterialTheme.typography.labelLarge)
}
