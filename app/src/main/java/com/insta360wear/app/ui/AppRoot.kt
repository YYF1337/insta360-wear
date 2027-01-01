package com.insta360wear.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.insta360wear.app.R
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.ui.components.OColors
import com.insta360wear.app.ui.components.PressBox
import com.insta360wear.app.ui.screens.AboutScreen
import com.insta360wear.app.ui.screens.BleScanScreen
import com.insta360wear.app.ui.screens.CameraDiscoveryScreen
import com.insta360wear.app.ui.screens.GpsStatsScreen
import com.insta360wear.app.ui.screens.LevelGaugeScreen
import com.insta360wear.app.ui.screens.AlbumScreen
import com.insta360wear.app.ui.screens.CaptureScreen
import com.insta360wear.app.ui.screens.DeviceScreen
import com.insta360wear.app.ui.screens.HomeScreen
import com.insta360wear.app.ui.screens.MeScreen
import com.insta360wear.app.ui.screens.PlaceholderScreen
import com.insta360wear.app.ui.theme.LocalAppPalette
import com.insta360wear.app.ui.theme.LocalIsDarkTheme

enum class Tab(val label: String) {
    Home("Home"),
    Album("Album"),
    Capture(""),
    Device("Device"),
    Me("Me"),
}

@Composable
fun AppRoot() {
    val st by AppState.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var lastMainTab by remember { mutableStateOf(Tab.Home) }
    var stackRaw by rememberSaveable { mutableStateOf("") }
    val stack = remember(stackRaw) { stackRaw.split(">").filter { it.isNotBlank() } }
    val sub = stack.lastOrNull() ?: ""
    var captureOpen by rememberSaveable { mutableStateOf(false) }

    fun push(route: String) { stackRaw = (stack + route).joinToString(">") }
    fun pop() { stackRaw = stack.dropLast(1).joinToString(">") }
    fun openDiscovery() { push("discover") }
    fun openCapture() {
        if (!AppState.state.value.connected) { push("discover"); return }
        if (tab != Tab.Capture) lastMainTab = tab
        captureOpen = true
    }

    BackHandler(enabled = captureOpen || stack.isNotEmpty() || tab != Tab.Home) {
        when {
            captureOpen -> { captureOpen = false; tab = lastMainTab }
            stack.isNotEmpty() -> pop()
            else -> tab = Tab.Home
        }
    }

    val showBottomBar = !captureOpen && stack.isEmpty()
    val pal = LocalAppPalette.current
    val isDark = LocalIsDarkTheme.current
    val rootBg = when {
        captureOpen -> Color.Black
        stack.isNotEmpty() -> pal.pageBg
        tab == Tab.Album -> Color.Black
        tab == Tab.Me -> pal.groupBg
        else -> if (isDark) pal.pageBg else Color.White
    }
    // Capture and Album are always dark surfaces regardless of the app theme, so the
    // system bar icons must follow the actual background to stay visible.
    val darkSurface = captureOpen || (stack.isEmpty() && tab == Tab.Album) || isDark
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkSurface
            isAppearanceLightNavigationBars = !darkSurface
        }
    }

    Box(Modifier.fillMaxSize().background(rootBg)) {
        Box(Modifier.fillMaxSize().then(if (showBottomBar) Modifier.padding(bottom = 70.dp) else Modifier)) {
            when (tab) {
                Tab.Home -> HomeScreen(
                    onOpenCapture = { openCapture() },
                    onOpenAlbum = { tab = Tab.Album },
                    onOpenDevice = { tab = Tab.Device },
                    onOpenDiscovery = { openDiscovery() },
                )
                Tab.Album -> AlbumScreen(onOpenDiscovery = { openDiscovery() })
                Tab.Device -> DeviceScreen(onBack = { tab = Tab.Home }, onOpenDiscovery = { openDiscovery() })
                Tab.Me -> MeScreen(onOpen = { route ->
                    if (route == "connect") { tab = Tab.Device } else push(route)
                })
                Tab.Capture -> Box(Modifier.fillMaxSize())
            }
        }

        if (showBottomBar) {
            WearBottomBar(
                current = tab,
                connected = st.connected,
                modifier = Modifier.align(Alignment.BottomCenter),
                onSelect = { t -> tab = t },
                onCenterShutter = { openCapture() },
            )
        }

        if (captureOpen) {
            CaptureScreen(
                onExit = { captureOpen = false; tab = lastMainTab },
                onOpenAlbum = { captureOpen = false; tab = Tab.Album; lastMainTab = Tab.Album },
            )
        }

        if (stack.isNotEmpty()) {
            Box(Modifier.fillMaxSize().background(pal.pageBg).statusBarsPadding().navigationBarsPadding()) {
                when (sub) {
                    "about" -> AboutScreen(onBack = { pop() })
                    "discover" -> CameraDiscoveryScreen(onBack = { pop() })
                    "gpsStats" -> GpsStatsScreen(onBack = { pop() })
                    "accessories" -> BleScanScreen(onBack = { pop() })
                    "level" -> LevelGaugeScreen(onBack = { pop() })
                    "devSettings" -> PlaceholderScreen("Device Settings", onBack = { pop() })
                    "devInfo" -> PlaceholderScreen("Device information", onBack = { pop() })
                    else -> PlaceholderScreen(sub, onBack = { pop() })
                }
            }
        }
    }
}

