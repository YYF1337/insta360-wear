package com.insta360wear.app.core.tools

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.io.FilterInputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.time.OffsetDateTime
import java.time.Instant

internal data class SavedActivity(val stats: TrackStats, val route: TrackGeometry?, val timeline: TrackTimeline)

/** The library contains normalized, app-written GPX only. An import never retains the original XML. */
internal object TrackArchive {
    private fun reference(file: File): TrackRef? {
        if (!TrackRef.pattern.matches(file.name) || !file.isFile || Files.isSymbolicLink(file.toPath())) return null
        val size = file.length()
        if (size !in 1..TrackRef.MAX_BYTES) return null
        return TrackRef(file.name, size, file.lastModified())
    }

    fun list(directory: File) = directory.listFiles().orEmpty().mapNotNull(::reference).sortedByDescending { it.modified }

    fun file(directory: File, ref: TrackRef): File {
        val result = directory.resolve(ref.name)
        require(reference(result) == ref) { "Saved activity unavailable" }
        return result
    }

    fun delete(directory: File, ref: TrackRef) = file(directory, ref).delete()

    fun read(directory: File, ref: TrackRef): SavedActivity {
        val samples = mutableListOf<TrackSample>()
        val track = file(directory, ref).inputStream().use { parse(it, importing = false, samples) }
        check(samples.isNotEmpty()) { "Saved activity unavailable" }
        return SavedActivity(track.stats, track.route(), TrackTimeline(samples))
    }

    fun importGpx(directory: File, source: InputStream): TrackRef {
        val track = parse(source, importing = true)
        require(track.stats.samples >= 2) { "No timed GPS track found" }
        return requireNotNull(reference(save(directory, track)))
    }

    private class LimitedInput(source: InputStream) : FilterInputStream(source) {
        private var left = TrackRef.MAX_BYTES
        override fun read(): Int = super.read().also { if (it != -1) check(--left >= 0) }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, minOf(len, left.toInt() + 1))
            if (n > 0) { left -= n; check(left >= 0) }
            return n
        }
    }

    private fun parse(source: InputStream, importing: Boolean, samples: MutableList<TrackSample>? = null): GpxTrack {
        val track = GpxTrack()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(LimitedInput(source).buffered(), "UTF-8")
        val parents = arrayOfNulls<String>(17)
        var rootNamespace = ""
        var closedRoot = false
        var first = true
        var count = 0
        var lat = 0.0
        var lon = 0.0
        var elevation: Double? = null
        var speed: Float? = null
        var accuracy = 3f
        var time = 0L
        var previous = 0L
        var point = false
        while (true) {
            val event = parser.nextToken()
            val depth = parser.depth
            require(depth in parents.indices)
            when (event) {
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.DOCDECL -> error("Invalid track")
                XmlPullParser.START_TAG -> {
                    require(!closedRoot)
                    val name = parser.name
                    if (depth == 1) {
                        require(name == "gpx")
                        rootNamespace = parser.namespace.orEmpty()
                        require(rootNamespace in listOf("", "http://www.topografix.com/GPX/1/0", "http://www.topografix.com/GPX/1/1"))
                        require(importing || parser.getAttributeValue(null, "creator") == "Insta360 Wear")
                    }
                    val standard = parser.namespace.orEmpty() == rootNamespace
                    parents[depth] = if (standard) name else null
                    when {
                        depth == 3 && parents[2] == "trk" && parents[3] == "trkseg" -> {
                            track.newSegment()
                            first = true
                        }
                        depth == 4 && parents[2] == "trk" && parents[3] == "trkseg" && parents[4] == "trkpt" -> {
                            require(++count <= 36000)
                            lat = parser.getAttributeValue(null, "lat").toDouble()
                            lon = parser.getAttributeValue(null, "lon").toDouble()
                            require(lat in -90.0..90.0 && lon in -180.0..180.0)
                            elevation = null
                            speed = null
                            accuracy = 3f
                            time = 0L
                            point = true
                        }
                        point && depth == 5 && standard && name == "time" -> {
                            val text = parser.nextText().trim()
                            require(text.length in 10..64)
                            time = if (text.endsWith('Z')) Instant.parse(text).toEpochMilli()
                                else OffsetDateTime.parse(text).toInstant().toEpochMilli()
                        }
                        point && depth == 5 && standard && name == "ele" ->
                            elevation = parser.nextText().trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                        point && ((depth == 5 && standard) || (depth in 6..7 && parents[5] == "extensions")) -> when (name) {
                            "speed" -> speed = parser.nextText().trim().toFloatOrNull()?.takeIf { it in 0f..110f }
                            "accuracy" -> accuracy = parser.nextText().trim().toFloatOrNull()?.takeIf { it in .1f..50f } ?: 3f
                        }
                    }
                }
                XmlPullParser.END_TAG -> if (depth == 1) {
                    require(parser.name == "gpx")
                    closedRoot = true
                } else if (point && depth == 4 && parser.name == "trkpt") {
                    point = false
                    if (time <= previous || !track.add(Fix(lat, lon, elevation, accuracy, time, time, speed))) continue
                    if (samples != null) {
                        val reading = TrackReading(track.stats.speedKmh, track.stats.distanceM, elevation)
                        samples += TrackSample(time, reading, first || time - previous > 60000L)
                    }
                    previous = time
                    first = false
                }
            }
        }
        require(closedRoot && !point)
        return track
    }

    fun save(directory: File, saved: GpxTrack): File {
        require(saved.stats.samples > 0)
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        val temp = File.createTempFile(".activity-", ".tmp", directory)
        try {
            temp.bufferedWriter().use { saved.writeGpx(it) }
            val name = "Track_${saved.stats.latest?.timeMs}"
            for (index in 0..999) {
                val file = File(directory, if (index == 0) "$name.gpx" else "$name ($index).gpx")
                try {
                    Files.move(temp.toPath(), file.toPath())
                    return file
                } catch (_: FileAlreadyExistsException) {
                    if (identical(file, temp)) return file
                }
            }
            error("Too many duplicate names")
        } finally { temp.delete() }
    }

    private fun identical(a: File, b: File): Boolean {
        if (a.length() != b.length()) return false
        a.bufferedReader().use { first ->
            b.bufferedReader().use { second ->
                while (true) {
                    val line = first.readLine()
                    if (line != second.readLine()) return false
                    if (line == null) return true
                }
            }
        }
    }
}
