package com.insta360wear.app.ui

import androidx.activity.compose.LocalActivity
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import com.insta360wear.app.core.media.EditorState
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
import com.insta360wear.app.ui.screens.DeviceSettingsScreen
import com.insta360wear.app.ui.screens.EditorScreen
import com.insta360wear.app.ui.theme.LocalAppPalette
import com.insta360wear.app.ui.theme.LocalIsDarkTheme

enum class Tab { Home, Album, Capture, Edit, Me }

@Composable
fun AppRoot() {
    val st by AppState.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var stackRaw by rememberSaveable { mutableStateOf("") }
    var localAlbum by rememberSaveable { mutableStateOf(false) }
    var work by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable(stateSaver = EditorState.names) { mutableStateOf(emptyList<String>()) }
    val holder = rememberSaveableStateHolder()
    val route = stackRaw.substringAfterLast('>')
    fun push(name: String) { stackRaw = if (stackRaw.isEmpty()) name else "$stackRaw>$name" }
    fun pop() { stackRaw = stackRaw.substringBeforeLast('>', "") }
    fun openCapture() {
        push(if (st.connected) "capture" else "discoverCapture")
    }
    fun album(local: Boolean, selected: String? = null) {
        localAlbum = local
        work = selected
        stackRaw = ""
        tab = Tab.Album
    }
    fun edit(names: List<String>) {
        holder.removeState(Tab.Edit.name)
        editing = names
        work = null
        stackRaw = ""
        tab = Tab.Edit
    }
    BackHandler(enabled = route.isNotEmpty() || tab != Tab.Home) {
        if (route.isNotEmpty()) pop() else tab = Tab.Home
    }
    val pal = LocalAppPalette.current
    val dark = route == "capture" || (route.isEmpty() && tab == Tab.Album)
    val view = LocalView.current
    val activity = LocalActivity.current
    val height = if (com.insta360wear.app.ui.components.narrowScreen(240)) 50.dp else 58.dp
    SideEffect {
        val window = activity?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark && !pal.dark
            isAppearanceLightNavigationBars = !dark && !pal.dark
        }
    }

    Box(Modifier.fillMaxSize().background(if (dark) Color.Black else pal.pageBg).navigationBarsPadding()) {
        when (route) {
            "" -> {
                Box(Modifier.fillMaxSize().padding(bottom = height)) {
                    holder.SaveableStateProvider(tab.name) {
                        when (tab) {
                            Tab.Home -> HomeScreen(
                                onOpenCapture = { openCapture() },
                                onOpenAlbum = { name -> album(true, name) },
                                onOpenDevice = { push("device") },
                                onOpenDiscovery = { push("discover") },
                                onEdit = { edit(listOf(it)) },
                            )
                            Tab.Album -> AlbumScreen(
                                initialLocal = localAlbum, initialWork = work,
                                onSource = { localAlbum = it }, onConsumed = { work = null },
                                onOpenDiscovery = { push("discover") }, onEdit = { edit(it) },
                                onLocalCopy = { album(true, it) },
                            )
                            Tab.Edit -> EditorScreen(editing, onClips = { editing = it }, onAlbum = { album(true, it) })
                            Tab.Me -> MeScreen { push(if (it == "connect") "device" else it) }
                            Tab.Capture -> Unit
                        }
                    }
                }
                WearBottomBar(
                    current = tab, connected = st.connected, height = height,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    onSelect = {
                        if (it == Tab.Album && tab != it) localAlbum = !st.wifi
                        tab = it
                    },
                    onCenterShutter = { openCapture() },
                )
            }
            "capture" -> CaptureScreen(onExit = { pop() }, onOpenAlbum = { album(!st.wifi) })
            else -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
                when (route) {
                    "discover", "discoverCapture" -> CameraDiscoveryScreen(
                        onBack = { pop() },
                        onConnected = {
                            pop()
                            if (route == "discoverCapture") push("capture")
                            if (tab == Tab.Album && st.wifi) localAlbum = false
                        },
                    )
                    "device", "devInfo" -> DeviceScreen({ pop() }, { push("discover") }, { push("devSettings") })
                    "devSettings" -> DeviceSettingsScreen({ pop() }, { push("discover") })
                    "about" -> AboutScreen { pop() }
                    "gpsStats" -> GpsStatsScreen { pop() }
                    "accessories" -> BleScanScreen { pop() }
                    "level" -> LevelGaugeScreen { pop() }
                }
            }
        }
    }
}

@Composable
private fun WearBottomBar(
    current: Tab,
    connected: Boolean,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onSelect: (Tab) -> Unit,
    onCenterShutter: () -> Unit,
) {
    val dark = current == Tab.Album || LocalIsDarkTheme.current
    val barBg = if (dark) Color.Black else Color.White
    val labelColor = if (dark) Color.White else Color(0xFF000000)
    val selectedTint = LocalAppPalette.current.accentText

    Box(modifier.fillMaxWidth().height(height).background(barBg)) {
        Row(
            Modifier.fillMaxWidth().height(height).padding(horizontal = 8.dp),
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
            Spacer(Modifier.width(if (height < 56.dp) 42.dp else 64.dp))
            TabItemSlot(
                label = "Edit",
                selRes = R.drawable.oi_tab_edit_sel,
                normRes = R.drawable.oi_tab_edit_norm,
                darkSelRes = R.drawable.oi_tab_edit_sel_dark,
                darkNormRes = R.drawable.oi_tab_edit_norm_dark,
                selected = current == Tab.Edit,
                dark = dark,
                labelColor = labelColor,
                selectedTint = selectedTint,
                onClick = { onSelect(Tab.Edit) },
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
            modifier = Modifier.align(Alignment.Center).size(if (height < 56.dp) 40.dp else 46.dp),
            onClick = onCenterShutter,
            scaleDown = 0.92f,
        ) {
            Image(
                painter = painterResource(id = if (connected) R.drawable.oi_main_shutter_conn else R.drawable.oi_main_shutter_unconn),
                contentDescription = tr("Capture"),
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
    val tintable = label == "Me"
    Column(
        modifier = modifier.height(56.dp).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { onClick() }.padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(id = res),
            contentDescription = null,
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
