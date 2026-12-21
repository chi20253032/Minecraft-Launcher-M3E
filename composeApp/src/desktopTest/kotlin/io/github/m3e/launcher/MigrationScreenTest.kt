package io.github.m3e.launcher

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.ui.MigrationScreen
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The migration button must stay on screen however small the window or large the display scaling. */
@OptIn(ExperimentalTestApi::class)
class MigrationScreenTest {
    private fun check(width: Int, height: Int, scale: Float) = runComposeUiTest {
        var installed: File? = null
        var finished: File? = null
        var exited = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(scale)) {
                Box(Modifier.size(width.dp, height.dp)) {
                    MigrationScreen(onExit = { exited = true }, install = { d, p -> p(1f); installed = d; d }, finish = { finished = it })
                }
            }
        }
        onNodeWithTag("migrate").assertIsDisplayed().assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { installed != null }
        waitForIdle()
        onNodeWithText("移行が完了しました").assertExists()
        onNodeWithTag("migrate").assertIsDisplayed().performClick()
        assertEquals(installed, finished)
        assertTrue(exited)
    }

    @Test fun smallWindowAt100Percent() = check(480, 320, 1f)
    @Test fun oldSetupWindowAt150Percent() = check(720 / 2, 520 / 2, 1.5f) // the 1.2.1 case that hid the button
    @Test fun tinyWindowAt200Percent() = check(400, 260, 2f)
}
