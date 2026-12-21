package io.github.m3e.launcher

import androidx.compose.ui.ImageComposeScene
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import io.github.m3e.launcher.core.CrashFix
import io.github.m3e.launcher.core.Diagnosis
import io.github.m3e.launcher.core.FullBackup
import io.github.m3e.launcher.core.ModTrial
import io.github.m3e.launcher.core.PlayLog
import io.github.m3e.launcher.core.PlaySession
import io.github.m3e.launcher.core.ServerEntry
import io.github.m3e.launcher.core.ServersDat
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import io.github.m3e.launcher.ui.App
import io.github.m3e.launcher.ui.SkinModel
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
            Instance("survival", "サバイバル 1.21", "1.21.1", LoaderType.VANILLA, lastPlayed = 3, playTimeMs = 90_000_000),
            Instance("create", "Create Above & Beyond", "1.20.1", LoaderType.FORGE, "47.2.0", lastPlayed = 2, playTimeMs = 41_000_000, importedFrom = "CurseForge App"),
            Instance("fabric", "Fabric 最適化", "1.21.1", LoaderType.FABRIC, "0.16.5", lastPlayed = 1, playTimeMs = 9_000_000, importedFrom = "Prism Launcher"),
            Instance("neo", "NeoForge テスト", "1.21.1", LoaderType.NEOFORGE, "21.1.77"),
        ).forEach(storage::saveInstance)
        val survival = storage.loadInstances().first { it.id == "survival" }
        listOf("ハードコア", "建築ワールド").forEach { File(storage.gameDir(survival), "saves/$it/level.dat").apply { parentFile.mkdirs() }.writeText("x") }
        ServersDat.write(storage.gameDir(survival), listOf(ServerEntry("友達のサーバー", "example.com")))
        File(storage.gameDir(survival), "screenshots").mkdirs()
        repeat(4) { i ->
            val img = java.awt.image.BufferedImage(1920, 1080, java.awt.image.BufferedImage.TYPE_INT_RGB)
            img.createGraphics().apply { color = java.awt.Color(60 + i * 40, 140, 220 - i * 40); fillRect(0, 0, 1920, 1080); dispose() }
            javax.imageio.ImageIO.write(img, "png", File(storage.gameDir(survival), "screenshots/$i.png"))
        }
        val log = PlayLog(File(storage.root, FullBackup.PLAY_LOG))
        val hour = 3_600_000L
        repeat(14) { d -> if (d % 4 != 3) log.add(PlaySession("survival", "s", System.currentTimeMillis() - d * 24 * hour - 2 * hour, (d % 5 + 1) * hour / 2)) }
        val create = storage.loadInstances().first { it.id == "fabric" }
        File(storage.gameDir(create), "mods").mkdirs()
        repeat(9) { File(storage.gameDir(create), "mods/mod$it.jar").writeText("x") }
        val state = AppState(CoroutineScope(SupervisorJob() + Dispatchers.Default), storage)
        for ((dest, dark) in listOf(Destination.HOME to false, Destination.INSTANCES to false, Destination.ACCOUNTS to true, Destination.SETTINGS to false, Destination.RECORDS to false)) {
            state.destination = dest
            state.updateSettings { it.copy(darkTheme = dark, compatLoginAccepted = true, language = System.getenv("M3E_SCREENSHOT_LANG")) }
            val scene = ImageComposeScene(1280, 800, Density(1f)) { App(state) }
            repeat(3) { i -> scene.render(i * 1_000_000_000L); Thread.sleep(700) }
            val img = scene.render(4_000_000_000L)
            File(out, "${dest.name.lowercase()}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        state.destination = Destination.INSTANCES
        state.openInstanceId = "fabric"
        val trial = ModTrial(ModTrial.Mode.FIND, List(9) { "mod$it.jar" }).answer(false)
        shot(out, "detail") { App(state) }
        state.trouble.searches["fabric"] = trial
        state.trouble.openSearch = "fabric"
        shot(out, "search") { App(state) }
        state.trouble.searches["fabric"] = generateSequence(trial) { t -> if (t.result == null) t.answer(true) else null }.last()
        shot(out, "found") { App(state) }
        state.trouble.openSearch = null
        state.crashDialog = create to listOf(Diagnosis("前提 Mod「fabric-api」がありません", "この Mod を必要とする Mod が入っています。", CrashFix.InstallMod("fabric-api")), Diagnosis("メモリが足りません", "", CrashFix.MoreMemory))
        shot(out, "crash") { App(state) }
        shot(out, "skin") {
            androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color.White)) {
                for (v in listOf(-0.5f to 0.2f, 0.6f to -0.4f, 2.7f to 0.3f, -2.6f to -0.3f)) SkinModel(testSkin(64), testCape(), false, yawPitch = v)
                SkinModel(testSkin(32), null, false)
                SkinModel(testSkin(64), null, true)
            }
        }
    }

    private fun shot(out: File, name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        val scene = ImageComposeScene(1280, 800, Density(1f)) { content() }
        repeat(3) { i -> scene.render(i * 1_000_000_000L); Thread.sleep(300) }
        File(out, "$name.png").writeBytes(scene.render(4_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
    }

    /** Each area of the texture has its own colour; the face has eyes and the right hand a mark. */
    private fun testSkin(height: Int) = java.awt.image.BufferedImage(64, height, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply {
        val g = createGraphics()
        fun r(c: Int, x: Int, y: Int, w: Int, h: Int) { g.color = java.awt.Color(c); g.fillRect(x, y, w, h) }
        r(0x8B5A2B, 8, 0, 8, 8); r(0xC68642, 16, 0, 8, 8); r(0x6B4423, 0, 8, 32, 8); r(0xF1C27D, 8, 8, 8, 8)
        r(0x2244AA, 9, 11, 2, 1); r(0x2244AA, 13, 11, 2, 1); r(0xAA2222, 10, 14, 4, 1)
        r(0x00AAAA, 16, 16, 24, 16); r(0xFFDD00, 20, 20, 2, 2); r(0x007777, 32, 20, 8, 12)
        r(0xF1C27D, 40, 16, 16, 16); r(0xFF00FF, 44, 29, 2, 3)
        r(0x3333AA, 0, 16, 16, 16); r(0x555555, 0, 28, 16, 4)
        if (height == 64) { r(0xE0A060, 32, 48, 16, 16); r(0x222288, 16, 48, 16, 16); r(0x00CC44, 40, 8, 8, 2); r(0x00CC44, 32, 8, 32, 1) }
        g.dispose()
    }.toComposeImageBitmap()

    private fun testCape() = java.awt.image.BufferedImage(64, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply {
        createGraphics().apply { color = java.awt.Color(0xCC2222); fillRect(0, 0, 22, 17); color = java.awt.Color.WHITE; fillRect(3, 3, 3, 3); dispose() }
    }.toComposeImageBitmap()
}
