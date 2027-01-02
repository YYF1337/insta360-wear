package com.insta360wear.app.core.tools

import org.junit.Assert.*
import org.junit.Test

class TrackGeometryTest {
    private fun fix(lat: Double, lon: Double) = Fix(lat, lon, 0.0, 3f, 1000, 1000, null)

    @Test fun crossesAntimeridianAndPreservesGaps() {
        val route = requireNotNull(TrackGeometry.from(listOf(
            listOf(fix(0.0, 179.999), fix(0.0, -179.999)), emptyList(), listOf(fix(.002, -179.999)))))
        assertEquals(2, route.paths.size)
        assertEquals(222.39f, route.width, .02f)
        assertEquals(222.39f, route.height, .02f)
        assertTrue(route.paths[0].first().x < 0)
        assertTrue(route.paths[1].first().y < 0)
    }

    @Test fun emptyAndSinglePointTracks() {
        assertNull(TrackGeometry.from(listOf(emptyList())))
        val point = requireNotNull(TrackGeometry.from(listOf(listOf(fix(-23.0, -124.0)))))
        assertEquals(RoutePoint(0f, 0f), point.paths.single().single())
        assertTrue(point.width > 0f && point.height > 0f)
    }
}
