package io.github.m3e.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.i18n.tr
import kotlin.math.cos
import kotlin.math.sin

/** A point or direction: x to the viewer's right, y down, z towards the viewer. One unit is one skin pixel. */
internal data class Vec(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y, z + o.z)
    operator fun times(f: Float) = Vec(x * f, y * f, z * f)
}

/** The view: turned by [yaw] around the vertical axis, then tilted by [pitch] (positive looks from above). */
internal class View(yaw: Float, val pitch: Float) {
    private val cy = cos(yaw); private val sy = sin(yaw); private val cp = cos(pitch); private val sp = sin(pitch)
    /** Result: x and y on screen, z is nearness to the viewer. */
    fun of(v: Vec): Vec {
        val x = v.x * cy + v.z * sy
        val z = -v.x * sy + v.z * cy
        return Vec(x, v.y * cp + z * sp, z * cp - v.y * sp)
    }
}

/** A box of the figure. [u],[v] is its place in the skin texture; [grow] makes the second layer slightly larger. */
@Suppress("LongParameterList")
internal class SkinBox(val min: Vec, val w: Int, val h: Int, val d: Int, val u: Int, val v: Int, val grow: Float = 0f, val mirror: Boolean = false)

/** One side of a box: texture rectangle, corner, and the directions in which the texture's u and v run. */
@Suppress("LongParameterList")
internal class Face(val tu: Int, val tv: Int, val tw: Int, val th: Int, val corner: Vec, val du: Vec, val dv: Vec, val normal: Vec, val light: Float)

internal fun faces(b: SkinBox): List<Face> {
    val g = b.grow
    val x0 = b.min.x - g; val y0 = b.min.y - g; val z0 = b.min.z - g
    val x1 = b.min.x + b.w + g; val y1 = b.min.y + b.h + g; val z1 = b.min.z + b.d + g
    // one texture pixel in space, a little more than 1 for the grown layer
    val px = (x1 - x0) / b.w; val py = (y1 - y0) / b.h; val pz = (z1 - z0) / b.d
    val right = Vec(px, 0f, 0f); val down = Vec(0f, py, 0f); val near = Vec(0f, 0f, pz)
    val u = b.u; val v = b.v; val w = b.w; val h = b.h; val d = b.d
    val list = listOf(
        Face(u + d, v + d, w, h, Vec(x0, y0, z1), right, down, Vec(0f, 0f, 1f), 1f), // front
        Face(u + 2 * d + w, v + d, w, h, Vec(x1, y0, z0), right * -1f, down, Vec(0f, 0f, -1f), 0.92f), // back
        Face(u, v + d, d, h, Vec(x0, y0, z0), near, down, Vec(-1f, 0f, 0f), 0.82f),
        Face(u + d + w, v + d, d, h, Vec(x1, y0, z1), near * -1f, down, Vec(1f, 0f, 0f), 0.82f),
        Face(u + d, v, w, d, Vec(x0, y0, z0), right, near, Vec(0f, -1f, 0f), 1f), // top
        Face(u + d + w, v, w, d, Vec(x0, y1, z0), right, near, Vec(0f, 1f, 0f), 0.65f), // bottom
    )
    if (!b.mirror) return list
    // The same texture seen in a mirror (left limbs of old 64x32 skins)
    fun flip(p: Vec) = Vec(x0 + x1 - p.x, p.y, p.z)
    fun flipDir(p: Vec) = Vec(-p.x, p.y, p.z)
    return list.map { Face(it.tu, it.tv, it.tw, it.th, flip(it.corner), flipDir(it.du), it.dv, flipDir(it.normal), it.light) }
}

/** Boxes in groups (inner layer, outer layer), ordered so that later groups are never behind earlier ones. */
internal fun figure(view: View, slim: Boolean, legacy: Boolean): List<List<SkinBox>> {
    val a = if (slim) 3 else 4
    fun part(x: Float, y: Float, z: Float, w: Int, h: Int, d: Int, inner: Pair<Int, Int>, outer: Pair<Int, Int>?, mirror: Boolean = false, grow: Float = 0.25f) = listOfNotNull(
        SkinBox(Vec(x, y, z), w, h, d, inner.first, inner.second, mirror = mirror),
        outer?.let { SkinBox(Vec(x, y, z), w, h, d, it.first, it.second, grow, mirror) },
    )
    fun outer(u: Int, v: Int) = if (legacy) null else u to v
    val head = part(-4f, 0f, -4f, 8, 8, 8, 0 to 0, 32 to 0, grow = 0.5f)
    val body = part(-4f, 8f, -2f, 8, 12, 4, 16 to 16, outer(16, 32))
    val rightArm = part(-4f - a, 8f, -2f, a, 12, 4, 40 to 16, outer(40, 32))
    val leftArm = part(4f, 8f, -2f, a, 12, 4, if (legacy) 40 to 16 else 32 to 48, outer(48, 48), legacy)
    val rightLeg = part(-4f, 20f, -2f, 4, 12, 4, 0 to 16, outer(0, 32))
    val leftLeg = part(0f, 20f, -2f, 4, 12, 4, if (legacy) 0 to 16 else 16 to 48, outer(0, 48), legacy)
    // The boxes share no space and have parallel sides: sorting by the plane between two boxes is always right.
    val rightIsNear = view.of(Vec(1f, 0f, 0f)).z > 0
    fun row(vararg p: List<SkinBox>) = if (rightIsNear) p.toList() else p.reversed()
    val levels = listOf(listOf(head), row(rightArm, body, leftArm), row(rightLeg, leftLeg))
    return (if (view.pitch > 0) levels.reversed() else levels).flatten()
}

