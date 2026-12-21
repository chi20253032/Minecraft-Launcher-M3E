package io.github.m3e.launcher

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.m3e.launcher.core.FileSecretStore
import io.github.m3e.launcher.core.Os
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import io.github.m3e.launcher.model.Settings
import io.github.m3e.launcher.ui.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Runs safe mode and the search with real processes that crash or not depending on the mods in the folder. */
@OptIn(ExperimentalTestApi::class)
class TroubleControllerTest {
    private val names = List(7) { "m$it.jar" }
    private val inst = Instance("i", "Test", "1.21.1", LoaderType.FABRIC, "0.16")

    private class Env(val state: AppState, val mods: File, val starts: MutableList<Set<String>>) {
        val on get() = mods.list()!!.filter { it.endsWith(".jar") }.toSet()
    }

    private fun env(account: Boolean = true, root: File = Files.createTempDirectory("trouble").toFile(), broken: (Set<String>) -> Boolean): Env {
        val storage = Storage(root, FileSecretStore(root))
        storage.saveSettings(Settings(language = "ja", autoCheckUpdates = false, onboardingDone = true, compatLoginAccepted = true))
        if (account) storage.saveAccounts(listOf(Account("u", "Steve", "token")))
        val mods = File(storage.gameDir(inst), "mods")
        if (!mods.exists()) { storage.saveInstance(inst); mods.mkdirs(); names.forEach { File(mods, it).writeText("x") } }
        val starts = mutableListOf<Set<String>>()
        val env = Env(AppState(CoroutineScope(SupervisorJob() + Dispatchers.Default), storage), mods, starts)
        env.state.prepareGame = { i, _, _ ->
            starts += env.on
            val code = if (broken(env.on)) 1 else 0
            val command = if (Platform.os == Os.WINDOWS) listOf("cmd", "/c", "exit $code") else listOf("sh", "-c", "exit $code")
            AppState.PreparedGame(i.copy(lastPlayed = System.currentTimeMillis()), command, "game")
        }
        return env
    }

    private fun until(what: String, cond: () -> Boolean) {
        repeat(400) { if (cond()) return; Thread.sleep(25) }
        error("timeout: $what")
    }

    private fun Env.settled() = state.progress.isEmpty() && state.running.isEmpty()

    @Test fun safeModeStartsWithoutModsAndPutsThemBack() {
        val e = env { false }
        e.state.trouble.safeMode(inst)
        until("game started") { e.starts.isNotEmpty() }
        until("mods are back") { e.settled() && e.on == names.toSet() }
        assertEquals(listOf(emptySet()), e.starts)
        assertNull(e.state.errorDialog)
    }

    @Test fun safeModePutsModsBackWhenTheGameCannotStart() {
        val signedOut = env(account = false) { false }
        signedOut.state.trouble.safeMode(inst)
        until("signed out") { signedOut.settled() && signedOut.on == names.toSet() && signedOut.state.destination == Destination.ACCOUNTS }
        val failing = env { false }
        var tried = false
        failing.state.prepareGame = { _, _, _ -> tried = true; error("offline") }
        failing.state.trouble.safeMode(inst)
        until("start failed") { tried && failing.settled() && failing.on == names.toSet() }
    }

    @Test fun searchFindsTheCrashingMod() {
        val e = env { "m5.jar" in it }
        e.state.trouble.startSearch(inst)
        // Crashes answer by themselves; a normal end is the player's call
        until("found") {
            val t = e.state.trouble.searches["i"]
            val round = t?.round
            if (t != null && t.result == null && e.settled() && e.starts.size == round && !e.on.contains("m5.jar")) e.state.trouble.answer(inst, problem = false)
            t?.result != null && e.settled()
        }
        assertEquals("m5.jar", e.state.trouble.searches["i"]?.culprit)
        assertTrue(e.starts.size <= 4, "${e.starts.size} starts")
        assertNull(e.state.crashDialog, "no crash dialog during the search")
        e.state.trouble.endSearch(inst, without = listOf("m5.jar"))
        until("ended") { e.settled() && e.state.trouble.searches.isEmpty() }
        assertEquals(names.toSet() - "m5.jar", e.on)
        assertTrue(File(e.mods, "m5.jar.disabled").isFile)
    }

    @Test fun unfinishedSearchSurvivesARestartAndCanBeUndone() {
        val root = Files.createTempDirectory("trouble").toFile()
        val first = env(root = root) { false }
        first.state.trouble.startSearch(inst)
        until("first round") { first.starts.size == 1 && first.settled() }
        val second = env(root = root) { false }
        assertNotNull(second.state.trouble.searches["i"])
        assertNull(second.state.play(inst), "a normal start opens the search instead")
        second.state.trouble.endSearch(inst)
        until("undone") { second.settled() && second.on == names.toSet() }
    }

    @Test fun crashOffersTheSearch() = runComposeUiTest {
        val e = env { it.isNotEmpty() }
        setContent { App(e.state) }
        e.state.play(inst)
        waitUntil(timeoutMillis = 10_000) { e.state.crashDialog != null }
        onNodeWithText("原因の Mod を探す").performClick()
        onNodeWithText("始める").performClick()
        waitUntil(timeoutMillis = 10_000) { e.state.trouble.searches["i"] != null && e.starts.size == 2 && e.settled() }
        waitForIdle()
        onNodeWithText("起きなかった").assertExists()
        onNodeWithText("中止して元に戻す").performClick()
        waitUntil(timeoutMillis = 10_000) { e.settled() && e.on == names.toSet() }
    }
}
