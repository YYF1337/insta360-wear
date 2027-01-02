package com.insta360wear.app

import android.graphics.Color
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.insta360wear.app.core.media.*
import com.insta360wear.app.core.preview.*
import com.insta360wear.app.core.protocol.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

/** Offline comparison against the operator's own test photo and proxy. Neither image leaves the watch. */
class CameraReplayTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val args get() = InstrumentationRegistry.getArguments()

    @Test fun checkCachedX5ProfileAndCovers() {
        val archive = ui.activity.cacheDir.resolve("camera-parameters.bin")
            .takeIf { it.exists() } ?: ui.activity.cacheDir.resolve("camera-parameters.json")
        val profiles = requireNotNull(CameraProfiles.parse(archive.readBytes()))
        val single = requireNotNull(profiles.forLens(false)).modes
        val dual = requireNotNull(profiles.forLens(true)).modes
        assertTrue(ShootingMode.TIMELAPSE in dual && ShootingMode.TIMELAPSE !in single)
        val sizes = ProfileSettings.choices(single.getValue(ShootingMode.VIDEO), mapOf(31 to 24)).getValue(31)
        val pano = ProfileSettings.choices(dual.getValue(ShootingMode.VIDEO), mapOf(31 to 167)).getValue(31)
        assertTrue(23 in sizes && 167 !in sizes && 167 in pano && 317 in pano)
        Log.i("WearReplay", "Known modes ${single.size}/${dual.size}, video choices ${sizes.size}/${pano.size}")
        for (name in requireNotNull(args.getString("clips")).split(",")) {
            require(name == java.io.File(name).name)
            val file = LocalLibrary.directory.resolve(name)
            val data = requireNotNull(CameraThumbnail.embedded(file))
            val tile = requireNotNull(MediaPreview.decodeThumbnail(data, 220))
            assertEquals(220, tile.width)
            if (name.endsWith(".jpg", true)) {
                val ref = requireNotNull(MediaPreview.decode(file, 800))
                var error = 0.0
                var count = 0
                for (y in 0 until tile.height step 4) for (x in 0 until tile.width step 4) {
                    val a = tile.getPixel(x, y)
                    val b = ref.getPixel((x * 2 + 1) * ref.width / (tile.width * 2),
                        (y * 2 + 1) * ref.height / (tile.height * 2))
                    error += abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
                    count += 3
                }
                Log.i("WearReplay", "Cover mean absolute channel error ${error / count}")
                assertTrue(error / count < 16)
                assertTrue(isSquareSource(ref.width.toFloat() / ref.height))
                val copy = runBlocking {
                    PhotoEditor.export(file, PhotoEdit(), ui.activity.cacheDir, Reframe(Layout360.SINGLE))
                }
                try {
                    val projected = requireNotNull(MediaPreview.decode(copy, 1280))
                    assertEquals(1280, projected.width)
                    assertEquals(720, projected.height)
                    fun luminance(image: android.graphics.Bitmap, x: Int, y: Int): Int {
                        val value = image.getPixel(x, y)
                        return (Color.red(value) + Color.green(value) * 2 + Color.blue(value)) / 4
                    }
                    fun corners(image: android.graphics.Bitmap) =
                        listOf(4, image.width - 5).flatMap { x -> listOf(4, image.height - 5).map { y ->
                            luminance(image, x, y)
                        } }.average()
                    val change = abs(luminance(ref, ref.width/2, ref.height/2) - luminance(projected, 640, 360))
                    Log.i("WearReplay", "Center difference=$change, mean corner light ${corners(ref)} -> ${corners(projected)}")
                    assertTrue(change < 45)
                } finally { copy.delete() }
            } else assertEquals(123, tile.height)
        }
    }
}
