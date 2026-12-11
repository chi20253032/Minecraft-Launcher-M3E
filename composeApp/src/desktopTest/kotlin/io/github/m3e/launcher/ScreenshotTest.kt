package io.github.m3e.launcher

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import io.github.m3e.launcher.ui.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Renders each screen to PNG. Runs only when M3E_SCREENSHOT_DIR is set. */
class ScreenshotTest {
    @Test fun renderScreens() {
        val out = System.getenv("M3E_SCREENSHOT_DIR")?.let(::File) ?: return
        out.mkdirs()
        val storage = Storage(Files.createTempDirectory("m3e-shot").toFile())
        storage.saveAccounts(listOf(Account("069a79f444e94726a5befca90e38aaf5", "Steve", "rt")))
        listOf(
            Instance("survival", "サバイバル 1.21", "1.21.1", LoaderType.VANILLA, lastPlayed = 3),
            Instance("create", "Create Above & Beyond", "1.20.1", LoaderType.FORGE, "47.2.0", lastPlayed = 2, importedFrom = "CurseForge App"),
            Instance("fabric", "Fabric 最適化", "1.21.1", LoaderType.FABRIC, "0.16.5", lastPlayed = 1, importedFrom = "Prism Launcher"),
            Instance("neo", "NeoForge テスト", "1.21.1", LoaderType.NEOFORGE, "21.1.77"),
        ).forEach(storage::saveInstance)
        val state = AppState(CoroutineScope(SupervisorJob() + Dispatchers.Default), storage)
        for ((dest, dark) in listOf(Destination.HOME to false, Destination.INSTANCES to false, Destination.ACCOUNTS to true, Destination.SETTINGS to false)) {
            state.destination = dest
            state.updateSettings { it.copy(darkTheme = dark, language = System.getenv("M3E_SCREENSHOT_LANG")) }
            val scene = ImageComposeScene(1280, 800, Density(1f)) { App(state) }
            repeat(3) { i -> scene.render(i * 1_000_000_000L) }
            val img = scene.render(4_000_000_000L)
            File(out, "${dest.name.lowercase()}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
    }
}
