package com.insta360wear.app.core.preview

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class ProjectionTest {
    @Test fun denseKeyframeSearchChoosesEarlierOnTieAndHonorsSnapDistance() {
        val path = Reframe(keys = List(4096) { ViewKey(300L + it * 200, Viewport()) })
        assertNull(path.keyNear(199))
        assertSame(path.keys[0], path.keyNear(200))
        assertSame(path.keys[1999], path.keyNear(400200))
        assertSame(path.keys[2000], path.keyNear(400201))
        assertSame(path.keys.last(), path.keyNear(path.keys.last().timeMs + 100))
        assertNull(path.keyNear(path.keys.last().timeMs + 101))
    }

    @Test fun singleLensKeepsCornersInBoundsForAllFrameSizesAndZoomLevels() {
        assertTrue(Layout360.SINGLE.supports(1f))
        assertFalse(Layout360.SINGLE.supports(2f))
        assertFalse(Layout360.FISHEYE.supports(1f))
        for (size in FrameSize.entries) for (zoom in listOf(.65f, 1f, 2f, 4f)) {
            val plan = Reframe(Layout360.SINGLE, size).move(250f, 500f, zoom, 305)
            val view = plan.display()
            val edge = kotlin.math.atan(kotlin.math.hypot(size.ratio, 1f) / zoom)
            assertTrue(view.singleFisheye && !view.dual && !view.planet)
            assertTrue(edge + kotlin.math.hypot(view.yaw, view.pitch) < 1.621f)
            assertTrue(view.yaw < 0 && view.pitch > 0)
        }
    }

    @Test fun seamUsesShortPathAndHoldsAtEnds() {
        val start = Reframe(Layout360.SPHERE, view = Viewport(yaw = 3.05f, zoom = 2f)).withKey(500)
        val plan = start.copy(view = Viewport(yaw = -3.05f, zoom = 1f)).withKey(1500)
        assertEquals(2f, plan.at(0).zoom)
        assertEquals(1f, plan.at(2000).zoom)
        assertEquals(1.5f, plan.at(1000).zoom)
        assertEquals(PI.toFloat(), abs(plan.at(1000).yaw), .0001f)
        assertTrue(plan.at(1000).spherical)
        assertFalse(plan.at(1000).dual)
    }

    @Test fun updatesAtSameTimeAndClampsGesture() {
        val plan = Reframe(Layout360.FISHEYE).withKey(600)
        val next = plan.copy(view = plan.view.move(40f, 1_000f, 16f, 300)).withKey(550)
        assertEquals(1, next.keys.size)
        assertTrue(next.at(600).dual)
        assertEquals(4f, next.at(600).zoom)
        assertEquals(PI.toFloat() / 2f, next.at(600).pitch)
        assertFalse(canProject(16f / 9))
        assertTrue(canProject(2f))
    }
}
