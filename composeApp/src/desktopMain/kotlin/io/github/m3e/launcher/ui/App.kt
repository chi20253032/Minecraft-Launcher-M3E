package io.github.m3e.launcher.ui

import io.github.m3e.launcher.i18n.tr

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
    LauncherTheme(seed = Color(state.settings.seedColor.toInt()), dark = state.settings.darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxSize()) {
                    WideNavigationRail(
                        header = { SkinFace(state.http, state.selectedAccount?.skinUrl, state.selectedAccount?.name ?: "?", 44.dp) },
                    ) {
                        navItems.forEach { item ->
                            WideNavigationRailItem(
                                selected = state.destination == item.dest,
                                onClick = { state.destination = item.dest; if (item.dest == Destination.INSTANCES) state.openInstanceId = null },
                                icon = { Icon(item.icon, null) },
                                label = { Text(tr(item.label)) },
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
                        AnimatedContent(
                            targetState = state.destination to state.openInstanceId,
                            transitionSpec = {
                                (fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 16 })
                                    .togetherWith(fadeOut(motion.fastEffectsSpec()))
                            },
                        ) { (dest, openId) ->
                            Box(Modifier.fillMaxSize().padding(28.dp)) {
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
                SnackbarHost(state.snackbar, Modifier.align(Alignment.BottomCenter).padding(24.dp))
            }
        }
    }
}
