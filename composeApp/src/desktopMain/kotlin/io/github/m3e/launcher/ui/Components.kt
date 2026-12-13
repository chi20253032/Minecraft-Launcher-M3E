package io.github.m3e.launcher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.core.Progress
import io.github.m3e.launcher.model.LoaderType
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import java.util.concurrent.ConcurrentHashMap

private val shapesForAvatar = listOf(
    MaterialShapes.Sunny, MaterialShapes.Gem, MaterialShapes.Flower, MaterialShapes.Puffy,
    MaterialShapes.Pentagon, MaterialShapes.ClamShell, MaterialShapes.SoftBurst, MaterialShapes.Arch,
)

/** Expressive shape avatar (one of the M3E shape library shapes picked from the name). */
@Composable
fun ShapeAvatar(name: String, size: Dp = 56.dp, container: Color = MaterialTheme.colorScheme.primaryContainer, content: Color = MaterialTheme.colorScheme.onPrimaryContainer) {
    val polygon = shapesForAvatar[(name.hashCode() and 0x7fffffff) % shapesForAvatar.size]
    Box(Modifier.size(size).clip(polygon.toShape()).background(container), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = content, fontWeight = FontWeight.Bold)
    }
}

private val imageCache = ConcurrentHashMap<String, ImageBitmap>()

@Composable
fun rememberRemoteImage(http: HttpClient, url: String?): ImageBitmap? {
    val img by produceState<ImageBitmap?>(url?.let { imageCache[it] }, url) {
        if (url == null || value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = http.get(url).readRawBytes()
                org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap().also { imageCache[url] = it }
            }.getOrNull()
        }
    }
    return img
}

@Composable
fun RemoteIcon(http: HttpClient, url: String?, title: String, size: Dp = 56.dp) {
    val img = rememberRemoteImage(http, url)
    if (img == null) ShapeAvatar(title, size, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
    else Image(BitmapPainter(img), title, Modifier.size(size).clip(MaterialTheme.shapes.medium))
}

/** Player face cropped from the Minecraft skin texture (8x8 face + hat layer), pixel-perfect. */
@Composable
fun SkinFace(http: HttpClient, skinUrl: String?, name: String, size: Dp = 48.dp) {
    val img = rememberRemoteImage(http, skinUrl)
    if (img == null) { ShapeAvatar(name, size); return }
    Canvas(Modifier.size(size).clip(MaterialShapes.Square.toShape())) {
        val dst = IntSize(this.size.width.toInt(), this.size.height.toInt())
        drawImage(img, IntOffset(8, 8), IntSize(8, 8), dstSize = dst, filterQuality = FilterQuality.None)
        drawImage(img, IntOffset(40, 8), IntSize(8, 8), dstSize = dst, filterQuality = FilterQuality.None)
    }
}

@Composable
fun ProgressPanel(p: Progress?, modifier: Modifier = Modifier) {
    AnimatedVisibility(p != null, modifier) {
        val prog = p ?: return@AnimatedVisibility
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), shape = MaterialTheme.shapes.large) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                LoadingIndicator(Modifier.size(40.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(prog.stage, style = MaterialTheme.typography.titleSmall)
                    if (prog.total > 0) {
                        Spacer(Modifier.padding(top = 6.dp))
                        LinearWavyProgressIndicator(progress = { prog.fraction }, modifier = Modifier.fillMaxWidth())
                        Text("${prog.done} / ${prog.total}" + if (prog.bytes > 0) "  ·  ${formatBytes(prog.bytes)}" else "",
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

/** Connected toggle-button group (M3 Expressive "connected button group"). */
@Composable
fun <T> ConnectedChoice(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, o ->
            ToggleButton(
                checked = o == selected,
                onCheckedChange = { onSelect(o) },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                modifier = Modifier.semantics { role = Role.RadioButton },
            ) { Text(label(o), maxLines = 1) }
        }
    }
}

@Composable
fun <T> Dropdown(label: String, options: List<T>, selected: T?, text: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded, { if (enabled) expanded = it }, modifier) {
        OutlinedTextField(
            value = selected?.let(text) ?: "", onValueChange = {}, readOnly = true, enabled = enabled, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        androidx.compose.material3.DropdownMenu(expanded, { expanded = false }, Modifier.exposedDropdownSize()) {
            options.take(400).forEach { o ->
                DropdownMenuItem(text = { Text(text(o)) }, onClick = { onSelect(o); expanded = false })
            }
        }
    }
}

@Composable
fun LoaderBadge(loader: LoaderType, version: String?) {
    val c = when (loader) {
        LoaderType.VANILLA -> MaterialTheme.colorScheme.surfaceContainerHighest
        LoaderType.FABRIC, LoaderType.QUILT -> MaterialTheme.colorScheme.tertiaryContainer
        LoaderType.FORGE, LoaderType.NEOFORGE -> MaterialTheme.colorScheme.secondaryContainer
    }
    Box(Modifier.clip(MaterialTheme.shapes.small).background(c).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(loader.displayName + (version?.let { " $it" } ?: ""), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
}

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.1f MB".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1e6)
    n >= 1_000 -> "%.1fK".format(n / 1e3)
    else -> n.toString()
}

fun pickFile(title: String, extensions: List<String>): java.io.File? =
    io.github.m3e.launcher.core.NativeDialogs.open(title, extensions) ?: run {
        val d = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.LOAD)
        d.setFilenameFilter { _, name -> extensions.any { name.endsWith(it, ignoreCase = true) } }
        d.isVisible = true
        d.file?.let { java.io.File(d.directory, it) }
    }.takeIf { it != io.github.m3e.launcher.core.NativeDialogs.CANCELLED }

fun saveFile(title: String, suggested: String): java.io.File? =
    io.github.m3e.launcher.core.NativeDialogs.save(suggested) ?: run {
        val d = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.SAVE)
        d.file = suggested
        d.isVisible = true
        d.file?.let { java.io.File(d.directory, it) }
    }.takeIf { it != io.github.m3e.launcher.core.NativeDialogs.CANCELLED }

fun pickDirectory(title: String): java.io.File? =
    io.github.m3e.launcher.core.NativeDialogs.folder() ?: run {
        val chooser = javax.swing.JFileChooser().apply { dialogTitle = title; fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY }
        if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }.takeIf { it != io.github.m3e.launcher.core.NativeDialogs.CANCELLED }

/** Custom icon image of an instance, or its generated shape avatar. */
@Composable
fun InstanceIcon(inst: io.github.m3e.launcher.model.Instance, size: Dp = 56.dp, modifier: Modifier = Modifier, shared: Boolean = true) {
    val img = androidx.compose.runtime.remember(inst.iconPath) {
        inst.iconPath?.let { p -> runCatching { org.jetbrains.skia.Image.makeFromEncoded(java.io.File(p).readBytes()).toComposeImageBitmap() }.getOrNull() }
    }
    Box(if (shared) modifier.sharedInstance(inst.id) else modifier) {
        if (img != null) androidx.compose.foundation.Image(img, inst.name, Modifier.size(size).clip(MaterialTheme.shapes.large), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else ShapeAvatar(inst.name, size)
    }
}