/**
 * Bottom bar geometry mirrors the Lite layout: 70dp height, 8dp horizontal
 * padding, equal-weight tab slots and a centered 46dp shutter button.
 */
@Composable
private fun WearBottomBar(
    current: Tab,
    connected: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (Tab) -> Unit,
    onCenterShutter: () -> Unit,
) {
    val dark = current == Tab.Album || LocalIsDarkTheme.current
    val barBg = if (dark) Color.Black else Color.White
    val labelColor = if (dark) Color.White else Color(0xFF000000)
    val selectedTint = LocalAppPalette.current.accentText

    Box(modifier.fillMaxWidth().height(70.dp).background(barBg)) {
        Row(
            Modifier.fillMaxWidth().height(70.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            TabItemSlot(
                label = "Home",
                selRes = R.drawable.oi_tab_home_sel,
                normRes = R.drawable.oi_tab_home_norm,
                darkSelRes = R.drawable.oi_tab_home_sel_dark,
                darkNormRes = R.drawable.oi_tab_home_norm_dark,
                selected = current == Tab.Home,
                dark = dark,
                labelColor = labelColor,
                selectedTint = selectedTint,
                onClick = { onSelect(Tab.Home) },
                modifier = Modifier.weight(1f),
            )
            TabItemSlot(
                label = "Album",
                selRes = R.drawable.oi_tab_album_sel,
                normRes = R.drawable.oi_tab_album_norm,
                darkSelRes = R.drawable.oi_tab_album_sel_dark,
                darkNormRes = R.drawable.oi_tab_album_norm_dark,
                selected = current == Tab.Album,
                dark = dark,
                labelColor = labelColor,
                selectedTint = selectedTint,
                onClick = { onSelect(Tab.Album) },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(78.dp))
            TabItemSlot(
                label = "Device",
                selRes = R.drawable.oi_me_dev_settings,
                normRes = R.drawable.oi_me_dev_settings,
                darkSelRes = R.drawable.oi_me_dev_settings,
                darkNormRes = R.drawable.oi_me_dev_settings,
                selected = current == Tab.Device,
                dark = dark,
                labelColor = labelColor,
                selectedTint = selectedTint,
                onClick = { onSelect(Tab.Device) },
                modifier = Modifier.weight(1f),
            )
            TabItemSlot(
                label = "Me",
                selRes = R.drawable.oi_tab_me_sel,
                normRes = R.drawable.oi_tab_me_norm,
                darkSelRes = R.drawable.oi_tab_me_norm,
                darkNormRes = R.drawable.oi_tab_me_norm,
                selected = current == Tab.Me,
                dark = dark,
                labelColor = labelColor,
                selectedTint = selectedTint,
                onClick = { onSelect(Tab.Me) },
                modifier = Modifier.weight(1f),
            )
        }

        PressBox(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(46.dp),
            onClick = onCenterShutter,
            scaleDown = 0.92f,
        ) {
            Image(
                painter = painterResource(id = if (connected) R.drawable.oi_main_shutter_conn else R.drawable.oi_main_shutter_unconn),
                contentDescription = "Capture",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun TabItemSlot(
    label: String,
    selRes: Int,
    normRes: Int,
    darkSelRes: Int,
    darkNormRes: Int,
    selected: Boolean,
    dark: Boolean,
    labelColor: Color,
    selectedTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val res = if (dark) (if (selected) darkSelRes else darkNormRes) else (if (selected) selRes else normRes)
    val tintable = label == "Me" || label == "Device"
    Column(
        modifier = modifier.height(56.dp).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { onClick() }.padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(id = res),
            contentDescription = label,
            modifier = Modifier.size(26.dp),
            contentScale = ContentScale.Fit,
            colorFilter = if (tintable) {
                ColorFilter.tint(
                    when {
                        dark && selected -> OColors.Yellow
                        dark -> Color.White
                        selected -> selectedTint
                        else -> OColors.TextMain
                    },
                )
            } else null,
        )
        Text(
            text = tr(label),
            color = labelColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            lineHeight = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
