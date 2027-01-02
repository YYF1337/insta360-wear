package com.insta360wear.app.core.media

import com.insta360wear.app.core.preview.*
import com.insta360wear.app.core.tools.TrackLink
import com.insta360wear.app.core.tools.DashboardStyle
import com.insta360wear.app.core.tools.TrackRef
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import java.security.MessageDigest

/** A reference to a local work, never a path supplied by a draft. */
internal data class DraftSource(
    val name: String, val bytes: Long, val modified: Long, val trim: LongRange? = null,
) {
    init {
        require(name.length in 1..255 && name.none { it == '/' || it == '\\' || it.isISOControl() } && !name.startsWith('.'))
        require(bytes > 0 && modified >= 0)
        require(trim == null || (trim.first >= 0 && trim.last > trim.first && trim.last <= Long.MAX_VALUE / 1000))
    }
    fun matches(work: LocalWork) = work.name == name && work.size == bytes && work.modified == modified
}

internal data class EditDraft(
    val sources: List<DraftSource>, val selected: Int = 0,
    val photo: PhotoEdit = PhotoEdit(), val frame: Reframe = Reframe(),
    val mute: Boolean = false, val precise: Boolean = false, val speed: Int = 1, val rotation: Int = 0,
    val activity: TrackLink? = null,
    val watermark: Watermark? = null,
    val soundtrack: Soundtrack? = null,
    val encoding: VideoEncoding = VideoEncoding.DEFAULT,
) {
    init {
        require(sources.size in 1..EditDrafts.MAX_SOURCES && selected in sources.indices)
        require(sources.map { it.name }.distinct().size == sources.size)
        require(speed in 0..3 && rotation in 0..270 && rotation % 90 == 0)
        require(photo.rotation in 0..270 && photo.rotation % 90 == 0 && photo.brightness in -60..60)
        require(photo.filter in PhotoEditor.filters.indices)
        require(!photo.crop.active && !photo.grade.active || sources.size == 1)
        require(watermark == null || sources.size == 1)
        require(soundtrack == null || (sources.size == 1 && MediaFiles.editableVideo(sources.first().name)))
        require(encoding == VideoEncoding.DEFAULT || (precise && sources.size == 1 && MediaFiles.editableVideo(sources.first().name)))
        require(sources.size == 1 || (!frame.active && !precise && sources.all { MediaFiles.editableVideo(it.name) }))
        require(activity == null || (sources.size == 1 && MediaFiles.editableVideo(sources.first().name)))
        require(frame.keys.size <= 4096 && (1 until frame.keys.size).all { frame.keys[it - 1].timeMs < frame.keys[it].timeMs })
        require(frame.keys.all { it.timeMs >= 0 && it.timeMs <= Long.MAX_VALUE / 1000 })
    }

    fun resolve(works: List<LocalWork>): List<LocalWork>? {
        val available = works.associateBy { it.name }
        return sources.map { part -> available[part.name]?.takeIf(part::matches) ?: return null }
    }

    val hasEdits get() = sources.size > 1 || sources[0].trim != null || photo != PhotoEdit() ||
        frame.active || mute || precise || speed != 1 || rotation != 0 || activity != null || watermark != null || soundtrack != null
}

/** Versioned data only. No media duplication, Java deserialization or image/codec work on the UI thread. */
internal object EditDrafts {
    const val MAX_SOURCES = 1024
    private const val MAGIC = 0x49574431 // IWD1
    private const val MAX_BYTES = 1024 * 1024
    private val layouts = listOf(Layout360.FLAT, Layout360.SPHERE, Layout360.FISHEYE, Layout360.SINGLE)
    private val sizes = listOf(FrameSize.LANDSCAPE, FrameSize.SQUARE, FrameSize.PORTRAIT)
    private val filename = Regex("""draft-[0-9]+\.iwd""")
    private val recoveryName = Regex("""auto-[0-9a-f]{64}-[0-9]+\.iwd""")
    const val RECENT_PROJECTS = 8

    data class Entry(val file: File, val modified: Long, val first: String?, val count: Int) {
        val automatic get() = recoveryName.matches(file.name)
    }

