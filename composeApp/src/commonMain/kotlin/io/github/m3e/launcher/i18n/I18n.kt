package io.github.m3e.launcher.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Japanese is the source language: the Japanese text in code is the key.
 * Other languages are looked up from a table; missing entries fall back to Japanese.
 * [language] is Compose state, so changing it recomposes the UI immediately.
 */
object I18n {
    val supported = listOf("ja" to "日本語", "en" to "English")
    var language by mutableStateOf("ja")

    fun lookup(key: String): String = when (language) {
        "en" -> EnglishStrings[key] ?: key
        else -> key
    }
}

/** Translates [key] and substitutes `{0}`, `{1}`… with [args]. */
fun tr(key: String, vararg args: Any?): String {
    var s = I18n.lookup(key)
    args.forEachIndexed { i, a -> s = s.replace("{$i}", a.toString()) }
    return s
}
