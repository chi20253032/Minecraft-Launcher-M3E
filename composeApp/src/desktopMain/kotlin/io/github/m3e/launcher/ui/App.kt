package io.github.m3e.launcher.ui

import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import io.github.m3e.launcher.i18n.tr

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoveDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.m3e.launcher.AppState
import androidx.compose.ui.graphics.toPixelMap
import io.github.m3e.launcher.Destination
import io.github.m3e.launcher.ui.theme.LauncherTheme

private data class NavItem(val dest: Destination, val label: String, val icon: ImageVector)

private val navItems = listOf(
    NavItem(Destination.HOME, "ホーム", Icons.Outlined.Home),
    NavItem(Destination.INSTANCES, "インスタンス", Icons.Outlined.GridView),
    NavItem(Destination.DISCOVER, "Modを探す", Icons.Outlined.Explore),
    NavItem(Destination.IMPORT, "引き継ぎ", Icons.Outlined.MoveDown),
    NavItem(Destination.ACCOUNTS, "アカウント", Icons.Outlined.AccountCircle),
    NavItem(Destination.SETTINGS, "設定", Icons.Outlined.Settings),
)

@Composable
fun App(state: AppState) {
    val skin = if (state.settings.skinTheme) rememberRemoteImage(state.http, state.selectedAccount?.skinUrl) else null
    val seed = androidx.compose.runtime.remember(skin, state.settings.seedColor) { skin?.let(::skinSeedColor) ?: Color(state.settings.seedColor.toInt()) }
    LauncherTheme(seed = seed, dark = state.settings.darkTheme, highContrast = state.settings.highContrast, fontScale = state.settings.fontScale) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                val narrow = maxWidth < 960.dp
                Row(Modifier.fillMaxSize()) {
                    WideNavigationRail(
                        header = { AccountSwitcher(state) },
                    ) {
                        navItems.forEach { item ->
                            WideNavigationRailItem(
                                selected = state.destination == item.dest,
                                onClick = { state.destination = item.dest; if (item.dest == Destination.INSTANCES) state.openInstanceId = null },
                                icon = { Icon(item.icon, null) },
                                label = if (narrow) null else ({ Text(tr(item.label)) }),
                                railExpanded = false,
                            )
                        }
                    }
                    Surface(
                        Modifier.weight(1f).fillMaxSize().padding(top = 12.dp, end = 12.dp, bottom = 12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.extraLarge,
                    ) {
                        val motion = MaterialTheme.motionScheme
                        androidx.compose.animation.SharedTransitionLayout {
                            val shared = this
                            AnimatedContent(
                                targetState = state.destination to state.openInstanceId,
                                transitionSpec = {
                                    (fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 16 })
                                        .togetherWith(fadeOut(motion.fastEffectsSpec()))
                                },
                            ) { (dest, openId) ->
                                androidx.compose.runtime.CompositionLocalProvider(LocalSharedScope provides shared, LocalAnimScope provides this) {
                                    Box(Modifier.fillMaxSize().padding(if (state.settings.compactLayout || narrow) 16.dp else 28.dp)) {
                                        when (dest) {
                                            Destination.HOME -> HomeScreen(state)
                                            Destination.INSTANCES -> if (openId != null) InstanceDetailScreen(state, openId) else InstancesScreen(state)
                                            Destination.DISCOVER -> DiscoverScreen(state)
                                            Destination.IMPORT -> ImportScreen(state)
                                            Destination.ACCOUNTS -> AccountsScreen(state)
                                            Destination.SETTINGS -> SettingsScreen(state)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                SnackbarHost(state.snackbar, Modifier.align(Alignment.BottomCenter).padding(24.dp))
                ErrorDialogs(state)
                DownloadQueue(state, Modifier.align(Alignment.BottomEnd).padding(24.dp))
                OfflineChip(state, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 16.dp))
                if (state.paletteOpen) CommandPalette(state)
                UpgradeDialog(state)
                if (state.showOnboarding) OnboardingDialog(state)
            }
        }
    }
}

@Composable
private fun ErrorDialogs(state: AppState) {
    state.errorDialog?.let { msg ->
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { state.errorDialog = null },
            icon = { Icon(androidx.compose.material.icons.Icons.Rounded.ErrorOutline, null) },
            title = { Text(tr("エラーが発生しました")) },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(msg, Modifier.heightIn(max = 320.dp).androidx_verticalScroll(), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { androidx.compose.material3.TextButton({ state.errorDialog = null }) { Text(tr("閉じる")) } },
            dismissButton = {
                Row {
                    androidx.compose.material3.TextButton({ clipboard.setText(androidx.compose.ui.text.AnnotatedString(msg)) }) { Text(tr("コピー")) }
                    androidx.compose.material3.TextButton({ io.github.m3e.launcher.core.Platform.openFolder(io.github.m3e.launcher.core.Log.path?.parentFile ?: return@TextButton) }) { Text(tr("ログを開く")) }
                }
            },
        )
    }
    state.crashDialog?.let { (inst, found) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { state.crashDialog = null },
            icon = { Icon(androidx.compose.material.icons.Icons.Rounded.BugReport, null) },
            title = { Text(if (state.precheckTitle) tr("「{0}」に足りない Mod があります", inst.name) else tr("「{0}」がクラッシュしました", inst.name)) },
            text = {
                androidx.compose.foundation.layout.Column(Modifier.heightIn(max = 400.dp).androidx_verticalScroll(), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                    found.forEach { d ->
                        androidx.compose.material3.OutlinedCard {
                            androidx.compose.foundation.layout.Column(Modifier.padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                                Text(d.title, style = MaterialTheme.typography.titleMedium)
                                if (d.detail.isNotBlank()) Text(d.detail, style = MaterialTheme.typography.bodySmall)
                                d.fix?.let { fix ->
                                    androidx.compose.material3.FilledTonalButton({ state.applyFix(inst, fix) }) { Text(fixLabel(fix)) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { androidx.compose.material3.TextButton({ state.crashDialog = null }) { Text(tr("閉じる")) } },
        )
    }
}

private fun fixLabel(f: io.github.m3e.launcher.core.CrashFix) = when (f) {
    is io.github.m3e.launcher.core.CrashFix.InstallMod -> tr("「{0}」を追加", f.modId)
    io.github.m3e.launcher.core.CrashFix.MoreMemory -> tr("メモリを増やす")
    io.github.m3e.launcher.core.CrashFix.UseRecommendedJava -> tr("Java を自動に戻す")
    io.github.m3e.launcher.core.CrashFix.OpenModsFolder -> tr("mods フォルダを開く")
    io.github.m3e.launcher.core.CrashFix.Repair -> tr("ファイルを修復")
    io.github.m3e.launcher.core.CrashFix.LaunchAnyway -> tr("このまま起動")
}

@Composable
private fun Modifier.androidx_verticalScroll() = verticalScroll(rememberScrollState())

/** Most saturated average colour of the skin's face and body, used as a theme seed. */
internal fun skinSeedColor(img: androidx.compose.ui.graphics.ImageBitmap): Color? {
    val px = img.toPixelMap()
    val buckets = HashMap<Int, IntArray>()
    for (y in 0 until minOf(32, px.height)) for (x in 0 until minOf(64, px.width)) {
        val c = px[x, y]
        if (c.alpha < 0.9f) continue
        val max = maxOf(c.red, c.green, c.blue); val min = minOf(c.red, c.green, c.blue)
        if (max - min < 0.15f || max < 0.2f) continue // skip greys and near-black
        val key = ((c.red * 7).toInt() shl 6) or ((c.green * 7).toInt() shl 3) or (c.blue * 7).toInt()
        buckets.getOrPut(key) { IntArray(4) }.let { it[0] += (c.red * 255).toInt(); it[1] += (c.green * 255).toInt(); it[2] += (c.blue * 255).toInt(); it[3]++ }
    }
    val best = buckets.values.maxByOrNull { it[3] } ?: return null
    return Color(best[0] / best[3], best[1] / best[3], best[2] / best[3])
}

/** Rail header: the current player's face; click to switch accounts quickly. */
@Composable
private fun AccountSwitcher(state: AppState) {
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box {
        androidx.compose.material3.IconButton(onClick = { open = true }, Modifier.size(56.dp)) {
            SkinFace(state.http, state.selectedAccount?.skinUrl, state.selectedAccount?.name ?: "?", 44.dp)
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            state.accounts.forEach { a ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(a.name) },
                    leadingIcon = { SkinFace(state.http, a.skinUrl, a.name, 24.dp) },
                    trailingIcon = { if (a.uuid == state.selectedAccount?.uuid) Icon(androidx.compose.material.icons.Icons.Rounded.Check, null) },
                    onClick = { state.selectAccount(a); open = false },
                )
            }
            androidx.compose.material3.DropdownMenuItem(text = { Text(tr("アカウントを管理")) }, onClick = { state.destination = Destination.ACCOUNTS; state.openInstanceId = null; open = false })
        }
    }
}

internal val LocalSharedScope = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.animation.SharedTransitionScope?> { null }
internal val LocalAnimScope = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.animation.AnimatedVisibilityScope?> { null }

/** Lets an instance's icon fly from its card to the detail header. */
@Composable
internal fun Modifier.sharedInstance(id: String): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val anim = LocalAnimScope.current ?: return this
    return with(shared) { this@sharedInstance.sharedElement(rememberSharedContentState("instance-icon-$id"), anim) }
}