    @Synchronized
    fun list(directory: File): List<Entry> = directory.listFiles().orEmpty().asSequence()
        .filter { validFile(directory, it) }
        .map { file ->
            val header = runCatching {
                require(file.length() in 1..MAX_BYTES.toLong())
                DataInputStream(file.inputStream().buffered()).use { input ->
                    require(input.readInt() == MAGIC)
                    val count = input.readInt().also { require(it in 1..MAX_SOURCES) }
                    input.readUTF().take(255) to count
                }
            }.getOrNull()
            Entry(file, file.lastModified(), header?.first, header?.second ?: 0)
        }.sortedByDescending { it.modified }.toList()

    fun save(directory: File, value: EditDraft): File = write(directory, value, "draft-")

    /** Publish a complete generation first. A stale delete action can only target the old generation. */
    @Synchronized
    fun recoverable(directory: File, value: EditDraft): File {
        val digest = MessageDigest.getInstance("SHA-256")
        for (src in value.sources.sortedBy { it.name }) {
            digest.update("${src.name.length}:${src.name}:${src.bytes}:${src.modified}\n".toByteArray())
        }
        val prefix = "auto-" + BigInteger(1, digest.digest()).toString(16).padStart(64, '0') + "-"
        val result = write(directory, value, prefix)
        val older = directory.listFiles().orEmpty().filter {
            it != result && recoveryName.matches(it.name) && validFile(directory, it)
        }.sortedByDescending { it.lastModified() }
        var kept = 1
        for (previous in older) {
            if (previous.name.startsWith(prefix) || kept >= RECENT_PROJECTS) previous.delete() else kept++
        }
        return result
    }

