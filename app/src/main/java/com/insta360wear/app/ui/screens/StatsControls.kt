package com.insta360wear.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.withTranslation
import com.insta360wear.app.core.i18n.tr
import com.insta360wear.app.core.media.CameraClips
import com.insta360wear.app.core.preview.StatsBadge
import com.insta360wear.app.core.tools.*
import com.insta360wear.app.ui.components.*
import com.insta360wear.app.ui.theme.LocalAppPalette
import java.time.ZoneId

@Composable
internal fun StatsPreview(reading: TrackReading, style: DashboardStyle) {
    val badge = remember(style) { StatsBadge(style) }
    Canvas(Modifier.fillMaxSize()) {
        val box = style.bounds(size.width, size.height)
        val scale = box.width / StatsBadge.WIDTH
        val canvas = drawContext.canvas.nativeCanvas
        canvas.withTranslation(box.x, box.y) {
            scale(scale, scale)
            badge.draw(this, reading)
        }
    }
}

@Composable
internal fun StatsControls(
    link: TrackLink?, data: TrackTimeline?, missing: Boolean, relativeMs: Long,
    sourceName: String, trimStart: Long, trimEnd: Long, change: (TrackLink?) -> Unit,
) {
    val directory = LocalContext.current.filesDir.resolve("tracks")
    var picking by remember { mutableStateOf(false) }
    val accent = LocalAppPalette.current.accentText
    val duration = trimEnd - trimStart
    val namedTime = remember(sourceName) {
        CameraClips.captureTime(sourceName)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
    }
    fun match(timeline: TrackTimeline) = namedTime?.let { it + trimStart - timeline.startMs }
        ?.takeIf { timeline.intersects(it, duration) }
    if (picking) ActivityHistory(directory, { picking = false }) { ref, activity ->
        // Suggest alignment only when both clocks overlap. A camera clock can be years out of date.
        val style = link?.style ?: DashboardStyle()
        change(TrackLink(ref, match(activity.timeline) ?: 0L, style.copy(altitude = style.altitude && activity.timeline.hasAltitude)))
    }
    if (link == null) {
        KNavRow("GPS dashboard", "Add speed and distance from a saved activity") { picking = true }
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("GPS dashboard"), color = KText, fontSize = 14.sp, modifier = Modifier.weight(1f))
        AlbumAction("Change", accent) { picking = true }
        AlbumAction("Remove", KRed) { change(null) }
    }
    if (data == null) {
        Text(tr(if (missing) "Saved activity unavailable" else "Loading…"), color = if (missing) KRed else KDim, fontSize = 12.sp)
        return
    }
    val current = data.at(link.offsetMs + relativeMs)
    val style = link.style
    val detail = current?.let { "${style.speed(it)} ${style.speedUnit}  ·  ${style.second(it)} ${style.secondUnit}" }
        ?: tr("No GPS data at this time")
    Text(detail, color = if (current == null) KDim else accent, fontSize = 14.sp)
    val label = if (link.offsetMs < 0) "−" + preciseTime(-link.offsetMs) else preciseTime(link.offsetMs)
    Text(tr("Activity time at clip start") + "   " + label + " / " + timeLabel(data.durationMs),
        color = KText, fontSize = 12.sp, lineHeight = 17.sp)
    if (!data.intersects(link.offsetMs, duration)) Text(tr("No GPS data in this range"), color = KRed, fontSize = 12.sp)
    val minimum = (1L - duration).coerceAtMost(-1L)
    val maximum = (data.durationMs - 1L).coerceAtLeast(0)
    fun align(ms: Long) { change(link.copy(offsetMs = ms.coerceIn(minimum, maximum))) }
    Slider(value = link.offsetMs.coerceIn(minimum, maximum).toFloat(), valueRange = minimum.toFloat()..maximum.toFloat(),
        onValueChange = { align(it.toLong()) })
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        AlbumAction("−1 s", accent) { align(link.offsetMs - 1000) }
        AlbumAction("−0.1 s", accent) { align(link.offsetMs - 100) }
        AlbumAction("+0.1 s", accent) { align(link.offsetMs + 100) }
        AlbumAction("+1 s", accent) { align(link.offsetMs + 1000) }
        AlbumAction("Reset", accent) { align(0L) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        AlbumAction("−10 s", accent) { align(link.offsetMs - 10000) }
        AlbumAction("+10 s", accent) { align(link.offsetMs + 10000) }
        match(data)?.let { AlbumAction("Match clocks", accent) { align(it) } }
        AlbumAction("Start GPS here", accent, relativeMs in 0 until duration) { align(-relativeMs) }
    }
    KSectionTitle("Position")
    OptionChips(DashboardCorner.entries.associate { it.ordinal to it.label }, style.corner.ordinal, compact = true) {
        change(link.copy(style = style.copy(corner = DashboardCorner.entries[it])))
    }
    Spacer(Modifier.height(6.dp))
    OptionChips(mapOf(0 to "km/h", 1 to "mph"), if (style.miles) 1 else 0) {
        change(link.copy(style = style.copy(miles = it == 1)))
    }
    if (data.hasAltitude || style.altitude) {
        Spacer(Modifier.height(6.dp))
        OptionChips(mapOf(0 to "Distance", 1 to "Altitude"), if (style.altitude) 1 else 0) {
            change(link.copy(style = style.copy(altitude = it == 1)))
        }
    }
    Text(tr("Check the timing. Coordinates and timestamps stay out of the video."),
        color = KDim, fontSize = 12.sp, lineHeight = 16.sp)
}
