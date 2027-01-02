package com.insta360wear.app.core.media

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/**
 * A camera can expose multiple lenses and a low-resolution LRV for the same recording.
 * Only pair already listed files with a complete matching timestamp, clip number and directory.
 */
internal object CameraClips {
    private val namePattern = Regex(
        """(VID|LRV)_(\d{8})_(\d{6})_(\d{2})_(\d{3,6})\.(insv|mp4|lrv)""",
        RegexOption.IGNORE_CASE,
    )
    private val dated = Regex("""^(?:VID|LRV|IMG|PRO|PANO|INSP)_(\d{8}_\d{6})(?:_|\.)""", RegexOption.IGNORE_CASE)
    private val timestamp = DateTimeFormatter.ofPattern("uuuuMMdd_HHmmss", Locale.US)
        .withResolverStyle(ResolverStyle.STRICT)

    private data class ClipId(val directory: String, val date: String, val time: String, val number: String)
    private class Parsed(val id: ClipId, val proxy: Boolean, val lens: String?)

    private fun parse(value: String): Parsed? {
        val path = value.substringBefore('?')
        val file = path.substringAfterLast('/')
        if (!file.startsWith("VID_", true) && !file.startsWith("LRV_", true)) return null
        val parts = namePattern.matchEntire(file)?.groupValues ?: return null
        val proxy = parts[1].equals("LRV", true) || parts[6].equals("lrv", true)
        return Parsed(
            ClipId(path.substringBeforeLast('/', ""), parts[2], parts[3], parts[5]), proxy,
            parts[4].takeIf { !proxy && parts[6].equals("insv", true) && (it == "00" || it == "10") },
        )
    }

    fun isProxy(name: String): Boolean {
        val file = name.substringBefore('?').substringAfterLast('/')
        return file.endsWith(".lrv", true) || file.startsWith("LRV_", true) && parse(file)?.proxy == true
    }

    fun captureTime(name: String): LocalDateTime? {
        val match = dated.find(name.substringAfterLast('/')) ?: return null
        return try {
            LocalDateTime.parse(match.groupValues[1], timestamp)
        } catch (_: DateTimeException) { null }
    }

    fun time(name: String, modified: Long?, zone: ZoneId): LocalDateTime? = captureTime(name)
        ?: modified?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }

    fun day(name: String, modified: Long?, zone: ZoneId = ZoneId.systemDefault()): String =
        time(name, modified, zone)?.toLocalDate()?.toString() ?: AlbumSearch.UNKNOWN

    class Links(val proxies: Map<String, String>, val lenses: Map<String, String>) {
        val grouped = proxies.values.toSet()
    }

    /** Parse each path once, including when two lenses share the same proxy. Discard ambiguous matches. */
    fun links(paths: List<String>, checkActive: () -> Unit = {}): Links {
        val clips = ArrayList<Pair<String, Parsed>>()
        val small = mutableMapOf<ClipId, String?>()
        val lenses = mutableMapOf<ClipId, MutableList<Pair<String, Parsed>>>()
        for ((i, path) in paths.withIndex()) {
            if (i % 64 == 0) checkActive()
            val clip = parse(path) ?: continue
            if (clip.proxy) {
                small[clip.id] = if (clip.id in small) null else path
            } else {
                val entry = path to clip
                clips.add(entry)
                if (clip.lens != null) lenses.getOrPut(clip.id) { mutableListOf() }.add(entry)
            }
        }
        val proxies = mutableMapOf<String, String>()
        for ((path, clip) in clips) small[clip.id]?.let { proxies[path] = it }
        val paired = mutableMapOf<String, String>()
        for ((i, group) in lenses.values.withIndex()) {
            if (i % 64 == 0) checkActive()
            if (group.size != 2 || group[0].second.lens == group[1].second.lens) continue
            val a = group[0].first
            val b = group[1].first
            if (captureTime(a.substringBefore('?')) == null) continue
            paired[a] = b
            paired[b] = a
        }
        return Links(proxies, paired)
    }
}