    private fun write(directory: File, value: EditDraft, prefix: String): File {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        val temp = File.createTempFile(prefix, ".tmp", directory)
        try {
            DataOutputStream(temp.outputStream().buffered()).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(value.sources.size)
                for (source in value.sources) {
                    out.writeUTF(source.name)
                    out.writeLong(source.bytes)
                    out.writeLong(source.modified)
                    out.writeBoolean(source.trim != null)
                    source.trim?.let { out.writeLong(it.first); out.writeLong(it.last) }
                }
                out.writeInt(value.selected)
                with(value.photo) {
                    out.writeInt(rotation); out.writeInt(aspect); out.writeInt(filter)
                    out.writeInt(brightness); out.writeBoolean(mirror)
                }
                out.writeBoolean(value.mute); out.writeBoolean(value.precise)
                out.writeInt(value.speed); out.writeInt(value.rotation)
                with(value.frame) {
                    out.writeByte(layouts.indexOf(layout))
                    out.writeByte(sizes.indexOf(size))
                    out.writeView(view)
                    out.writeInt(keys.size)
                    for (mark in keys) {
                        out.writeLong(mark.timeMs)
                        out.writeView(mark.view)
                    }
                }
                // 0 = none, 1 = original dashboard, 2 = dashboard with explicit units and position.
                out.writeByte(when (value.activity?.style) {
                    null -> 0
                    DashboardStyle() -> 1
                    else -> 2
                })
                value.activity?.let {
                    out.writeUTF(it.ref.name)
                    out.writeLong(it.ref.bytes)
                    out.writeLong(it.ref.modified)
                    out.writeLong(it.offsetMs)
                    if (it.style != DashboardStyle()) out.writeByte(it.style.code)
                }
                if (value.photo.contrast != 0 || value.photo.saturation != 0 || value.photo.warmth != 0) {
                    out.writeByte(0x43)
                    out.writeByte(value.photo.contrast)
                    out.writeByte(value.photo.saturation)
                    out.writeByte(value.photo.warmth)
                }
                value.watermark?.let {
                    out.writeByte(0x57)
                    out.writeUTF(it.text)
                    out.writeByte(it.code)
                }
                value.soundtrack?.let {
                    out.writeByte(0x4d)
                    out.writeUTF(it.song.name)
                    out.writeLong(it.song.bytes)
                    out.writeLong(it.song.modified)
                    out.writeLong(it.song.durationMs)
                    out.writeLong(it.offsetMs)
                    out.writeByte(it.music)
                    out.writeByte(it.original)
                    out.writeBoolean(it.loop)
                    out.writeBoolean(it.fade)
                }
                with(value.photo) {
                    if (zoom != 1f || x != 0f || y != 0f) {
                        out.writeByte(0x50)
                        out.writeFloat(zoom); out.writeFloat(x); out.writeFloat(y)
                    }
                }
                if (value.encoding != VideoEncoding.DEFAULT) {
                    out.writeByte(0x56)
                    out.writeByte(value.encoding.quality.code)
                    out.writeByte(value.encoding.fps)
                }
            }
            require(temp.length() <= MAX_BYTES)
            val target = File(directory, temp.nameWithoutExtension + ".iwd")
            Files.move(temp.toPath(), target.toPath())
            return target
        } finally { temp.delete() }
    }

    fun load(directory: File, file: File): EditDraft {
        require(validFile(directory, file) && file.length() in 1..MAX_BYTES.toLong())
        return DataInputStream(file.inputStream().buffered()).use { input ->
            require(input.readInt() == MAGIC)
            val sources = List(input.readInt().also { require(it in 1..MAX_SOURCES) }) {
                DraftSource(input.readUTF(), input.readLong(), input.readLong(),
                    if (input.readBoolean()) input.readLong()..input.readLong() else null)
            }
            val selected = input.readInt()
            val photo = PhotoEdit(input.readInt(), input.readInt(), input.readInt(), input.readInt(), input.readBoolean())
            val mute = input.readBoolean()
            val precise = input.readBoolean()
            val speed = input.readInt()
            val rotation = input.readInt()
            val layout = layouts[input.readUnsignedByte()]
            val size = sizes[input.readUnsignedByte()]
            val view = input.readView()
            val keys = List(input.readInt().also { require(it in 0..4096) }) { ViewKey(input.readLong(), input.readView()) }
            val link = when (val version = input.read()) {
                -1, 0 -> null
                1, 2 -> TrackLink(TrackRef(input.readUTF(), input.readLong(), input.readLong()), input.readLong(),
                    if (version == 1) DashboardStyle() else DashboardStyle.from(input.readUnsignedByte()))
                else -> error("Invalid draft")
            }
            // Optional sections have a fixed order. Older drafts may end before any of them.
            var tag = input.read()
            val adjusted = if (tag == 0x43) {
                photo.copy(contrast = input.readByte().toInt(), saturation = input.readByte().toInt(),
                    warmth = input.readByte().toInt()).also { tag = input.read() }
            } else photo
            val watermark = if (tag == 0x57) {
                Watermark.from(input.readUTF(), input.readUnsignedByte()).also { tag = input.read() }
            } else null
            val soundtrack = if (tag == 0x4d) {
                Soundtrack(Song(input.readUTF(), input.readLong(), input.readLong(), input.readLong()),
                    input.readLong(), input.readUnsignedByte(), input.readUnsignedByte(), input.readBoolean(), input.readBoolean())
                    .also { tag = input.read() }
            } else null
            val composed = if (tag == 0x50) {
                adjusted.copy(zoom = input.readFloat(), x = input.readFloat(), y = input.readFloat())
                    .also { tag = input.read() }
            } else adjusted
            val encoding = if (tag == 0x56) {
                val code = input.readUnsignedByte()
                val quality = requireNotNull(VideoQuality.entries.firstOrNull { it.code == code })
                VideoEncoding(quality, input.readUnsignedByte()).also { tag = input.read() }
            } else VideoEncoding.DEFAULT
            require(tag == -1)
            EditDraft(sources, selected, composed, Reframe(layout, size, view, keys), mute, precise, speed, rotation, link,
                watermark, soundtrack, encoding)
        }
    }

    private fun DataOutputStream.writeView(view: Viewport) {
        require(view.yaw.isFinite() && view.pitch in -1.571f..1.571f && view.zoom in .4f..4f)
        writeFloat(view.yaw); writeFloat(view.pitch); writeFloat(view.zoom); writeBoolean(view.planet)
    }

    private fun DataInputStream.readView(): Viewport {
        val yaw = readFloat()
        val pitch = readFloat()
        val zoom = readFloat()
        require(yaw.isFinite() && pitch in -1.571f..1.571f && zoom in .4f..4f)
        return Viewport(yaw = yaw, pitch = pitch, zoom = zoom, planet = readBoolean())
    }

    private fun validFile(directory: File, file: File) =
        file.parentFile == directory && (filename.matches(file.name) || recoveryName.matches(file.name)) &&
            file.isFile && !Files.isSymbolicLink(file.toPath())

    @Synchronized
    fun delete(directory: File, entry: Entry) = validFile(directory, entry.file) &&
        entry.file.lastModified() == entry.modified && entry.file.delete()
}
