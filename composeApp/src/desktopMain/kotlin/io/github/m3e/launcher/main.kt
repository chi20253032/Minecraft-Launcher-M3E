package io.github.m3e.launcher

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.m3e.launcher.ui.App

fun main() = application {
    val scope = rememberCoroutineScope()
    val state = remember { AppState(scope) }
    Window(
        onCloseRequest = ::exitApplication,
        title = "M3E Launcher",
        state = rememberWindowState(width = 1200.dp, height = 780.dp),
    ) {
        App(state)
    }
}
