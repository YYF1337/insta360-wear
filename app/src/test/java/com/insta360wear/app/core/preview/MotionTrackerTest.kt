package com.insta360wear.app.core.preview

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class MotionTrackerTest {
    private val plan = Reframe(Layout360.SPHERE, view = Viewport(zoom = 1.5f))

    private fun image(dx: Int, dy: Int, light: Int = 0, repeat: Boolean = false): IntArray {
        val size = MotionTracker.SIZE
        val data = IntArray(size * size) { 25 + light }
        for (ox in if (repeat) listOf(dx, -dx) else listOf(dx)) {
            for (x in -8..8) for (y in -9..9) if (x * x + y * y < 75) {
                data[(size / 2 + y + dy) * size + size / 2 + ox + x] =
                    (if (x <= 2 && y >= -3) 130 else 210) + light
            }
        }
        return data
    }

    @Test fun matchesDespiteLightChangesAndRejectsFlatOrAmbiguousFrames() {
        val tracker = MotionTracker(plan)
        assertNull(tracker.observe(IntArray(96 * 96)))
        assertEquals(plan.display(), tracker.observe(image(0, 0)))
        val moved = requireNotNull(tracker.observe(image(7, -5, light = 25)))
        assertEquals(atan(7 / 72f), moved.yaw, .001f)
        assertTrue(moved.pitch > 0)
        assertNull(tracker.observe(image(13, 0, repeat = true)))
        assertNull(tracker.observe(IntArray(96 * 96)))
    }

    @Test fun preservesOutsideKeysAndInterpolatesThroughTheSeamWithoutStopping() {
        val original = plan.withKey(100).withKey(990).withKey(1900).withKey(5120)
        val movement = MotionPreset.ORBIT.path(original, 1000, 5000)
        val result = movement.addTo(original)
        assertEquals(listOf(100L, 990L, 1000L, 2000L, 3000L, 4000L, 5000L, 5120L), result.keys.map { it.timeMs })
        assertEquals(PI.toFloat(), abs(result.at(3000).yaw), .0001f)
        val step = wrapAngle(result.at(3010).yaw - result.at(2990).yaw)
        assertTrue(step in .029f.. .034f)
        assertEquals(4, original.keys.size)
    }

    @Test fun smoothsSamplesAcrossSeamAndClampsZoomAtReversal() {
        val track = MotionPath.tracked(List(5) { index ->
            ViewKey(125L * index, Viewport(yaw = wrapAngle(3f + index * .07f)))
        }, lost = true)
        assertEquals(3, track.keys.size)
        assertEquals(3.14f, track.keys[1].view.yaw, .001f)
        val path = plan.copy(keys = listOf(ViewKey(0, Viewport(zoom = .8f)), ViewKey(100, Viewport(zoom = 4f)),
            ViewKey(1000, Viewport(zoom = 1.2f)), ViewKey(1500, Viewport(zoom = .65f))))
        for (i in 0..1500) assertTrue(path.at(i.toLong()).zoom in .65f..4f)
        assertFalse(MotionPreset.ORBIT.available(plan.copy(layout = Layout360.SINGLE)))
        assertThrows(IllegalArgumentException::class.java) { MotionPath.tracked(track.keys.take(2), true) }
    }
}
