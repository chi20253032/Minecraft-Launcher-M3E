package io.github.m3e.launcher.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Tiny HSL-based tonal palette so any seed colour (e.g. from the player's skin) yields a full scheme. */
private class Tonal(seed: Color, hueShift: Float = 0f, satScale: Float = 1f) {
    private val h: Float
    private val s: Float

    init {
        val r = seed.red; val g = seed.green; val b = seed.blue
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn
        val l = (mx + mn) / 2
        s = (if (d == 0f) 0f else d / (1 - abs(2 * l - 1))) * satScale
        val hue = when {
            d == 0f -> 0f
            mx == r -> 60 * (((g - b) / d) % 6)
            mx == g -> 60 * ((b - r) / d + 2)
            else -> 60 * ((r - g) / d + 4)
        }
        h = ((hue + hueShift) % 360 + 360) % 360
    }

    fun tone(t: Int): Color {
        val l = t / 100f
        val c = (1 - abs(2 * l - 1)) * s.coerceIn(0f, 1f)
        val x = c * (1 - abs((h / 60) % 2 - 1))
        val m = l - c / 2
        val (r, g, b) = when ((h / 60).toInt()) {
            0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f))
    }
}

fun schemeFromSeed(seed: Color, dark: Boolean): ColorScheme {
    val p = Tonal(seed)
    val s = Tonal(seed, satScale = 0.35f)
    val t = Tonal(seed, hueShift = 60f)
    val n = Tonal(seed, satScale = 0.08f)
    val nv = Tonal(seed, satScale = 0.16f)
    val e = Tonal(Color(0xFFB3261E))
    // Containers use softer chroma so large surfaces stay calm, especially in dark mode.
    val pc = Tonal(seed, satScale = if (dark) 0.45f else 0.8f)
    val tc = Tonal(seed, hueShift = 60f, satScale = if (dark) 0.45f else 0.8f)
    val ec = Tonal(Color(0xFFB3261E), satScale = if (dark) 0.5f else 0.8f)
    return if (!dark) lightColorScheme(
        primary = p.tone(40), onPrimary = p.tone(100), primaryContainer = pc.tone(90), onPrimaryContainer = p.tone(10),
        secondary = s.tone(40), onSecondary = s.tone(100), secondaryContainer = s.tone(90), onSecondaryContainer = s.tone(10),
        tertiary = t.tone(40), onTertiary = t.tone(100), tertiaryContainer = tc.tone(90), onTertiaryContainer = t.tone(10),
        error = e.tone(40), onError = e.tone(100), errorContainer = ec.tone(90), onErrorContainer = e.tone(10),
        background = n.tone(98), onBackground = n.tone(10), surface = n.tone(98), onSurface = n.tone(10),
        surfaceVariant = nv.tone(90), onSurfaceVariant = nv.tone(30), outline = nv.tone(50), outlineVariant = nv.tone(80),
        surfaceContainerLowest = n.tone(100), surfaceContainerLow = n.tone(96), surfaceContainer = n.tone(94),
        surfaceContainerHigh = n.tone(92), surfaceContainerHighest = n.tone(90),
        inverseSurface = n.tone(20), inverseOnSurface = n.tone(95), inversePrimary = p.tone(80),
    ) else darkColorScheme(
        primary = p.tone(80), onPrimary = p.tone(20), primaryContainer = pc.tone(30), onPrimaryContainer = p.tone(90),
        secondary = s.tone(80), onSecondary = s.tone(20), secondaryContainer = s.tone(30), onSecondaryContainer = s.tone(90),
        tertiary = t.tone(80), onTertiary = t.tone(20), tertiaryContainer = tc.tone(30), onTertiaryContainer = t.tone(90),
        error = e.tone(80), onError = e.tone(20), errorContainer = ec.tone(30), onErrorContainer = e.tone(90),
        background = n.tone(6), onBackground = n.tone(90), surface = n.tone(6), onSurface = n.tone(90),
        surfaceVariant = nv.tone(30), onSurfaceVariant = nv.tone(80), outline = nv.tone(60), outlineVariant = nv.tone(30),
        surfaceContainerLowest = n.tone(4), surfaceContainerLow = n.tone(10), surfaceContainer = n.tone(12),
        surfaceContainerHigh = n.tone(17), surfaceContainerHighest = n.tone(22),
        inverseSurface = n.tone(90), inverseOnSurface = n.tone(20), inversePrimary = p.tone(40),
    )
}

/** Expressive shapes: larger, rounder corners than the M3 baseline. */
val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(40.dp),
)

@Composable
fun LauncherTheme(seed: Color, dark: Boolean? = null, highContrast: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
    val isDark = dark ?: isSystemInDarkTheme()
    val scheme = remember(seed, isDark, highContrast) {
        val base = schemeFromSeed(seed, isDark)
        if (!highContrast) base else base.copy(
            onSurfaceVariant = base.onSurface,
            outline = base.onSurface,
            outlineVariant = base.onSurface.copy(alpha = 0.6f),
            surface = if (isDark) Color.Black else Color.White,
            background = if (isDark) Color.Black else Color.White,
        )
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale * fontScale),
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            shapes = ExpressiveShapes,
            content = content,
        )
    }
}
