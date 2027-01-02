package com.insta360wear.app.core.media

import com.insta360wear.app.core.preview.*
import com.insta360wear.app.core.tools.TrackLink
import com.insta360wear.app.core.tools.TrackRef
import com.insta360wear.app.core.tools.DashboardStyle
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EditDraftTest {
    @get:Rule val temp = TemporaryFolder()
    private val source = DraftSource("原片.mp4", 2456789, 1754600000000L, 100L..2100L)

    @Test fun qualityAndFpsLoadWithCropsAndRejectTruncatedOrUnsupportedProfiles() {
        val plain = EditDraft(listOf(source), precise = true, photo = PhotoEdit(aspect = 1, zoom = 1.6f))
        val before = EditDrafts.save(temp.root, plain).readBytes()
        for (quality in VideoQuality.entries) for (fps in listOf(24, 25, 30)) {
            val draft = plain.copy(encoding = VideoEncoding(quality, fps))
            val file = EditDrafts.save(temp.root, draft)
            assertEquals(draft, EditDrafts.load(temp.root, file))
            assertArrayEquals(before, file.readBytes().copyOf(before.size))
            if (draft.encoding == VideoEncoding.DEFAULT) assertEquals(before.size.toLong(), file.length())
            else assertEquals(before.size + 3L, file.length())
        }
        val file = EditDrafts.save(temp.root, plain)
        for (tail in listOf(byteArrayOf(86), byteArrayOf(86, 1), byteArrayOf(86, 1, 12), byteArrayOf(86, 4, 30))) {
            file.writeBytes(before + tail)
            assertTrue(runCatching { EditDrafts.load(temp.root, file) }.isFailure)
        }
        val custom = VideoEncoding(VideoQuality.COMPACT, 25)
        assertThrows(IllegalArgumentException::class.java) { plain.copy(precise = false, encoding = custom) }
        assertThrows(IllegalArgumentException::class.java) { plain.copy(sources = listOf(source.copy(name = "1.jpg")), encoding = custom) }
        assertEquals(1_500_000L, custom.videoBytes(20_000, 2f))
        assertEquals(16_000_000L, VideoEncoding(VideoQuality.HIGH).videoBytes(8_000, .5f))
    }

    @Test fun cropExtensionFollowsOtherEditsAndOldFilesOpenAtTheirOriginalPosition() {
        val song = Soundtrack(Song("sound-91_Beat.sound", 1067, 81500, 3000), 500, 60, 40)
        val crop = FlatCrop(5, 2.4f, -.375f, 1f)
        for (rich in listOf(false, true)) {
            val draft = EditDraft(listOf(source), photo = PhotoEdit(warmth = if (rich) -20 else 0).withCrop(crop),
                watermark = if (rich) Watermark("City") else null, soundtrack = if (rich) song else null)
            val file = EditDrafts.save(temp.root, draft)
            assertEquals(draft, EditDrafts.load(temp.root, file))
            val raw = file.readBytes()
            val old = raw.copyOf(raw.size - 13)
            file.writeBytes(old)
            assertEquals(draft.copy(photo = draft.photo.withCrop(FlatCrop(5))), EditDrafts.load(temp.root, file))
            for (bytes in listOf(raw.copyOf(raw.size - 1), old + 0x44.toByte(), raw + 0x44.toByte(),
                    raw.copyOf().apply { this[size - 4] = 0x7f })) {
                file.writeBytes(bytes)
                assertTrue(runCatching { EditDrafts.load(temp.root, file) }.isFailure)
            }
            assertThrows(IllegalArgumentException::class.java) {
                draft.copy(sources = listOf(source, source.copy(name = "third.mp4")))
            }
            val history = EditHistory(draft.copy(photo = PhotoEdit()))
            assertTrue(history.record(draft, 700))
            assertEquals(PhotoEdit(), history.undo()!!.photo)
            assertFalse(history.canUndo)
            assertEquals(draft, history.redo())
        }
    }

    @Test fun soundMixWithOrWithoutOlderExtensionsRoundTripsAndRejectsMissingBytes() {
        val song = Song("sound-9109_夜景.sound", 154349, 13000000, 8000)
        val mix = Soundtrack(song, 2500, 67, 15, false, false)
        for (caption in listOf(null, Watermark("City"))) for (color in listOf(0, 15)) {
            val draft = EditDraft(listOf(source), watermark = caption, photo = PhotoEdit(warmth = color), soundtrack = mix)
            val file = EditDrafts.save(temp.root, draft)
            assertEquals(draft, EditDrafts.load(temp.root, file))
            file.writeBytes(file.readBytes().dropLast(1).toByteArray())
            assertTrue(runCatching { EditDrafts.load(temp.root, file) }.isFailure)
        }
        assertThrows(IllegalArgumentException::class.java) { mix.copy(music = 101) }
        assertThrows(IllegalArgumentException::class.java) { song.copy(name = "sound-92_../file.sound") }
        assertThrows(IllegalArgumentException::class.java) { mix.copy(offsetMs = 7501) }
        assertThrows(IllegalArgumentException::class.java) { EditDraft(listOf(source.copy(name = "x.jpg")), soundtrack = mix) }
    }

    @Test fun mixingTimeUsesTheChosenStartAndFadesAtTheActualEnd() {
        val song = Song("sound-91_Beat.sound", 154349, 13000000, 3000)
        val mix = Soundtrack(song, 1000, 80, 10)
        assertEquals("Beat", song.label)
        assertEquals(1999L, mix.musicTime(2999))
        assertEquals(1000L, mix.musicTime(4000))
        assertEquals(.4f, mix.gain(500, 4000), .001f)
        assertEquals(.8f, mix.gain(1500, 4000), .001f)
        assertEquals(.4f, mix.gain(3500, 4000), .001f)
        val once = mix.copy(loop = false)
        assertNull(once.musicTime(2000))
        assertEquals(.4f, once.gain(1500, 4000), .001f)
        assertEquals(0f, once.gain(2000, 4000), .001f)
        assertEquals(.8f, once.copy(fade = false).gain(0, 4000), .001f)
    }

    @Test fun watermarkRoundTripsWithOrWithoutColorsAndDoesNotObscureDashboard() {
        for (code in 0..15) {
            val mark = Watermark.from("骑行  ✨🚴", code)
            assertEquals(code, mark.code)
            val draft = EditDraft(listOf(source), photo = PhotoEdit(warmth = if (code % 2 == 0) 0 else 55), watermark = mark)
            val file = EditDrafts.save(temp.root, draft)
            assertEquals(draft, EditDrafts.load(temp.root, file))
            file.writeBytes(file.readBytes().dropLast(1).toByteArray())
            assertTrue(runCatching { EditDrafts.load(temp.root, file) }.isFailure)
            for (format in FrameSize.entries) for (pos in 0..3) for (ratio in listOf(1f, 8f, 25f)) {
                val w = format.width.toFloat()
                val h = format.height.toFloat()
                val dashboard = DashboardStyle.from(pos)
                val stats = dashboard.bounds(w, h)
                val label = mark.bounds(w, h, ratio, dashboard)
                assertTrue(label.x > 0 && label.x + label.width < w && label.y > 0 && label.y + label.height < h)
                assertTrue(label.x + label.width < stats.x || stats.x + stats.width < label.x ||
                    label.y + label.height < stats.y || stats.y + stats.height < label.y)
            }
        }
        assertTrue(Watermark.valid("🚴".repeat(36)))
        for (bad in listOf("", " ", "\n", "1\u202e2", "\ud800", "🚴".repeat(37))) {
            assertThrows(IllegalArgumentException::class.java) { Watermark(bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { Watermark.from("X", 16) }
    }

    @Test fun optionalColorExtensionKeepsOldDraftsReadableAndRejectsPartialValues() {
        val colors = ColorGrade(4, -33, -40, 90, 60)
        val draft = EditDraft(listOf(source), photo = PhotoEdit().withGrade(colors))
        val file = EditDrafts.save(temp.root, draft)
        assertEquals(colors, EditDrafts.load(temp.root, file).photo.grade)
        val full = file.readBytes()
        val old = full.copyOf(full.size - 4)
        file.writeBytes(old)
        assertEquals(ColorGrade(4, -33), EditDrafts.load(temp.root, file).photo.grade)
        file.writeBytes(old.copyOf(old.size - 1))
        assertEquals(ColorGrade(4, -33), EditDrafts.load(temp.root, file).photo.grade)
        for (invalid in listOf(full.copyOf(full.size - 1), full.copyOf().apply { this[lastIndex] = 61 })) {
            file.writeBytes(invalid)
            assertTrue(runCatching { EditDrafts.load(temp.root, file) }.isFailure)
        }
        assertThrows(IllegalArgumentException::class.java) { draft.copy(sources = listOf(source, source.copy(name = "two.mp4"))) }
    }

    @Test fun framePathTrimPhotoAndSelectionsRoundTrip() {
        val first = Reframe(Layout360.SPHERE, FrameSize.PORTRAIT, Viewport(yaw = 1.8f)).withKey(100)
        val frame = first.copy(view = Viewport(yaw = -1f, pitch = -.3f, zoom = 2f, planet = true)).withKey(1600)
        val video = EditDraft(listOf(source), frame = frame, mute = true, precise = true, speed = 3,
            activity = TrackLink(TrackRef("Track_1770010000.gpx", 1024L, 1000L), 5400))
        val still = EditDraft(listOf(source.copy(name = "照片.jpg", trim = null)), photo = PhotoEdit(270, 3, 2, -20, true))
        val multi = EditDraft(listOf(source, source.copy(name = "second.lrv")), 1, rotation = 90)
        val imperial = video.copy(activity = video.activity!!.copy(offsetMs = -1200, style = DashboardStyle.from(15)))
        for (draft in listOf(video, still, multi, imperial)) {
            val file = EditDrafts.save(temp.root, draft)
            assertTrue(file.length() < 512)
            assertEquals(draft, EditDrafts.load(temp.root, file))
        }
        assertEquals(4, EditDrafts.list(temp.root).size)
    }

    @Test fun fileNamesAloneNeverResolveAndDeletingADraftPreservesMedia() {
        val media = temp.newFile(source.name)
        val work = LocalWork(media, source.bytes, source.modified, false)
        val draft = EditDraft(listOf(source))
        assertEquals(listOf(work), draft.resolve(listOf(work)))
        assertNull(draft.resolve(listOf(work.copy(modified = source.modified + 1))))
        assertNull(draft.resolve(listOf(work.copy(size = 42))))
        assertNull(draft.resolve(emptyList()))
        EditDrafts.save(temp.root, draft)
        val entry = EditDrafts.list(temp.root).single()
        assertFalse(EditDrafts.delete(temp.root, entry.copy(file = media)))
        assertTrue(EditDrafts.delete(temp.root, entry))
        assertTrue(media.exists())
        assertFalse(entry.file.exists())
    }

    @Test fun saveRecoveryBeforeReplacingThePreviousGenerationAndNeverTouchManualDrafts() {
        val one = EditDraft(listOf(source), rotation = 90)
        val manual = EditDrafts.save(temp.root, one)
        val recovery = EditDrafts.recoverable(temp.root, one)
        val old = EditDrafts.list(temp.root).single { it.automatic }
        assertEquals(recovery, old.file)
        val invalid = one.copy(frame = Reframe(view = Viewport(pitch = 4f)))
        assertThrows(IllegalArgumentException::class.java) { EditDrafts.recoverable(temp.root, invalid) }
        assertEquals(one, EditDrafts.load(temp.root, recovery))
        val latest = one.copy(rotation = 180, sources = listOf(source.copy(trim = 500L..1234L)))
        val newFile = EditDrafts.recoverable(temp.root, latest)
        assertFalse(recovery.exists())
        assertFalse(EditDrafts.delete(temp.root, old))
        assertEquals(latest, EditDrafts.load(temp.root, newFile))
        assertEquals(2, EditDrafts.list(temp.root).size)
        val other = source.copy(name = "other.mp4")
        val pair = EditDraft(listOf(source, other))
        EditDrafts.recoverable(temp.root, pair)
        EditDrafts.recoverable(temp.root, pair.copy(sources = listOf(other, source)))
        assertEquals(3, EditDrafts.list(temp.root).size)
        repeat(12) { index ->
            EditDrafts.recoverable(temp.root, one.copy(sources = listOf(source.copy(name = "clip-$index.mp4"))))
        }
        val entries = EditDrafts.list(temp.root)
        assertEquals(EditDrafts.RECENT_PROJECTS, entries.count { it.automatic })
        assertEquals(manual, entries.single { !it.automatic }.file)
        assertEquals(one, EditDrafts.load(temp.root, manual))
        assertTrue(entries.any { it.first == "clip-11.mp4" })
        assertFalse(temp.root.listFiles().orEmpty().any { it.extension == "tmp" })
    }

    @Test fun historyMergesOnlyContinuousGesturesAndDropsRedoOnNewEdits() {
        val original = EditDraft(listOf(source))
        val history = EditHistory(original)
        val crop = original.copy(sources = listOf(source.copy(trim = 200L..1800L)))
        val wider = crop.copy(sources = listOf(source.copy(trim = 110L..2000L)))
        assertTrue(history.record(crop, 0L))
        assertTrue(history.record(wider, 50L))
        assertFalse(history.record(wider, 55L))
        val rotated = wider.copy(rotation = 90)
        history.record(rotated, 60L)
        history.record(rotated.copy(rotation = 180), 80L)
        assertEquals(rotated, history.undo())
        assertEquals(wider, history.undo())
        assertEquals(original, history.undo())
        assertNull(history.undo())
        assertEquals(wider, history.redo())
        val frame = Reframe(Layout360.SPHERE)
        history.record(wider.copy(frame = frame), 100L)
        assertFalse(history.canRedo)
        for (n in 1..10) history.record(wider.copy(frame = frame.copy(view = Viewport(yaw = .05f * n))), 100L + n * 32)
        assertEquals(wider.copy(frame = frame), history.undo())
        assertEquals(wider, history.undo())
        assertEquals(original, history.undo())
        assertFalse(history.canUndo)
    }

    @Test fun historyBoundsStepsAndDoesNotCountSelectionOnlyChanges() {
        val pair = EditDraft(listOf(source, source.copy(name = "second.mp4")))
        val history = EditHistory(pair)
        assertFalse(history.record(pair.copy(selected = 1), 100L))
        assertFalse(history.canUndo)
        repeat(33) { n -> history.record(pair.copy(selected = 1, rotation = (n + 1) % 4 * 90), n * 10L) }
        repeat(24) { assertNotNull(history.undo()) }
        assertNull(history.undo())
        assertEquals(180, history.redo()?.rotation)
    }

    @Test fun malformedDraftAndOutOfScopeReferencesFailWithoutWritingToSources() {
        val file = EditDrafts.save(temp.root, EditDraft(listOf(source)))
        val data = file.readBytes()
        for (invalid in listOf(data.copyOf(7), data + 1.toByte(), data.copyOf(data.size - 2))) {
            file.writeBytes(invalid)
            assertTrue(runCatching { EditDrafts.load(temp.root, file) }.isFailure)
        }
        assertTrue(runCatching { EditDrafts.load(File(temp.root, "subdir"), file) }.isFailure)
        assertThrows(IllegalArgumentException::class.java) { source.copy(name = "../x.mp4") }
        assertThrows(IllegalArgumentException::class.java) { source.copy(trim = 2L..2L) }
        assertThrows(IllegalArgumentException::class.java) { EditDraft(listOf(source), selected = 9) }
    }
}
