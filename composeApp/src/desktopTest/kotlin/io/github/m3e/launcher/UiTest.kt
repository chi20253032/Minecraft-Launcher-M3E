package io.github.m3e.launcher

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.github.m3e.launcher.core.FileSecretStore
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import io.github.m3e.launcher.model.Settings
import io.github.m3e.launcher.ui.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.nio.file.Files
import kotlin.test.Test

/** Drives the real UI: onboarding, instance search, command palette. */
@OptIn(ExperimentalTestApi::class)
class UiTest {
    private fun state(withInstances: Boolean, onboardingDone: Boolean = true): AppState {
        val root = Files.createTempDirectory("m3e-ui").toFile()
        val storage = Storage(root, FileSecretStore(root))
        storage.saveSettings(Settings(language = "ja", autoCheckUpdates = false, onboardingDone = onboardingDone, darkTheme = false))
        if (withInstances) listOf(
            Instance("a", "サバイバル", "1.21.1", LoaderType.VANILLA, createdAt = 2),
            Instance("b", "Create 工業", "1.20.1", LoaderType.FORGE, "47.2.0", createdAt = 1),
        ).forEach(storage::saveInstance)
        return AppState(CoroutineScope(SupervisorJob() + Dispatchers.Default), storage)
    }

    @Test fun onboardingCanBeSkipped() = runComposeUiTest {
        val s = state(withInstances = false, onboardingDone = false)
        setContent { App(s) }
        onNodeWithText("M3E Launcher へようこそ").assertExists()
        onNodeWithText("次へ").performClick()
        onNodeWithText("1. Microsoft アカウントでログイン").assertExists()
        onNodeWithText("スキップ").performClick()
        waitForIdle()
        onAllNodesWithText("1. Microsoft アカウントでログイン").assertCountEquals(0)
    }

    @Test fun instanceSearchFilters() = runComposeUiTest {
        val s = state(withInstances = true).apply { destination = Destination.INSTANCES }
        setContent { App(s) }
        onNodeWithText("サバイバル").assertExists()
        onNodeWithText("インスタンスを検索").performTextInput("create")
        waitForIdle()
        onAllNodesWithText("サバイバル").assertCountEquals(0)
        onNodeWithText("Create 工業").assertExists()
    }

    @Test fun commandPaletteOpensInstance() = runComposeUiTest {
        val s = state(withInstances = true)
        setContent { App(s) }
        s.paletteOpen = true
        waitForIdle()
        onNodeWithText("インスタンス・ページ・Mod を検索 (Ctrl+K)").performTextInput("工業")
        waitForIdle()
        onAllNodesWithText("インスタンスを開く")[0].performClick()
        waitForIdle()
        check(s.openInstanceId == "b") { "opened ${s.openInstanceId}" }
    }
}