/** A skin as a 3D figure that turns when dragged. */
@Composable
fun SkinModel(skin: ImageBitmap?, cape: ImageBitmap?, slim: Boolean, modifier: Modifier = Modifier, height: Dp = 280.dp, yawPitch: Pair<Float, Float> = -0.5f to 0.2f) {
    var yaw by remember { mutableFloatStateOf(yawPitch.first) }
    var pitch by remember { mutableFloatStateOf(yawPitch.second) }
    val label = tr("スキンの 3D 表示")
    Canvas(modifier.size(height * 0.8f, height).semantics { contentDescription = label }.pointerInput(Unit) {
        detectDragGestures { change, drag ->
            change.consume()
            yaw += drag.x * DRAG_SPEED / density
            pitch = (pitch + drag.y * DRAG_SPEED / density).coerceIn(-MAX_PITCH, MAX_PITCH)
        }
    }) {
        val img = skin ?: return@Canvas
        val view = View(yaw, pitch)
        val groups = figure(view, slim, legacy = img.height * 2 == img.width)
        val capeBox = cape?.let { SkinBox(Vec(-5f, 8f, -4f), 10, 16, 1, 0, 0) }
        val scale = size.height / FIGURE_HEIGHT
        withTransform({ translate(size.width / 2, size.height / 2); scale(scale, scale, androidx.compose.ui.geometry.Offset.Zero) }) {
            fun drawCape() { if (cape != null && capeBox != null) drawBoxes(cape, listOf(capeBox), view, texture = 64, turned = true) }
            val capeIsNear = view.of(Vec(0f, 0f, -1f)).z > 0
            // Behind the body the cape comes first. Seen from the back it covers all but the head (unless seen from below).
            if (!capeIsNear) drawCape()
            val headLast = view.pitch > 0
            groups.forEachIndexed { i, g ->
                if (capeIsNear && headLast && i == groups.lastIndex) drawCape()
                drawBoxes(img, g, view, texture = 64)
            }
            if (capeIsNear && !headLast) drawCape()
        }
    }
}

private const val DRAG_SPEED = 0.01f
private const val MAX_PITCH = 1.2f
private const val FIGURE_HEIGHT = 40f

/** [turned]: the outside of a cape is the front of its texture, but it is worn facing backwards. */
private fun DrawScope.drawBoxes(img: ImageBitmap, group: List<SkinBox>, view: View, texture: Int, turned: Boolean = false) {
    val px = img.width / texture // HD skins and capes
    if (px == 0) return
    val inner = faces(group[0]).filter { view.of(it.normal).z > 0 }
    val outer = group.getOrNull(1)?.let(::faces).orEmpty().partition { view.of(it.normal).z <= 0 }
    // Holes in the second layer show its far side behind the first layer
    for (f in outer.first + inner + outer.second) {
        val src = if (turned) turnedFace(f, group[0]) else f
        val o = view.of(f.corner + CENTER * -1f); val du = view.of(f.du); val dv = view.of(f.dv)
        val m = Matrix().apply {
            values[Matrix.ScaleX] = du.x / px; values[Matrix.SkewY] = du.y / px
            values[Matrix.SkewX] = dv.x / px; values[Matrix.ScaleY] = dv.y / px
            values[Matrix.TranslateX] = o.x; values[Matrix.TranslateY] = o.y
        }
        val size = IntSize(f.tw * px, f.th * px)
        withTransform({ transform(m) }) {
            drawImage(img, IntOffset(src.tu * px, src.tv * px), size, IntOffset.Zero, size, filterQuality = FilterQuality.None,
                colorFilter = if (f.light < 1f) ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(f.light, f.light, f.light, 1f) }) else null)
        }
    }
}

/** Swaps the texture of the front and the back. */
private fun turnedFace(f: Face, b: SkinBox): Face {
    val tu = when {
        f.normal.z > 0 -> b.u + 2 * b.d + b.w
        f.normal.z < 0 -> b.u + b.d
        else -> f.tu
    }
    return Face(tu, f.tv, f.tw, f.th, f.corner, f.du, f.dv, f.normal, f.light)
}

private val CENTER = Vec(0f, 16f, 0f)
