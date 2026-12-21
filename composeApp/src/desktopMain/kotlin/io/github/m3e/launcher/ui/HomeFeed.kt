package io.github.m3e.launcher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import io.github.m3e.launcher.core.InstanceTools
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.core.ServersDat
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Instance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

/** A world or server to jump into. [target] is a quick-play value ("world:…" or "server:…"). */
data class ContinueItem(val inst: Instance, val title: String, val target: String, val lastUsed: Long, val icon: File? = null)

data class HomeFeed(val places: List<ContinueItem>, val shots: List<File>)

private const val MAX_PLACES = 8
private const val MAX_SHOTS = 10
private const val SERVERS_PER_INSTANCE = 3
private const val THUMB_WIDTH = 480

/** Reads the newest worlds, the servers and the newest screenshots of all instances. */
fun loadHomeFeed(state: AppState): HomeFeed {
    val instances = state.instances.toList()
    val worlds = instances.filter { InstanceTools.versionAtLeast(it.mcVersion, 1, 20) } // older games cannot open a world directly
        .flatMap { inst -> state.tools.worlds(inst).map { w -> ContinueItem(inst, w.name, "world:${w.name}", File(w, "level.dat").lastModified(), File(w, "icon.png")) } }
    // The game does not note when a server was used last, so servers of recently played instances come after the worlds
    val servers = instances.filter { it.lastPlayed > 0 }.sortedByDescending { it.lastPlayed }.flatMap { inst ->
        runCatching { ServersDat.read(state.storage.gameDir(inst)) }.getOrDefault(emptyList()).take(SERVERS_PER_INSTANCE)
            .map { ContinueItem(inst, it.name.ifBlank { it.ip }, "server:${it.ip}", 0) }
    }.distinctBy { it.target }
    val places = worlds.sortedByDescending { it.lastUsed }.take(if (servers.isEmpty()) MAX_PLACES else MAX_PLACES - minOf(servers.size, SERVERS_PER_INSTANCE)) + servers
    val shots = instances.flatMap(state.tools::screenshots).sortedByDescending { it.lastModified() }.take(MAX_SHOTS)
    return HomeFeed(places.take(MAX_PLACES), shots)
}

@Composable
fun ContinueRow(state: AppState, items: List<ContinueItem>) {
    if (items.isEmpty() || !state.loginAvailable) return
    Text(tr("続きから"), style = MaterialTheme.typography.titleLarge)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items, key = { it.inst.id + it.target }) { p ->
            val busy = state.progress.containsKey(p.inst.id) || state.running.containsKey(p.inst.id)
            val start = { state.play(p.inst.copy(quickPlay = p.target)); Unit }
            ElevatedCard(onClick = start, enabled = !busy, modifier = Modifier.width(300.dp), shape = MaterialTheme.shapes.large) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val icon = rememberThumbnail(p.icon)
                    if (icon != null) Image(icon, null, Modifier.size(48.dp).clip(MaterialTheme.shapes.medium), contentScale = ContentScale.Crop)
                    else ShapeAvatar(p.title, 48.dp, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                    Column(Modifier.weight(1f)) {
                        Text(p.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (p.lastUsed > 0) SimpleDateFormat("yyyy/MM/dd HH:mm").format(Date(p.lastUsed)) else tr("サーバー"), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        Text(p.inst.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalIconButton(start, enabled = !busy) { Icon(Icons.Filled.PlayArrow, tr("プレイ")) }
                }
            }
        }
    }
}

@Composable
fun ScreenshotRow(shots: List<File>) {
    if (shots.isEmpty()) return
    Text(tr("最近のスクリーンショット"), style = MaterialTheme.typography.titleLarge)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(shots, key = { it.path }) { f ->
            Card(onClick = { Platform.openFile(f) }, shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)) {
                val size = Modifier.height(140.dp).aspectRatio(16f / 9f)
                val img = rememberThumbnail(f)
                if (img != null) Image(img, f.nameWithoutExtension, size, contentScale = ContentScale.Crop) else androidx.compose.foundation.layout.Box(size)
            }
        }
    }
}

/** Decodes an image off the UI thread and keeps only a small copy in memory. */
@Composable
private fun rememberThumbnail(f: File?): ImageBitmap? {
    val img by produceState<ImageBitmap?>(null, f) {
        value = if (f == null) null else withContext(Dispatchers.IO) { runCatching { f.takeIf { it.isFile }?.let(::thumbnail) }.getOrNull() }
    }
    return img
}

private fun thumbnail(f: File): ImageBitmap {
    val full = org.jetbrains.skia.Image.makeFromEncoded(f.readBytes())
    if (full.width <= THUMB_WIDTH) return full.toComposeImageBitmap()
    val height = full.height * THUMB_WIDTH / full.width
    val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(THUMB_WIDTH, height)
    surface.canvas.drawImageRect(full, org.jetbrains.skia.Rect.makeWH(full.width.toFloat(), full.height.toFloat()),
        org.jetbrains.skia.Rect.makeWH(THUMB_WIDTH.toFloat(), height.toFloat()), org.jetbrains.skia.SamplingMode.LINEAR, null, true)
    return surface.makeImageSnapshot().toComposeImageBitmap().also { surface.close(); full.close() }
}
