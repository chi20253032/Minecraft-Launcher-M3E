package io.github.m3e.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.m3e.launcher.ui.App

fun main() = application {
    val scope = rememberCoroutineScope()
    val state = remember { AppState(scope) }
    val windowState = rememberWindowState(width = 1200.dp, height = 780.dp)
    var visible by remember { mutableStateOf(true) }
    state.windowAction = { action ->
        when (action) {
            "MINIMIZE" -> windowState.isMinimized = true
            "HIDE" -> visible = false
            "RESTORE" -> { visible = true; windowState.isMinimized = false }
        }
    }
    Window(
        onCloseRequest = ::exitApplication,
        title = "M3E Launcher",
        state = windowState,
        visible = visible,
        onKeyEvent = { state.onKey(it) },
    ) {
        App(state)
    }
}
