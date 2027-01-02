package com.insta360wear.app.core.preview

import kotlin.math.*

/**
 * Track a small patch in a perspective render centred on the previous match. Reprojecting the
 * search area each time also handles the panorama seam and the two opposing fisheye lenses.
 * No model download or retained video frames. Coordinates are in top-left image space.
 */
internal class MotionTracker(private val plan: Reframe) {
    companion object {
        const val SIZE = 96
        private const val RADIUS = 10
        const val BOX = (RADIUS * 2f + 1) / SIZE
        private const val CENTER = SIZE / 2
        private const val RANGE = 20
        private const val WIDTH = RADIUS + 1 // every second pixel in a 21x21 patch
        private const val COUNT = WIDTH * WIDTH
        private const val MIN_ENERGY = 7f * 7f * COUNT

        /** Same pitch then yaw rotation as ProjectionRenderer, followed by conversion to polar angles. */
        fun recenter(view: Viewport, dx: Int, dy: Int): Viewport {
            val s = 2f / (SIZE * view.zoom)
            val x = dx * s
            val v = -dy * s
            val y = cos(view.pitch) * v + sin(view.pitch)
            val z = cos(view.pitch) - sin(view.pitch) * v
            val yaw = view.yaw + atan2(x, z)
            return view.copy(yaw = atan2(sin(yaw), cos(yaw)), pitch = atan2(y, hypot(x, z)))
        }
    }

    private val anchor = FloatArray(COUNT)
    private val recent = FloatArray(COUNT)
    private val patch = FloatArray(COUNT)
    private val coarse = FloatArray((RANGE + 1) * (RANGE + 1))
    private var started = false
    private var center = plan.display()
    private val analysisZoom = center.zoom / min(1f, plan.size.ratio)
    val searchView get() = center.copy(zoom = analysisZoom)

    init { require(plan.active && !plan.view.planet) }

    /** Returns null on weak texture, an ambiguous match or loss of framing. Never invent a position. */
    fun observe(luma: IntArray): Viewport? {
        require(luma.size == SIZE * SIZE)
        if (!started) {
            if (!readPatch(luma, 0, 0)) return null
            patch.copyInto(anchor)
            patch.copyInto(recent)
            started = true
            return center
        }
        var best = -1f
        var dx = 0
        var dy = 0
        fun score(x: Int, y: Int): Float {
            if (!readPatch(luma, x, y)) return -1f
            var original = 0f
            var adaptive = 0f
            for (i in 0 until COUNT) {
                original += patch[i] * anchor[i]
                adaptive += patch[i] * recent[i]
            }
            if (original < .30f) return -1f
            return .35f * original + .65f * adaptive
        }
        var n = 0
        for (y in -RANGE..RANGE step 2) for (x in -RANGE..RANGE step 2) {
            val match = score(x, y)
            coarse[n++] = match
            if (match > best) { dx = x; dy = y; best = match }
        }
        val bx = dx
        val by = dy
        for (y in by - 1..by + 1) for (x in bx - 1..bx + 1) {
            val match = score(x, y)
            if (match > best) { dx = x; dy = y; best = match }
        }
        // Compare peaks at the same precision. Otherwise odd-pixel offsets favour the first peak.
        var other = -1f
        var ox = 0
        var oy = 0
        n = 0
        for (y in -RANGE..RANGE step 2) for (x in -RANGE..RANGE step 2) {
            val candidate = coarse[n++]
            if ((abs(x - dx) > RADIUS || abs(y - dy) > RADIUS) && candidate > other) {
                other = candidate; ox = x; oy = y
            }
        }
        if (other > 0f) for (y in oy - 1..oy + 1) for (x in ox - 1..ox + 1) other = max(other, score(x, y))
        if (best < .60f || other > best - .035f || abs(dx) >= RANGE || abs(dy) >= RANGE) return null
        val moved = recenter(searchView, dx, dy).copy(zoom = center.zoom)
        val bounded = plan.display(moved)
        if (abs(bounded.yaw - moved.yaw) + abs(bounded.pitch - moved.pitch) > .025f) return null
        center = bounded
        if (best >= .75f && readPatch(luma, dx, dy)) {
            var norm = 0f
            for (i in recent.indices) {
                recent[i] = recent[i] * .85f + patch[i] * .15f
                norm += recent[i] * recent[i]
            }
            val scale = 1f / sqrt(norm)
            for (i in recent.indices) recent[i] *= scale
        }
        return center
    }

    // Zero-mean normalized cross-correlation tolerates changing brightness and contrast.
    private fun readPatch(image: IntArray, x: Int, y: Int): Boolean {
        var n = 0
        var sum = 0
        var sumSq = 0
        for (row in CENTER + y - RADIUS..CENTER + y + RADIUS step 2) {
            var index = row * SIZE + CENTER + x - RADIUS
            repeat(WIDTH) {
                val pixel = image[index]
                sum += pixel
                sumSq += pixel * pixel
                patch[n++] = pixel.toFloat()
                index += 2
            }
        }
        val mean = sum.toFloat() / COUNT
        val energy = sumSq - sum * mean
        if (energy < MIN_ENERGY) return false
        val scale = 1f / sqrt(energy)
        for (i in 0 until COUNT) patch[i] = (patch[i] - mean) * scale
        return true
    }
}
