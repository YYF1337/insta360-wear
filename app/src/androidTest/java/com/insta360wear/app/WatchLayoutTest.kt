package com.insta360wear.app

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.camera.CameraManager
import com.insta360wear.app.core.data.AppState
import com.insta360wear.app.core.data.SettingsPrefs
import com.insta360wear.app.core.protocol.ShootingMode
import com.insta360wear.app.core.i18n.LocalIsZh
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.*
import com.insta360wear.app.ui.screens.*
import com.insta360wear.app.ui.theme.Insta360WearTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class WatchLayoutTest {
    private val editList = hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun exportQualityUsesPendingEstimateAndCommitsOnlyOnApply() {
        val info = VideoInfo(10000, 1920, 1080, true)
        var shown by mutableStateOf(true)
        var applied: VideoEncoding? = null
        ui.runOnUiThread {
            ui.activity.setContent {
                CompositionLocalProvider(LocalIsZh provides true) {
                    Insta360WearTheme(true) {
                        if (shown) ExportQualityDialog(VideoEncoding.DEFAULT, info, Reframe(), FlatCrop(), 90,
                            true, 10000, 2f, close = { shown = false }, apply = { applied = it; shown = false })
                    }
                }
            }
        }
        ui.onNodeWithText("省空间").performScrollTo().performClick()
        ui.onNodeWithText("480×854  ·  1.2 Mbps").assertIsDisplayed()
        ui.onNodeWithText("24 fps").performScrollTo().performClick()
        ui.onNodeWithText("H.264  ·  00:05.0  ·  ≈ 732 KB").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("取消").performClick()
        ui.waitForIdle()
        assertNull(applied)
        ui.runOnUiThread { shown = true }
        ui.onNodeWithText("标准").assertIsSelected()
        ui.onNodeWithText("高画质").performScrollTo().performClick()
        ui.onNodeWithText("25 fps").performScrollTo().performClick()
        ui.onNodeWithText("H.264  ·  00:05.0  ·  ≈ 4.8 MB").performScrollTo().assertIsDisplayed()
        snap("quality")
        ui.onNodeWithText("应用").performClick()
        ui.waitForIdle()
        assertEquals(VideoEncoding(VideoQuality.HIGH, 25), applied)
    }

    @Test fun textWatermarkCanUseCameraFilenameAndBeRemovedWithoutKeyboard() {
        val dir = File(ui.activity.cacheDir, "caption-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val file = File(dir, "IMG_20260907_101112_00_001.png")
            val fixture = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888)
            fixture.eraseColor(android.graphics.Color.rgb(83, 135, 206))
            file.outputStream().use { check(fixture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val work = LocalWork(file, file.length(), file.lastModified(), false)
            var mark by mutableStateOf<Watermark?>(null)
            var plan by mutableStateOf(Reframe(Layout360.SPHERE))
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        Insta360WearTheme(true) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                EditPhoto(work, PhotoEdit(), plan, { plan = it }, mark, { mark = it }) {}
                            }
                        }
                    }
                }
            }
            ui.waitUntil(10000) { ui.onAllNodesWithText("文字水印").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("文字水印").performScrollTo().performClick()
            ui.onNodeWithText("相机拍摄时间").performClick()
            ui.onNodeWithText("左上角").performScrollTo().performClick()
            ui.onNodeWithText("大号文字").performScrollTo().performClick()
            snap("watermark")
            ui.onNodeWithText("应用").performClick()
            ui.waitForIdle()
            assertEquals(Watermark.from("2026-09-07 10:11:12", 12), mark)
            assertEquals(Layout360.SPHERE, plan.layout)
            ui.onNodeWithText("文字水印").performScrollTo().performClick()
            ui.onNodeWithText("移除").performClick()
            ui.waitForIdle()
            assertNull(mark)
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }

    @Test fun musicPickerAppliesChangesOnlyAfterConfirmationAndCanRemoveTheMix() {
        val dir = File(ui.activity.cacheDir, "music-ui-${System.nanoTime()}").apply { check(mkdirs()) }
        val source = File(dir, "source.mp4")
        val song = kotlinx.coroutines.runBlocking { SoundLibrary.import(dir, "合成音调.wav", testWave().inputStream()) }
        try {
            SampleVideo.make(source, 320, 160)
            var showing by mutableStateOf(true)
            var choice by mutableStateOf<Soundtrack?>(null)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        Insta360WearTheme(true) {
                            if (showing) MusicDialog(dir, VideoClip(source, 0L, 2500L), choice, 1f, true,
                                { showing = false }) { choice = it; showing = false }
                        }
                    }
                }
            }
            fun choose() {
                ui.waitUntil(8000) { ui.onAllNodesWithText("合成音调").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("合成音调").performScrollTo().performClick()
                ui.waitUntil(8000) { ui.onAllNodesWithText("试听混音").fetchSemanticsNodes().isNotEmpty() }
            }
            choose()
            ui.onNodeWithText("循环播放音乐").performScrollTo().performClick()
            ui.onNodeWithContentDescription("返回").performClick()
            assertNull(choice)
            ui.runOnIdle { showing = true }
            choose()
            val progress = androidx.compose.ui.semantics.SemanticsActions.SetProgress
            val controls = ui.onAllNodes(SemanticsMatcher.keyIsDefined(progress))
            controls[0].performSemanticsAction(progress) { it(250f) }
            controls[1].performSemanticsAction(progress) { it(65f) }
            ui.onNodeWithText("音乐音量   65%").assertExists()
            snap("music")
            ui.onNodeWithText("循环播放音乐").performScrollTo().performClick()
            ui.onNodeWithText("应用").performScrollTo().performClick()
            ui.waitUntil(3000) { choice != null }
            assertEquals(Soundtrack(song, 250L, music = 65, loop = false), choice)
            ui.runOnIdle { showing = true }
            ui.onNodeWithText("移除").performClick()
            ui.waitUntil(3000) { choice == null }
            assertTrue(SoundLibrary.file(dir, song).exists())
            assertTrue(source.exists())
        } finally {
            ui.runOnUiThread { ui.activity.setContent {} }
            dir.listFiles().orEmpty().forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun photoCropCanBePositionedZoomedResetAndConfirmedWithoutChangingTheSource() {
        val file = File.createTempFile("crop-", ".png", ui.activity.cacheDir)
        try {
            val scene = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(scene)
            val brush = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            brush.shader = android.graphics.LinearGradient(0f, 0f, 0f, 500f,
                intArrayOf(0xff294e87.toInt(), 0xfffa9878.toInt(), 0xffffd589.toInt(), 0xff4985a6.toInt(), 0xff0e3154.toInt()),
                floatArrayOf(0f, .39f, .54f, .66f, 1f), android.graphics.Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 800f, 500f, brush)
            brush.shader = null
            brush.color = 0xffffecae.toInt()
            canvas.drawCircle(541f, 163f, 47f, brush)
            for (i in 0..26) {
                val d = (13f + i * 1.4f) * (.7f + (i % 3) * .3f)
                canvas.drawRect(541f - d, 287f + i * 5f, 541f + d, 289f + i * 5f, brush)
            }
            for (layer in 0..2) {
                brush.color = listOf(0xff926880, 0xff505d85, 0xff1f395b)[layer].toInt()
                val mountain = android.graphics.Path().apply {
                    moveTo(0f, 255f + 12 * layer)
                    for (i in 0..40) {
                        val x = i * 20f
                        val y = 174f + 32 * layer + 31 * kotlin.math.sin((i + layer * 4) * .53f) +
                            21 * kotlin.math.cos(i * .89f) + (88 - kotlin.math.abs(540 - x)).coerceAtLeast(0f)
                        lineTo(x, y.coerceAtMost(255f + 12 * layer))
                    }
                    lineTo(800f, 255f + 12 * layer)
                    close()
                }
                canvas.drawPath(mountain, brush)
            }
            brush.color = 0xff102d4e.toInt()
            canvas.drawPath(android.graphics.Path().apply {
                moveTo(615f, 351f); lineTo(682f, 351f); lineTo(671f, 360f); lineTo(628f, 360f); close()
                moveTo(654f, 283f); lineTo(654f, 348f); lineTo(677f, 348f); close()
            }, brush)
            brush.color = 0xfffff9e8.toInt()
            canvas.drawPath(android.graphics.Path().apply {
                moveTo(650f, 283f); lineTo(650f, 348f); lineTo(620f, 348f); close()
            }, brush)
            file.outputStream().use { check(scene.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            scene.recycle()
            val original = file.readBytes()
            val work = LocalWork(file, file.length(), file.lastModified(), false)
            var value by mutableStateOf(PhotoEdit())
            var changes = 0
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        Insta360WearTheme(true) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                EditPhoto(work, value, Reframe(), {}, null, {}) { value = it; changes++ }
                            }
                        }
                    }
                }
            }
            fun open() {
                ui.waitUntil(12000) { ui.onAllNodesWithText("裁切").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("裁切").performScrollTo().performClick()
            }
            fun action(text: String) {
                val row = ui.onNode(hasText(text) and hasAnyAncestor(isDialog()))
                if (':' in text) row.performScrollTo()
                row.performClick()
            }
            val preview = ui.onNodeWithContentDescription("裁切预览")
            open()
            action("9:16")
            action("+")
            action("取消")
            ui.waitForIdle()
            assertEquals(0, changes)
            open()
            action("3:4")
            action("+")
            preview.performTouchInput { doubleClick() }
            ui.onNodeWithText("100%").assertIsDisplayed()
            action("网格")
            action("网格")
            action("+")
            preview.performTouchInput { swipe(centerRight, centerLeft, durationMillis = 450) }
            snap("crop")
            action("应用")
            ui.waitForIdle()
            assertEquals(1, changes)
            assertEquals(5, value.aspect)
            assertEquals(1.1f, value.zoom, .001f)
            assertTrue(value.x > .7f)
            open()
            action("重置")
            action("应用")
            ui.waitForIdle()
            assertEquals(PhotoEdit(), value)
            assertArrayEquals(original, file.readBytes())
        } finally {
            ui.runOnUiThread { ui.activity.setContent {} }
            file.delete()
        }
    }

    @Test fun cropVideoPreviewCanPanToRightEdgeAndApplyEvenWhenPlaybackIsPaused() {
        val file = File.createTempFile("pan-", ".mp4", ui.activity.cacheDir)
        try {
            SampleVideo.make(file)
            val work = LocalWork(file, file.length(), file.lastModified(), false)
            var crop by mutableStateOf(FlatCrop())
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        Insta360WearTheme(true) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                VideoTrim(work, null, true, Reframe(), true, {}, false, {},
                                    crop = crop, onCrop = { crop = it }) {}
                            }
                        }
                    }
                }
            }
            ui.waitUntil(12000) { ui.onAllNodesWithText("Crop").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Crop").performScrollTo().performClick()
            ui.waitUntil(12000) {
                ui.onAllNodes(hasContentDescription("Play") and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithText("9:16").performScrollTo().performClick()
            ui.onNodeWithContentDescription("Crop preview").performTouchInput { swipe(centerRight, centerLeft, 420) }
            snap("crop-movie")
            ui.onNodeWithText("Apply").performClick()
            ui.waitForIdle()
            assertEquals(3, crop.aspect)
            assertTrue(crop.x > .85f)
            ui.onNodeWithText("9:16  ·  100%  ·  180×320").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Precise trim").assertDoesNotExist()
        } finally {
            ui.runOnUiThread { ui.activity.setContent {} }
            file.delete()
        }
    }

    @Test fun colorPreviewComparesResetsCancelsAndAppliesOnVideo() {
        val file = File.createTempFile("grade-", ".mp4", ui.activity.cacheDir)
        try {
            SampleVideo.make(file)
            val work = LocalWork(file, file.length(), file.lastModified(), false)
            var saved by mutableStateOf(ColorGrade.NONE)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        Insta360WearTheme(true) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                VideoTrim(work, null, true, Reframe(), true, {}, false, {},
                                    grade = saved, onGrade = { saved = it }) {}
                            }
                        }
                    }
                }
            }
            fun dialog(label: String) = ui.onNode(hasText(label) and hasAnyAncestor(isDialog()))
            fun open() {
                ui.waitUntil(12000) { ui.onAllNodesWithText("调色").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("调色").performScrollTo().performClick()
                ui.waitUntil(12000) {
                    ui.onAllNodes(hasContentDescription("播放") and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
                }
            }
            open()
            dialog("暖色").performClick()
            dialog("看原色").performClick()
            dialog("看效果").performClick()
            dialog("对比度").performClick()
            dialog("+").performClick()
            dialog("+1").assertIsDisplayed()
            snap("grade")
            dialog("取消").performClick()
            ui.waitForIdle()
            assertEquals(ColorGrade.NONE, saved)
            open()
            dialog("冷色").performScrollTo().performClick()
            dialog("重置").performClick()
            dialog("暖色").performClick()
            dialog("亮度").performClick()
            dialog("−").performClick()
            dialog("应用").performClick()
            ui.waitForIdle()
            assertEquals(ColorGrade(filter = 3, brightness = -1), saved)
            ui.onNodeWithText("已调色", substring = true).performScrollTo().assertIsDisplayed()
        } finally { file.delete() }
    }

    @Test fun draftDialogSavesReopensAndOnlyDeletesSettings() {
        val dir = File(ui.activity.cacheDir, "draft-test-${System.nanoTime()}").apply { check(mkdirs()) }
        val original = File(dir, "example.mp4")
        try {
            original.writeBytes(byteArrayOf(1, 2, 3))
            val work = LocalWork(original, original.length(), original.lastModified(), false)
            val part = DraftSource(work.name, work.size, work.modified, 100L..1800L)
            val draft = EditDraft(listOf(part), precise = true, speed = 2)
            var restored: EditDraft? = null
            var canSave by mutableStateOf(true)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        Insta360WearTheme(true) {
                            DraftDialog(dir, listOf(work), canSave, { draft }, { value, _ -> restored = value }, {})
                        }
                    }
                }
            }
            ui.waitUntil(12000) { ui.onAllNodesWithText("Save Draft").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Save Draft").performClick()
            ui.waitUntil(12000) { ui.onAllNodesWithText("Draft saved").fetchSemanticsNodes().isNotEmpty() }
            ui.runOnUiThread { canSave = false }
            ui.onNodeWithText(work.name).performClick()
            ui.waitUntil(6000) { restored != null }
            assertEquals(draft, restored)
            ui.onNodeWithText("Delete").performClick()
            ui.onAllNodesWithText("Delete").onLast().performClick()
            ui.waitUntil(6000) { EditDrafts.list(dir).isEmpty() }
            assertEquals(3L, original.length())
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun editorUndoRedoAndRecoverySurviveDisposalWithoutTouchingManualDraft() {
        val initial = SettingsPrefs.state.value
        val dir = File(ui.activity.cacheDir, "recovery-test-${System.nanoTime()}").apply { check(mkdirs()) }
        val media = File(dir, "synthetic.mp4")
        try {
            SampleVideo.make(media, 320, 180)
            val work = LocalWork(media, media.length(), media.lastModified(), false)
            val library = LibraryState(listOf(work), loading = false)
            val manual = EditDraft(listOf(DraftSource(work.name, work.size, work.modified)), rotation = 270)
            val original = EditDrafts.save(dir, manual)
            var clips by mutableStateOf(listOf(work.name))
            var showing by mutableStateOf(true)
            ui.runOnUiThread {
                SettingsPrefs.update { it.copy(autoDrafts = true) }
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        Insta360WearTheme(true) {
                            if (showing) EditorContent(clips, { clips = it }, {}, library, dir)
                        }
                    }
                }
            }
            ui.onNodeWithText("Undo").assertIsNotEnabled()
            ui.waitUntil(8000) { ui.onAllNodesWithText("320×180", substring = true).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(editList).performScrollToNode(hasText("Rotate"))
            ui.onNodeWithText("Rotate").performScrollTo().performClick()
            ui.onNodeWithText("90°").assertIsDisplayed()
            ui.onNodeWithText("Undo").performClick()
            ui.onNodeWithText("0°").assertExists()
            ui.onNodeWithText("Redo").performClick()
            ui.onNodeWithText("90°").assertExists()
            snap("undo")
            ui.runOnIdle { showing = false }
            ui.waitForIdle()
            ui.waitUntil(8000) { EditDrafts.list(dir).any { it.automatic } }
            val auto = EditDrafts.list(dir).single { it.automatic }
            assertEquals(90, EditDrafts.load(dir, auto.file).rotation)
            ui.runOnUiThread { clips = emptyList(); showing = true }
            ui.onNodeWithText("Drafts").performClick()
            ui.waitUntil(8000) { ui.onAllNodesWithText("Auto-saved").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Auto-saved").performScrollTo().performClick()
            ui.waitUntil(8000) { clips == listOf(work.name) }
            ui.waitUntil(8000) { ui.onAllNodesWithText("320×180", substring = true).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(editList).performScrollToNode(hasText("90°"))
            ui.onNodeWithText("90°").performScrollTo().assertIsDisplayed()
            ui.runOnUiThread { SettingsPrefs.update { it.copy(autoDrafts = false) } }
            ui.onNodeWithText("Rotate").performScrollTo().performClick()
            ui.onNodeWithText("180°").assertExists()
            ui.runOnIdle { showing = false }
            ui.waitForIdle()
            assertEquals(manual, EditDrafts.load(dir, original))
            assertEquals(90, EditDrafts.load(dir, auto.file).rotation)
            assertEquals(work.size, media.length())
        } finally {
            ui.runOnUiThread { SettingsPrefs.update { initial } }
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun clipStripLoadsVisibleItemsAndKeepsRangesWithTheirSourcesAcrossTabs() {
        val dir = File(ui.activity.cacheDir, "clip-strip-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val movie = InstrumentationRegistry.getInstrumentation().context.assets.open("sound.mp4").use { it.readBytes() }
            val works = List(32) { n ->
                val file = dir.resolve("clip-$n.mp4").apply { writeBytes(movie) }
                LocalWork(file, file.length(), file.lastModified(), false)
            }
            val library = LibraryState(works, loading = false)
            val initial = works.map { it.name }
            var clips by mutableStateOf(initial)
            var showing by mutableStateOf(true)
            ui.runOnUiThread {
                ui.activity.setContent {
                    val holder = rememberSaveableStateHolder()
                    if (showing) holder.SaveableStateProvider("edit") {
                        CompositionLocalProvider(LocalIsZh provides false) {
                            Insta360WearTheme(true) { EditorContent(clips, { clips = it }, {}, library, dir) }
                        }
                    }
                }
            }
            fun ready() = ui.waitUntil(12000) { ui.onAllNodesWithContentDescription("Play").fetchSemanticsNodes().isNotEmpty() }
            ready()
            ui.onNodeWithText("32").assertDoesNotExist()
            ui.onNode(editList).performScrollToNode(hasText("+0.1 s"))
            ui.onNodeWithText("+0.1 s").performScrollTo().performClick()
            ui.onNodeWithText("Set in").performScrollTo().performClick()
            ui.onNodeWithText("00:00.1 –", substring = true).assertExists()
            ui.onNode(editList).performScrollToNode(hasText("Move right"))
            ui.onNodeWithText("Move right").performScrollTo().performClick()
            ui.waitUntil(6000) { clips[1] == initial[0] }
            ui.onNodeWithText("Undo").performClick()
            ui.waitUntil(6000) { clips == initial }
            ui.onNodeWithText("Redo").performClick()
            ui.waitUntil(6000) { clips[1] == initial[0] }
            ui.runOnIdle { showing = false }
            ui.waitForIdle()
            ui.runOnIdle { showing = true }
            ui.onNode(editList).performScrollToIndex(0)
            ready()
            ui.onNodeWithText("00:00.1 –", substring = true).assertExists()
            ui.onNodeWithText("1").performClick()
            ui.waitUntil(10000) { ui.onAllNodesWithText("00:00.0 –", substring = true).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("2").performClick()
            ui.waitUntil(10000) { ui.onAllNodesWithText("00:00.1 –", substring = true).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            ui.runOnUiThread { ui.activity.setContent {} }
            ui.waitForIdle()
            kotlinx.coroutines.runBlocking { DraftWrites.awaitPending() }
            dir.listFiles().orEmpty().forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun filmstripScalesSourceFramesZoomsAndOnlyAppliesConfirmedEdits() {
        val file = File.createTempFile("film-", ".mp4", ui.activity.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("reordered.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val work = LocalWork(file, file.length(), file.lastModified(), false)
            val duration = VideoEditor.info(file).durationMs
            val thumbnails = kotlinx.coroutines.runBlocking { MediaPreview.filmstrip(work, TrimWindow(duration), 7) }
            assertEquals(7, thumbnails.size)
            assertTrue(thumbnails.all { it != null && it.width <= 112 && it.height <= 88 })
            var selection by mutableStateOf<LongRange?>(null)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        Insta360WearTheme(true) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                VideoTrim(work, selection, true, Reframe(), true, {}, false, {}) { selection = it }
                            }
                        }
                    }
                }
            }
            val strip = hasContentDescription("Seek in source")
            fun open() {
                ui.onNodeWithText("Filmstrip").performScrollTo().performClick()
                ui.waitUntil(12000) { ui.onAllNodes(strip and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            }
            fun pick(fraction: Float) {
                ui.onNode(strip).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(fraction) }
            }
            fun action(text: String) = ui.onNode(hasText(text) and hasAnyAncestor(isDialog())).performClick()
            open()
            pick(.5f)
            ui.onNodeWithContentDescription("Magnify timeline").performClick()
            ui.onNodeWithContentDescription("Later frames").assertIsEnabled().performClick()
            ui.onNodeWithContentDescription("Earlier frames").performClick()
            pick(.1f)
            action("Set in")
            action("Cancel")
            ui.waitForIdle()
            assertNull(selection)
            open()
            pick(.5f)
            ui.onNodeWithContentDescription("Magnify timeline").performClick()
            pick(.1f)
            action("Set in")
            pick(.9f)
            action("Set out")
            ui.waitUntil(15000) { ui.onAllNodes(hasText("Loading…") and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isEmpty() }
            ui.onNodeWithText("No thumbnails").assertDoesNotExist()
            snap("filmstrip")
            action("Apply")
            ui.waitForIdle()
            val chosen = requireNotNull(selection)
            assertEquals(800L, chosen.last - chosen.first)
            assertEquals((duration / 2 - 400).toDouble(), chosen.first.toDouble(), 1.0)
            ui.onNode(isDialog()).assertDoesNotExist()
        } finally { file.delete() }
    }

    @Test fun trimNudgesAndMarksUpdateSelectedInterval() {
        val source = File.createTempFile("trim-", ".mp4", ui.activity.cacheDir)
        try {
            SampleVideo.make(source)
            val work = LocalWork(source, source.length(), source.lastModified(), false)
            var precise by mutableStateOf(false)
            var selected by mutableStateOf<LongRange?>(null)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        Insta360WearTheme(true) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                VideoTrim(work, selected, true, Reframe(), true, {}, precise, { precise = it }) { selected = it }
                            }
                        }
                    }
                }
            }
            ui.waitUntil(12000) { ui.onAllNodesWithContentDescription("Play").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("+0.1 s").performScrollTo().performClick()
            ui.onNodeWithText("Set in").performScrollTo().performClick()
            ui.waitForIdle()
            assertEquals(100L, selected?.first)
            repeat(6) { ui.onNodeWithText("+0.1 s").performClick() }
            ui.onNodeWithText("Set out").performScrollTo().performClick()
            ui.waitForIdle()
            assertEquals(100L..700L, selected)
            ui.onNodeWithText("Precise trim").performScrollTo().performClick()
            ui.waitForIdle()
            assertTrue(precise)
        } finally { source.delete() }
    }

    @Test fun cameraPresetsSaveAndConfirmOnlyForTheActiveCameraLensAndMode() {
        val json = """{"FisheyesTest":{"photo_sub_mode":["PHOTO_SINGLE"],"PHOTO_SINGLE":{},
            "video_sub_mode":["VIDEO_NORMAL"],"VIDEO_NORMAL":{
            "support_attrs":["record_resolution","white_balance"],
            "record_resolution":{"list":{"default":["3840_2160_60","3840_2160_30"]}},
            "white_balance":{"list":{"default":["0","4000","6000"]}}
        }}}""".trimIndent().toByteArray()
        val state = AppState.state
        LoopbackCamera(emptyList(), true, json).use { peer ->
            peer.activeSensor = 2
            peer.testSerial = "preset-${System.nanoTime()}"
            peer.kelvin = 4000
            var store: com.insta360wear.app.core.camera.PresetStore? = null
            try {
                ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", port = peer.port) }
                ui.waitUntil(12000) { state.value.initialized }
                ui.runOnUiThread {
                    ui.activity.setContent {
                        CompositionLocalProvider(LocalIsZh provides true) {
                            Insta360WearTheme(true) { DeviceSettingsScreen({}, {}) }
                        }
                    }
                }
                assertTrue(state.value.profiled)
                ui.waitUntil(12000) { !state.value.readingSettings && state.value.settingChoices.containsKey(39) }
                val scope = requireNotNull(com.insta360wear.app.core.camera.CameraPreset.scope(state.value))
                store = com.insta360wear.app.core.camera.PresetStore(ui.activity.getSharedPreferences("camera_presets", 0), scope)
                fun open() = ui.onNodeWithText("常用参数").performScrollTo().performClick()
                fun waitText(label: String) = ui.waitUntil(10000) {
                    ui.onAllNodes(hasText(label) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
                }
                open()
                waitText("此位置为空，可保存下方参数。")
                ui.onNodeWithText("保存当前参数").performScrollTo().performClick()
                waitText("已保存")
                assertEquals(setOf(31, 39), store.load(1)?.fields?.keys)
                ui.onNode(hasContentDescription("返回") and hasAnyAncestor(isDialog())).performClick()
                peer.resolution = 23
                peer.kelvin = 6000
                ui.runOnUiThread { CameraManager.readSettings() }
                ui.waitUntil(10000) { !state.value.readingSettings && state.value.properties[39] == 6000 }
                open()
                waitText("当前值 → 已存值")
                ui.onNodeWithText("6000 K → 4000 K").performScrollTo().assertIsDisplayed()
                snap("presets")
                ui.onNodeWithText("应用参数").performScrollTo().performClick()
                ui.onNodeWithText("取消").performClick()
                assertEquals(23, peer.resolution)
                assertEquals(6000, peer.kelvin)
                ui.onNodeWithText("应用参数").performClick()
                ui.onNodeWithText("应用").performClick()
                ui.waitUntil(12000) { !state.value.settingBusy && state.value.message == "Preset applied" }
                assertEquals(24, peer.resolution)
                assertEquals(4000, peer.kelvin)
                ui.onNodeWithText("应用参数").assertIsNotEnabled()
                ui.onNodeWithText("B").performClick()
                waitText("此位置为空，可保存下方参数。")
                assertNull(store.load(2))
                assertEquals(2, peer.activeSensor)
                assertEquals(ShootingMode.VIDEO, peer.selectedMode)
                assertEquals(0, peer.shots)
                assertFalse(peer.capturing)
            } finally {
                store?.save(1, null)
                ui.runOnUiThread { CameraManager.disconnect() }
            }
        }
    }

    private fun waitForAlbumText(label: String) {
        try {
            ui.waitUntil(6000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(label).assertIsDisplayed()
        } catch (failure: Throwable) {
            val texts = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
                .flatMap { it.config[SemanticsProperties.Text] }.take(30)
            throw AssertionError("Album missing '$label'. Visible texts $texts", failure)
        }
    }

    @Test fun largeCatalogKeepsDateGroupsProxiesAndOnlyChecksTheSavedReceipt() {
        val data = ByteArray(8192) { (it % 71).toByte() }
        val sample = File.createTempFile("many-clips-", ".mp4", LocalLibrary.directory)
        sample.writeBytes(data)
        val last = "/DCIM/${sample.name}"
        val paths = (1000..2499).flatMap { n ->
            val stamp = "2026060${n % 4 + 1}_172300"
            listOf("/DCIM/VID_${stamp}_00_$n.insv", "/DCIM/VID_${stamp}_10_$n.insv", "/DCIM/LRV_${stamp}_01_$n.lrv")
        } + last
        var id: String? = null
        try {
            LoopbackMedia(data).use { http ->
                LoopbackCamera(emptyList(), true).use { camera ->
                    camera.catalog = paths
                    camera.testSerial = "fixture-${System.nanoTime()}"
                    ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", http.port, camera.port) }
                    ui.waitUntil(12000) { AppState.state.value.initialized }
                    id = requireNotNull(DownloadIndex.identity(AppState.state.value))
                    LocalLibrary.downloadIndex.save(id, last, sample, http.tag)
                    ui.runOnUiThread {
                        LocalLibrary.refresh()
                        ui.activity.setContent {
                            CompositionLocalProvider(LocalIsZh provides false) {
                                Insta360WearTheme(true) { AlbumScreen(false, null, {}, {}, {}, {}, {}) }
                            }
                        }
                    }
                    ui.waitUntil(12000) { AppState.state.value.files.size == 50 }
                    fun search() = ui.onNodeWithContentDescription("Find works").performScrollTo().performClick()
                    search()
                    ui.onNodeWithText("Load more pages").performScrollTo().performClick()
                    ui.waitUntil(45000) { AppState.state.value.files.size == paths.size }
                    assertEquals((0..4500 step 50).toList(), camera.listOffsets.toList())
                    ui.waitUntil(20000) { last in AppState.state.value.downloaded }
                    ui.waitUntil(25000) { ui.onAllNodesWithText("4501").fetchSemanticsNodes().isNotEmpty() }
                    ui.onNodeWithText("Apply").performClick()
                    waitForAlbumText("3001  ·  LRV grouped  ·  4501 / 4501")
                    ui.onNodeWithText("By date").performScrollTo().performClick()
                    waitForAlbumText("2026-06-04")
                    ui.onNodeWithText("750").assertIsDisplayed()
                    ui.onNodeWithText("↓").performScrollTo().performClick()
                    waitForAlbumText("2026-06-01")
                    search()
                    ui.waitUntil(20000) { ui.onAllNodesWithText("2026-06-03").fetchSemanticsNodes().isNotEmpty() }
                    ui.onNode(hasText("2026-06-03") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
                    ui.onNodeWithText("Apply").performClick()
                    waitForAlbumText("1125  ·  2026-06-03")
                    ui.onNodeWithContentDescription("Select").performClick()
                    ui.onNodeWithText("Select all").performClick()
                    waitForAlbumText("1125 selected")
                    ui.onNodeWithText("Cancel").performClick()
                    search()
                    ui.onNodeWithText("Clear").performClick()
                    ui.onNodeWithText("Downloaded").performScrollTo().performClick()
                    ui.onNodeWithText("Apply").performClick()
                    waitForAlbumText("1  ·  Downloaded")
                    assertEquals(listOf(last), http.heads.toList())
                    assertTrue(http.paths.isEmpty())
                    assertEquals(0, camera.shots)
                }
            }
        } finally {
            ui.runOnUiThread { ui.activity.setContent {}; CameraManager.disconnect() }
            LocalLibrary.downloadIndex.forget(id, listOf(last))
            sample.delete()
            ui.runOnUiThread { LocalLibrary.refresh() }
        }
    }

    @Test fun batchSearchCanStopAndResumeWithoutLosingPagesOrRestoringCameraFiltersLocally() {
        val release = java.util.concurrent.CountDownLatch(1)
        LoopbackCamera(emptyList(), false).use { camera ->
            camera.catalog = List(226) {
                val day = if (it == 225) "24" else "23"
                "/DCIM/IMG_202611${day}_080900_00_${1000 + it}.jpg"
            }
            var local by mutableStateOf(false)
            var shown by mutableStateOf(true)
            try {
                ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", port = camera.port) }
                ui.waitUntil(12000) { AppState.state.value.initialized }
                ui.runOnUiThread {
                    ui.activity.setContent {
                        CompositionLocalProvider(LocalIsZh provides false) {
                            Insta360WearTheme(true) {
                                val holder = rememberSaveableStateHolder()
                                if (shown) holder.SaveableStateProvider("album") {
                                    AlbumScreen(local, null, { local = it }, {}, {}, {}, {})
                                }
                            }
                        }
                    }
                }
                ui.waitUntil(12000) { AppState.state.value.files.size == 50 }
                camera.afterListSnapshot = { release.await(5, java.util.concurrent.TimeUnit.SECONDS) }
                ui.onNodeWithContentDescription("Find works").performScrollTo().performClick()
                ui.onNodeWithText("Load more pages").performScrollTo().performClick()
                ui.waitUntil(5000) { camera.listOffsets.size >= 2 }
                ui.onNodeWithText("Stop loading").performClick()
                release.countDown()
                ui.waitUntil(12000) { !AppState.state.value.filesLoading }
                assertEquals(100, AppState.state.value.files.size)
                assertNull(AppState.state.value.fileScanCount)
                camera.rejectListFrom = 150
                ui.onNodeWithText("Load more pages").performScrollTo().performClick()
                ui.waitUntil(12000) { !AppState.state.value.filesLoading && AppState.state.value.fileMessage.isNotEmpty() }
                assertEquals(150, AppState.state.value.files.size)
                camera.rejectListFrom = null
                ui.onNodeWithText("Load more pages").performScrollTo().performClick()
                ui.waitUntil(12000) { AppState.state.value.files.size == 226 && !AppState.state.value.filesHaveMore }
                assertEquals(listOf(0, 50, 100, 150, 150, 200), camera.listOffsets.toList())
                assertEquals(camera.catalog, AppState.state.value.files.map { it.uri })
                ui.waitUntil(10000) { ui.onAllNodesWithText("2026-11-24").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("2026-11-24").performScrollTo().performClick()
                ui.onNodeWithText("Unmarked").performScrollTo().performClick()
                ui.onNodeWithText("Apply").performClick()
                waitForAlbumText("1  ·  2026-11-24  ·  Unmarked")
                ui.runOnUiThread { shown = false }
                ui.waitForIdle()
                ui.runOnUiThread { local = true; shown = true }
                ui.onNodeWithText("Clear filters").assertDoesNotExist()
                ui.onNodeWithContentDescription("Find works").performScrollTo().performClick()
                ui.onNodeWithText("Unmarked").assertDoesNotExist()
                ui.onNodeWithText("Clear").assertIsNotEnabled()
                assertEquals(0, camera.shots)
            } finally {
                release.countDown()
                ui.runOnUiThread { ui.activity.setContent {}; CameraManager.disconnect() }
            }
        }
    }

    @Test fun albumSearchExposesGroupedFilesAndKeepsTheQueryAcrossPages() {
        val prefix = "/DCIM/"
        val first = listOf(prefix + "VID_20260911_160520_00_333.mp4", prefix + "LRV_20260911_160520_01_333.lrv")
        val other = List(48) { prefix + "VID_20260912_180000_00_${100 + it}.mp4" }
        val last = listOf(prefix + "VID_20260913_131415_00_699.mp4", prefix + "LRV_20260913_131415_01_699.lrv")
        LoopbackCamera(emptyList(), true).use { peer ->
            peer.catalog = first + other + last
            try {
                ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", port = peer.port) }
                ui.waitUntil(12000) { AppState.state.value.initialized }
                ui.runOnUiThread {
                    ui.activity.setContent {
                        CompositionLocalProvider(LocalIsZh provides true) {
                            Insta360WearTheme(true) { AlbumScreen(false, null, {}, {}, {}, {}, {}) }
                        }
                    }
                }
                ui.waitUntil(12000) { AppState.state.value.files.size == 50 }
                waitForAlbumText("+ LRV")
                fun open() = ui.onNodeWithContentDescription("查找作品").performScrollTo().performClick()
                fun date(day: String) {
                    ui.waitUntil(8000) { ui.onAllNodesWithText(day).fetchSemanticsNodes().isNotEmpty() }
                    ui.onNodeWithText(day).performScrollTo().performClick()
                }
                open()
                ui.onNode(hasSetTextAction()).assertDoesNotExist()
                date("2026-09-11")
                snap("search")
                ui.onNodeWithText("应用").performClick()
                ui.onNodeWithText("LRV").assertIsDisplayed()
                ui.onNodeWithText("2  ·  2026-09-11").assertIsDisplayed()
                ui.onNodeWithText("清除筛选").performClick()
                ui.onNodeWithText("+ LRV").assertIsDisplayed()
                open()
                ui.onNodeWithText("文件名、日期或编号").performClick()
                ui.onNode(hasSetTextAction()).performTextReplacement("lrv 09-13")
                ui.onNode(hasSetTextAction()).performImeAction()
                ui.onNodeWithText("应用").performClick()
                ui.onNodeWithText("已加载的页面中没有匹配的作品").assertIsDisplayed()
                ui.onNodeWithText("加载更多").performClick()
                ui.waitUntil(12000) { AppState.state.value.files.size == 52 }
                waitForAlbumText("1  ·  lrv 09-13")
                ui.onNodeWithText("LRV").assertIsDisplayed()
                open()
                ui.onNodeWithText("清空").performClick()
                ui.onNode(hasContentDescription("返回") and hasAnyAncestor(isDialog())).performClick()
                ui.onNodeWithText("1  ·  lrv 09-13").assertIsDisplayed()
                ui.onNodeWithText("清除筛选").performClick()
                ui.onNodeWithText("+ LRV").assertIsDisplayed()
                assertFalse(peer.capturing)
                assertEquals(0, peer.shots)
            } finally {
                ui.runOnUiThread { ui.activity.setContent {}; CameraManager.disconnect() }
            }
        }
    }

    @Test fun lensMenuAndOptionPickerRequireCameraConfirmation() {
        val json = """
            {
              "FisheyesTest":{
                "photo_sub_mode":["PHOTO_SINGLE"],"video_sub_mode":["VIDEO_NORMAL"],
                "PHOTO_SINGLE":{"support_attrs":["photo_resolution"],"photo_resolution":{"list":{"default":["5984_5984","2976_2976"]}}},
                "VIDEO_NORMAL":{"support_attrs":["record_resolution","white_balance"],
                  "record_resolution":{"list":{"default":["3840_2160_60","3840_2160_30","1920_1080_30"]}},
                  "white_balance":{"list":{"default":["0","2000","4000","6000"]}}}
              },
              "SphereTest":{
                "photo_sub_mode":["PHOTO_SINGLE"],"video_sub_mode":["VIDEO_NORMAL","VIDEO_TIMELAPSE"],
                "PHOTO_SINGLE":{},"VIDEO_NORMAL":{},
                "VIDEO_TIMELAPSE":{"support_attrs":["lapse_time"],"lapse_time":{"list":{"default":["2","5","10"]}}}
              }
            }
        """.trimIndent().toByteArray()
        val state = AppState.state
        LoopbackCamera(emptyList(), true, json).use { peer ->
            peer.activeSensor = 2
            try {
                ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", port = peer.port) }
                ui.waitUntil(12000) { state.value.initialized }
                assertTrue(state.value.profiled)
                assertEquals(2, state.value.supportedModes.size)
                ui.runOnUiThread {
                    ui.activity.setContent {
                        CompositionLocalProvider(LocalIsZh provides true) {
                            Insta360WearTheme(true) { DeviceSettingsScreen({}, {}) }
                        }
                    }
                }
                ui.waitUntil(12000) { state.value.settingChoices.containsKey(31) }
                snap("lens")
                ui.onNodeWithText("分辨率").performScrollTo().performClick()
                ui.onNodeWithText("4K  60 fps").assertIsDisplayed()
                snap("resolution")
                peer.acceptPropertyChanges = false
                ui.onNodeWithText("4K  60 fps").performClick()
                ui.waitUntil(12000) { !state.value.settingBusy && state.value.message == "Camera did not confirm the setting" }
                assertEquals(24, state.value.properties[31])
                peer.acceptPropertyChanges = true
                ui.onNodeWithText("4K  60 fps").performClick()
                ui.waitUntil(12000) { !state.value.settingBusy && state.value.properties[31] == 23 }
                ui.waitForIdle()
                assertEquals(23, peer.resolution)
                assertEquals(4321, state.value.remainingSeconds)
                ui.onNodeWithText("360°").performScrollTo().performClick()
                ui.waitUntil(12000) { !state.value.settingBusy && state.value.activeSensor == 3 && !state.value.readingSettings }
                assertEquals(3, state.value.supportedModes.size)
                ui.runOnUiThread { CameraManager.selectMode(com.insta360wear.app.core.protocol.ShootingMode.TIMELAPSE) }
                ui.waitUntil(12000) { state.value.properties[-4] == 2000 }
                ui.onNodeWithText("拍摄间隔").performScrollTo().performClick()
                ui.onNode(hasText("5 s") and hasAnyAncestor(isDialog())).performClick()
                ui.waitUntil(12000) { state.value.properties[-4] == 5000 }
                assertEquals(5000L, peer.lapseMs)
                assertFalse(peer.capturing)
                assertEquals(0, peer.shots)
            } finally {
                ui.runOnUiThread { CameraManager.disconnect() }
            }
        }
    }

    /** Optional screenshots contain only dedicated fixtures. No real library or previously paired camera is shown. */
    private fun snap(label: String) {
        val save = InstrumentationRegistry.getArguments().getString("screenshots") == "true"
        val movie = label == "crop-movie"
        if (!save && !label.startsWith("motion") && label != "grade" && !movie) return
        ui.waitForIdle()
        SystemClock.sleep(if (label.startsWith("motion") || label == "grade" || movie) 800 else 300)
        val bitmap = if (label in listOf("resolution", "grade", "watermark", "music", "filmstrip", "presets", "search", "crop", "quality") ||
            label.startsWith("motion") || movie) {
            // captureToImage does not support dialog windows on the API 27 watch.
            ui.onNode(isDialog()).assertIsDisplayed()
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            // UiAutomation can take several frames to publish a new dialog's accessibility tree.
            val expected = ui.activity.packageName
            ui.waitUntil(6000) { automation.rootInActiveWindow?.packageName?.toString() == expected }
            check(automation.rootInActiveWindow?.packageName?.toString() == expected)
            requireNotNull(automation.takeScreenshot())
        } else ui.onRoot().captureToImage().asAndroidBitmap()
        if (save) {
            val file = File(ui.activity.cacheDir, "check-$label.png")
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        if (movie) {
            val bounds = ui.onNodeWithContentDescription("Crop preview").fetchSemanticsNode().boundsInWindow
            val pixel = bitmap.getPixel(bounds.center.x.toInt(), bounds.center.y.toInt())
            assertTrue("Expected bright right half after drag", android.graphics.Color.red(pixel) > 150)
        }
        if (label == "grade") {
            val p = bitmap.getPixel(bitmap.width * 3 / 4, bitmap.height * 3 / 8)
            assertTrue("Paused preview not showing warm test pattern: ${Integer.toHexString(p)}",
                android.graphics.Color.red(p) > 135 && android.graphics.Color.red(p) > android.graphics.Color.blue(p) + 20)
        }
        if (label.startsWith("motion")) {
            // An unclipped SurfaceView can clear a toolbar that still passes assertIsDisplayed().
            val bounds = ui.onNodeWithText(if (label == "motion") "取消" else "应用").fetchSemanticsNode().boundsInWindow
            var visible = 0
            for (y in bounds.top.toInt() until bounds.bottom.toInt()) for (x in bounds.left.toInt() until bounds.right.toInt()) {
                if (android.graphics.Color.red(bitmap.getPixel(x, y)) > 150) visible++
            }
            assertTrue("Missing visible toolbar in $label, text pixels: $visible", visible > 12)
        }
    }

    @Test fun lockGuardsRecordingAndWatchMarksCanTrimWithoutSendingCommands() {
        val name = "marks-test-${System.nanoTime()}"
        val store = HighlightStore(ui.activity.getSharedPreferences(name, 0))
        val state = AppState.state
        LoopbackCamera(emptyList(), true).use { camera ->
            try {
                camera.cameraState = ShootingMode.VIDEO.status
                ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", port = camera.port) }
                ui.waitUntil(12000) { state.value.initialized && state.value.recording }
                var picker by mutableStateOf(false)
                var selected: Long? = null
                var range: LongRange? = null
                ui.runOnUiThread {
                    ui.activity.setContent {
                        CompositionLocalProvider(LocalIsZh provides true, LocalHighlightStore provides store) {
                            Insta360WearTheme(true) {
                                if (!picker) CaptureScreen({}, {})
                                else HighlightAction(28000L, true) { ms, trim -> selected = ms; range = trim }
                            }
                        }
                    }
                }
                ui.onNodeWithText("标记精彩时刻").performClick()
                ui.waitForIdle()
                val time = store.list().single().points.single()
                assertTrue(time in 1000L..15000L)
                snap("highlight")
                ui.onNodeWithContentDescription("锁定拍摄操作").performClick()
                ui.onNodeWithText("长按解锁").performClick()
                ui.onNodeWithContentDescription("停止录像").assertDoesNotExist()
                ui.onNodeWithText("标记精彩时刻").assertDoesNotExist()
                ui.onNodeWithText("长按解锁").performTouchInput { longClick() }
                ui.onNodeWithContentDescription("停止录像").assertIsDisplayed()
                ui.onNodeWithContentDescription("锁定拍摄操作").performClick()
                camera.cameraState = 0
                ui.waitUntil(14000) { !state.value.recording }
                ui.onNodeWithText("长按解锁").assertDoesNotExist()
                ui.onNodeWithContentDescription("快门").assertIsDisplayed()
                assertNull(state.value.recordingStartedAt)
                assertFalse(camera.commands.any { it == 4 || it == 5 || it == 97 })
                ui.runOnUiThread { picker = true }
                ui.onNodeWithText("精彩时刻").performClick()
                ui.onNodeWithText("跳转").performClick()
                ui.waitForIdle()
                assertEquals(time, selected)
                assertNull(range)
                ui.onNodeWithText("精彩时刻").performClick()
                ui.onNodeWithText("截取前后").performClick()
                ui.waitForIdle()
                assertEquals(Highlights.around(time, 28000L), range)
                ui.onNodeWithText("精彩时刻").performClick()
                ui.onNodeWithText("删除").performClick()
                ui.onAllNodesWithText("删除").onLast().performClick()
                ui.waitUntil(5000) { store.list().isEmpty() }
            } finally {
                ui.runOnUiThread { CameraManager.disconnect() }
                ui.activity.deleteSharedPreferences(name)
            }
        }
    }

    @Test fun dashcamRequiresFreshConfirmationAndCanStopFromWatch() {
        val settings = SettingsPrefs.state.value
        val profile = """{"Sphere":{"photo_sub_mode":["PHOTO_SINGLE"],
            "video_sub_mode":["VIDEO_NORMAL","VIDEO_DASHCAM","VIDEO_GIMBAL"],
            "PHOTO_SINGLE":{},"VIDEO_NORMAL":{},"VIDEO_DASHCAM":{},"VIDEO_GIMBAL":{}}}"""
        LoopbackCamera(emptyList(), true, profile.toByteArray()).use { camera ->
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 0) }
                    CameraManager.connectDirect("127.0.0.1", port = camera.port)
                }
                ui.waitUntil(12000) { AppState.state.value.initialized }
                ui.runOnUiThread {
                    ui.activity.setContent {
                        CompositionLocalProvider(LocalIsZh provides false) {
                            Insta360WearTheme(true) { CaptureScreen({}, {}) }
                        }
                    }
                }
                ui.onNodeWithContentDescription("Shooting modes").performClick()
                ui.onNodeWithText("Gimbal video").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Dashcam").performScrollTo().performClick()
                ui.runOnUiThread {
                    CameraManager.shutter()
                    CameraManager.shutter(ShootingMode.LOOP)
                    assertFalse(AppState.state.value.captureBusy)
                }
                ui.onNodeWithContentDescription("Shutter").performClick()
                ui.onNodeWithText("older dashcam", substring = true).assertIsDisplayed()
                ui.onNodeWithText("Cancel").performClick()
                assertFalse(camera.capturing)
                ui.onNodeWithContentDescription("Shutter").performClick()
                ui.onNodeWithText("Start").performClick()
                ui.waitUntil(15000) { AppState.state.value.recording && !AppState.state.value.captureBusy }
                assertEquals(29, camera.cameraState)
                assertEquals(1, camera.commands.count { it == 4 })
                ui.runOnUiThread {
                    CameraManager.shutter(ShootingMode.DASH_CAM)
                    assertFalse(AppState.state.value.captureBusy)
                    CameraManager.shutter()
                }
                ui.waitUntil(12000) { !AppState.state.value.recording && !AppState.state.value.captureBusy }
                assertEquals(1, camera.commands.count { it == 5 })
            } finally {
                ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { settings } }
            }
        }
    }

    @Test fun cameraTimerIsIndependentFromTheCancellableWatchCountdown() {
        val prefs = SettingsPrefs.state.value
        val state = AppState.state
        val profile = """{"FisheyesTest":{"photo_sub_mode":["PHOTO_SINGLE"],"video_sub_mode":["VIDEO_NORMAL"],
            "PHOTO_SINGLE":{"support_attrs":["photography_self_timer"],
                "photography_self_timer":{"list":{"default":["0","3","5","10","15"]}}},"VIDEO_NORMAL":{}}}"""
        val source = File.createTempFile("timer-", ".mp4", ui.activity.cacheDir)
        val packets = try { SampleVideo.make(source, 320, 320) } finally { source.delete() }
        LoopbackCamera(packets, true, profile.toByteArray()).use { peer ->
            peer.activeSensor = 2
            peer.timer = 5
            peer.selectOnBody(ShootingMode.PHOTO)
            try {
                ui.runOnUiThread {
                    SettingsPrefs.update { it.copy(timerSeconds = 30, haptics = false) }
                    CameraManager.connectDirect("127.0.0.1", port = peer.port)
                    ui.activity.setContent {
                        CompositionLocalProvider(LocalIsZh provides true) {
                            Insta360WearTheme(true) { CaptureScreen({}, {}) }
                        }
                    }
                }
                ui.waitUntil(12000) { state.value.cameraTimer == 5 && state.value.previewWidth == 320 }
                ui.onNodeWithText("余 1240 张").assertIsDisplayed()
                ui.onNodeWithText("机内延时  5s").assertIsDisplayed()
                ui.onNodeWithText("30s").assertIsDisplayed()
                snap("timers")
                ui.onNodeWithContentDescription("快门").performClick()
                ui.waitUntil(4000) { state.value.countdown > 0 }
                ui.onNodeWithContentDescription("设置").assertIsNotEnabled()
                ui.onNodeWithContentDescription("快门").performClick()
                ui.waitUntil(4000) { state.value.countdown == 0 }
                assertEquals(0, peer.shots)
                assertEquals(5, peer.timer)
                ui.onNodeWithContentDescription("设置").performClick()
                ui.onNodeWithText("两段倒计时会依次进行。这里仅能取消手表倒计时。").performScrollTo().assertIsDisplayed()
                ui.waitUntil(8000) { 26 in state.value.settingChoices }
                ui.onNodeWithText("机内自拍倒计时").performScrollTo().performClick()
                ui.onNode(hasText("15 s") and hasAnyAncestor(isDialog())).performClick()
                ui.waitUntil(8000) { !state.value.settingBusy && state.value.cameraTimer == 15 }
                assertEquals(15, peer.timer)
                assertEquals(30, SettingsPrefs.state.value.timerSeconds)
                assertEquals(0, peer.shots)
                assertEquals(0, peer.commands.count { it == 7 })
            } finally { ui.runOnUiThread { CameraManager.disconnect(); SettingsPrefs.update { prefs } } }
        }
    }

    @Test fun simplifiedChineseModesAndControls() {
        LoopbackCamera(emptyList(), true).use { camera ->
            try {
                ui.runOnUiThread { CameraManager.connectDirect("127.0.0.1", port = camera.port) }
                ui.waitUntil(12000) { AppState.state.value.initialized }
                ui.runOnUiThread {
                    ui.activity.setContent {
                        CompositionLocalProvider(LocalIsZh provides true) {
                            Insta360WearTheme(true) { CaptureScreen({}, {}) }
                        }
                    }
                }
                ui.waitForIdle()
                ui.onNodeWithContentDescription(com.insta360wear.app.core.i18n.translate("Shooting modes", true)).performClick()
                ui.waitUntil(12000) { AppState.state.value.supportedModes.size == 16 && !AppState.state.value.readingSettings }
                assertTrue(AppState.state.value.supportedModes.none { it.requiresProfile })
                snap("modes")
                ui.onNodeWithText("循环录制").performScrollTo().performClick()
                ui.waitForIdle()
                assertEquals(com.insta360wear.app.core.protocol.ShootingMode.LOOP, AppState.state.value.mode)
                ui.onNodeWithContentDescription(com.insta360wear.app.core.i18n.translate("Shutter", true)).performClick()
                ui.onNodeWithText(com.insta360wear.app.core.i18n.translate("Cancel", true)).performClick()
                assertFalse(camera.capturing)
                ui.onNodeWithContentDescription(com.insta360wear.app.core.i18n.translate("Settings", true)).performClick()
                ui.waitForIdle()
                snap("controls")
                ui.onNodeWithText(com.insta360wear.app.core.i18n.translate("White balance", true)).performScrollTo().assertIsDisplayed()
                snap("properties")
                assertFalse(camera.capturing)
                assertEquals(0, camera.shots)
            } finally { ui.runOnUiThread { CameraManager.disconnect() } }
        }
    }

    @Test fun motionDialogTracksAndPreviewsBeforeChangingDraft() {
        val file = File.createTempFile("motion-ui-", ".mp4", ui.activity.cacheDir)
        try {
            SampleVideo.make(file) { bytes, i ->
                bytes.fill(60, 0, 640 * 320)
                for (y in -9..9) for (x in -9..9) if (x * x + y * y < 90) {
                    bytes[(160 + y) * 640 + 320 + x + i] = (if (x < -3 && y < 4) 112 else 215).toByte()
                }
            }
            val work = LocalWork(file, file.length(), file.lastModified(), false)
            val original = Reframe(Layout360.SPHERE, view = Viewport(zoom = 1.7f)).withKey(2700)
            var applied by mutableStateOf<Reframe?>(null)
            var open by mutableStateOf(true)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        if (open) MotionDialog(work, original, 0, 2200, 100, { open = false }) { plan, _ ->
                            applied = plan
                            open = false
                        }
                    }
                }
            }
            fun ready() = ui.waitUntil(12000) {
                ui.onAllNodes(hasText("跟踪主体") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            ready()
            ui.onNodeWithText("取消").assertIsDisplayed()
            ui.onNodeWithText("自动运镜").assertIsDisplayed()
            snap("motion")
            ui.onNodeWithText("右摇").performScrollTo().performClick()
            ui.onNodeWithText("重试").performClick()
            assertNull(applied)
            ready()
            ui.onNodeWithText("跟踪主体").performClick()
            ui.waitUntil(20000) { ui.onAllNodesWithText("应用").fetchSemanticsNodes().isNotEmpty() }
            assertNull(applied)
            ui.onNodeWithText("应用").assertIsDisplayed()
            snap("motion-review")
            ui.onNodeWithText("应用").performClick()
            ui.waitForIdle()
            val next = requireNotNull(applied)
            assertTrue(next.keys.size > 3)
            assertEquals(100L, next.keys.first().timeMs)
            assertEquals(original.keys.single(), next.keys.last())
            assertTrue(next.at(1850).yaw > .25f)
        } finally { file.delete() }
    }

    @Test fun fullscreenControlsChangeKeyframesAndKeepPreviewVisible() {
        val source = File.createTempFile("focus-", ".mp4", ui.activity.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("sound.mp4").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            val item = AlbumItem.Local(LocalWork(source, source.length(), source.lastModified(), false))
            val timeline = Playhead()
            var plan by mutableStateOf(Reframe(Layout360.FISHEYE))
            var opened by mutableStateOf(true)
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides false) {
                        if (opened) FocusEditor(plan, { plan = it }, timeline, { opened = false }) { modifier ->
                            VideoPlayer(item, modifier, timeline, plan, { plan = it }, editing = true)
                        }
                    }
                }
            }
            ui.waitUntil(12000) { timeline.ratio == 2f }
            ui.onNodeWithText("◆ +").performClick()
            ui.onNodeWithText("Keyframes").performClick()
            ui.onNodeWithText("Update keyframe").assertIsDisplayed()
            ui.onNodeWithText("Remove").performClick()
            assertTrue(plan.keys.isEmpty())
            ui.onNodeWithText("Done").performClick()
            ui.waitForIdle()
            assertFalse(opened)
        } finally { source.delete() }
    }

    @Test fun compactDeviceAndEditorLayout() {
        val source = File.createTempFile("two-tone-", ".mp4", ui.activity.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("sound.mp4").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            val item = AlbumItem.Local(LocalWork(source, source.length(), source.lastModified(), false))
            val timeline = Playhead()
            var plan by mutableStateOf(Reframe(Layout360.FISHEYE))
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        Insta360WearTheme(true) {
                            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
                                VideoPlayer(item, Modifier.fillMaxWidth().height(166.dp), timeline,
                                    plan, { plan = it }, editing = true)
                                FrameControls(plan, { plan = it }, timeline, editor = true)
                            }
                        }
                    }
                }
            }
            ui.waitUntil(12000) { timeline.ratio == 2f }
            ui.onNodeWithText("9:16").performClick()
            ui.onNodeWithText("添加关键帧").performClick()
            assertEquals(1, plan.keys.size)
            snap("editor")
            ui.runOnUiThread {
                ui.activity.setContent {
                    CompositionLocalProvider(LocalIsZh provides true) {
                        Insta360WearTheme(false) {
                            Box(Modifier.widthIn(max = 236.dp).heightIn(max = 276.dp)) { DeviceSettingsScreen({}, {}) }
                        }
                    }
                }
            }
            ui.onNodeWithText("3 s").performScrollTo().assertIsDisplayed()
            snap("narrow")
        } finally { source.delete() }
    }
}
