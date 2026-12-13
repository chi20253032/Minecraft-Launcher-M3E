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
import io.github.m3e.launcher.ui.SetupScreen
import io.github.m3e.launcher.ui.UninstallScreen

fun main(args: Array<String>) {
    when {
        "--setup" in args -> setupWindow { onExit -> SetupScreen(onExit) }
        "--uninstall" in args -> setupWindow { onExit -> UninstallScreen(onExit) }
        // Copies from the old MSI / .deb move to the self-managed install once; "あとで" just opens the launcher
        runCatching { io.github.m3e.launcher.core.Migration.needed() }.getOrDefault(false) -> {
            var later = false
            setupWindow { onExit -> SetupScreen({ later = true; onExit() }, migrate = true) }
            if (later) launcher()
        }
        else -> launcher()
    }
}

/** A small fixed-size window for the M3E setup / uninstaller. */
private fun setupWindow(content: @androidx.compose.runtime.Composable (() -> Unit) -> Unit) = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "M3E Launcher Setup",
        state = rememberWindowState(width = 720.dp, height = 520.dp),
        resizable = false,
    ) { content(::exitApplication) }
}

private fun launcher() = application {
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
