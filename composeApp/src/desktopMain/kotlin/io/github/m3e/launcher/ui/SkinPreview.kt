package io.github.m3e.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** Source rectangle in the skin texture and where it goes on a 16x32 figure. */
private data class Part(val sx: Int, val sy: Int, val w: Int, val h: Int, val dx: Int, val dy: Int, val mirror: Boolean = false)

/** Flat front or back view of a skin (not a 3D model), with the second layer and an optional cape on the back. */
@Composable
fun SkinPreview(skin: ImageBitmap?, cape: ImageBitmap?, slim: Boolean, back: Boolean, height: Dp = 220.dp) {
    Canvas(Modifier.size(height / 2, height)) {
        val img = skin ?: return@Canvas
        val u = size.height / 32f
        val legacy = img.height == 32
        val a = if (slim) 3 else 4
        fun draw(p: Part) {
            if (p.mirror) {
                // legacy skins reuse the right limb for the left one, mirrored
                withMirror(p.dx * u + p.w * u / 2) { drawImage(img, IntOffset(p.sx, p.sy), IntSize(p.w, p.h), IntOffset((p.dx * u).toInt(), (p.dy * u).toInt()), IntSize((p.w * u).toInt(), (p.h * u).toInt()), filterQuality = FilterQuality.None) }
            } else drawImage(img, IntOffset(p.sx, p.sy), IntSize(p.w, p.h), IntOffset((p.dx * u).toInt(), (p.dy * u).toInt()), IntSize((p.w * u).toInt(), (p.h * u).toInt()), filterQuality = FilterQuality.None)
        }
        val armX = 4 - a
        val parts = if (!back) buildList {
            add(Part(8, 8, 8, 8, 4, 0)); add(Part(20, 20, 8, 12, 4, 8))
            add(Part(44, 20, a, 12, armX, 8))
            add(if (legacy) Part(44, 20, a, 12, 12, 8, mirror = true) else Part(36, 52, a, 12, 12, 8))
            add(Part(4, 20, 4, 12, 4, 20))
            add(if (legacy) Part(4, 20, 4, 12, 8, 20, mirror = true) else Part(20, 52, 4, 12, 8, 20))
            add(Part(40, 8, 8, 8, 4, 0))
            if (!legacy) { add(Part(20, 36, 8, 12, 4, 8)); add(Part(44, 36, a, 12, armX, 8)); add(Part(52, 52, a, 12, 12, 8)); add(Part(4, 36, 4, 12, 4, 20)); add(Part(4, 52, 4, 12, 8, 20)) }
        } else buildList {
            add(Part(24, 8, 8, 8, 4, 0)); add(Part(32, 20, 8, 12, 4, 8))
            add(Part(44 + a + 4, 20, a, 12, 12, 8))
            add(if (legacy) Part(44 + a + 4, 20, a, 12, armX, 8, mirror = true) else Part(36 + a + 4, 52, a, 12, armX, 8))
            add(Part(12, 20, 4, 12, 8, 20))
            add(if (legacy) Part(12, 20, 4, 12, 4, 20, mirror = true) else Part(28, 52, 4, 12, 4, 20))
            add(Part(56, 8, 8, 8, 4, 0))
            if (!legacy) { add(Part(32, 36, 8, 12, 4, 8)); add(Part(44 + a + 4, 36, a, 12, 12, 8)); add(Part(60 - (4 - a), 52, a, 12, armX, 8)); add(Part(12, 36, 4, 12, 8, 20)); add(Part(12, 52, 4, 12, 4, 20)) }
        }
        parts.forEach(::draw)
        if (back && cape != null) {
            val cu = cape.width / 64 // HD capes
            drawImage(cape, IntOffset(cu, cu), IntSize(10 * cu, 16 * cu), IntOffset((3 * u).toInt(), (8 * u).toInt()), IntSize((10 * u).toInt(), (16 * u).toInt()), filterQuality = FilterQuality.None)
        }
    }
}

private inline fun DrawScope.withMirror(pivotX: Float, block: DrawScope.() -> Unit) {
    drawContext.transform.scale(-1f, 1f, androidx.compose.ui.geometry.Offset(pivotX, 0f))
    block()
    drawContext.transform.scale(-1f, 1f, androidx.compose.ui.geometry.Offset(pivotX, 0f))
}
