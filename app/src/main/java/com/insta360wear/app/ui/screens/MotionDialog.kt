package com.insta360wear.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.insta360wear.app.core.camera.attempt
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.LocalWork
import com.insta360wear.app.core.media.VideoClip
import com.insta360wear.app.core.media.VideoTracker
import com.insta360wear.app.core.preview.*
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Operate on a private playhead and a tentative path. Only Apply changes the edit. */
@Composable
internal fun MotionDialog(
    work: LocalWork, frame: Reframe, start: Long, end: Long, position: Long,
    close: () -> Unit, grade: ColorGrade = ColorGrade.NONE, apply: (Reframe, Long) -> Unit,
) {
    val head = remember { Playhead().also { it.position = position.takeIf { ms -> ms in start..end - 500 } ?: start } }
    var aim by remember { mutableStateOf(frame.copy(keys = emptyList())) }
    var path by remember { mutableStateOf<MotionPath?>(null) }
    var review by remember { mutableStateOf<Reframe?>(null) }
    var request by remember { mutableStateOf<VideoClip?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    val clip = request
    val current = path
    val pending = review

    fun preview(candidate: MotionPath) {
        val next = attempt { candidate.addTo(frame) }.getOrNull()
        if (next == null) {
            error = "Too many keyframes"
            return
        }
        path = candidate
        review = next
        head.seek(candidate.start)
        error = ""
    }

    if (clip != null) LaunchedEffect(clip) {
        val seed = aim
        attempt {
            withContext(Dispatchers.Default) {
                VideoTracker.track(clip, seed) { progress = it }
            }
        }.onSuccess { preview(it) }.onFailure {
            error = if (it.message == "Subject lost. Try a clearer target.") it.message.orEmpty()
                else "Tracking unavailable for this clip"
        }
        request = null
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Insta360WearTheme(true) {
            KeepAwake(clip != null)
            BoxWithConstraints(Modifier.fillMaxSize().background(KBg).systemBarsPadding()) {
                val compact = maxHeight < 350.dp
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(46.dp).background(KPanel).padding(horizontal = 6.dp),
                        contentAlignment = Alignment.CenterStart) {
                        AlbumAction("Cancel", KText, click = close)
                        if (current == null) {
                            Text(tr("Auto motion"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = KText,
                                modifier = Modifier.align(Alignment.Center).padding(horizontal = 64.dp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else Row(Modifier.align(Alignment.CenterEnd)) {
                            AlbumAction("Retry", KText, !head.playing) {
                                head.seek(current.start)
                                review = null
                                path = null
                            }
                            AlbumAction("Apply", KAccent) { apply(current.addTo(frame), current.start) }
                        }
                    }
                    if (clip != null) {
                        Column(Modifier.fillMaxWidth().weight(1f).padding(16.dp),
                            verticalArrangement = Arrangement.Center) {
                            Text(tr("Tracking subject") + "  $progress%", color = KText, fontSize = 15.sp)
                            Spacer(Modifier.height(12.dp))
                            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth(),
                                color = KAccent)
                        }
                    } else {
                        key(current) {
                            VideoPlayer(AlbumItem.Local(work), Modifier.fillMaxWidth().weight(1f), head, pending ?: aim,
                                { if (current == null) aim = it else review = it },
                                trim = if (current == null) start..end else current.start..current.end,
                                editing = true, targeting = current == null && !aim.view.planet, lockView = current != null,
                                grade = grade)
                        }
                        Column(Modifier.fillMaxWidth().heightIn(max = if (compact) 103.dp else 145.dp)
                            .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp)) {
                            if (current != null) {
                                Text(preciseTime(current.start) + " – " + preciseTime(current.end) + "    ◆ " + current.keys.size,
                                    color = KAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                if (current.lost) Text(tr("Subject lost. Kept the matched section."), color = KRed, fontSize = 12.sp)
                                Text(tr("Tap to preview. Apply replaces keyframes in this range only."),
                                    color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                            } else {
                                val canStart = head.ready && !head.playing && head.position in start..end - 500 && !head.fallback
                                val enabled = head.ready && !head.playing && !head.fallback
                                if (error.isNotBlank()) Text(tr(error), color = KRed, fontSize = 12.sp, lineHeight = 16.sp)
                                if (!aim.view.planet) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    AlbumAction("Track subject", KAccent, canStart) {
                                        progress = 0
                                        error = ""
                                        request = VideoClip(work.file, head.position, minOf(head.position + VideoTracker.MAX_MS, end))
                                    }
                                    AlbumAction("−", KText, enabled) { aim = aim.move(0f, 0f, .8f, 1) }
                                    AlbumAction("+", KText, enabled) { aim = aim.move(0f, 0f, 1.25f, 1) }
                                    AlbumAction("Reset", KText, enabled) { aim = aim.copy(view = Viewport()) }
                                }
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    AlbumAction("Back to in point", KText, enabled) { head.seek(start) }
                                    for (preset in MotionPreset.entries.filter { it.available(aim) }) {
                                        AlbumAction(preset.label, KAccent, canStart) {
                                            preview(preset.path(aim, head.position, end))
                                        }
                                    }
                                }
                                val hint = when {
                                    head.fallback -> "Projection unavailable"
                                    head.playing -> "Pause to choose a starting frame"
                                    head.ready && !canStart -> "Choose a point at least 0.5 s before the end"
                                    aim.view.planet -> "Moves run from here to the end of the trim."
                                    else -> "Drag a distinct detail into the box. Track up to 15 s or choose a move to the end."
                                }
                                Text(tr(hint), color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
