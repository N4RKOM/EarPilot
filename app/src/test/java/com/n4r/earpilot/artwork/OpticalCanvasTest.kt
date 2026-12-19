package com.n4r.earpilot.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OpticalCanvasTest {
    @Test
    fun `symmetric content keeps equal padding on every side`() {
        val canvas = opticalCanvas(
            left = 10, top = 20, right = 110, bottom = 80,
            centroidX = 60f, centroidY = 50f,
            padding = 4,
        )

        assertEquals(OpticalCanvas(width = 108, height = 68, offsetX = 4, offsetY = 4), canvas)
    }

    @Test
    fun `asymmetric earbud puts its centroid in the middle without cropping`() {
        // Measured on Air 5 Pro left earbud: mass sits left of and above the box centre.
        val left = 30
        val top = 150
        val right = 183
        val bottom = 330
        val centroidX = 91.5f
        val centroidY = 223.8f

        val canvas = opticalCanvas(left, top, right, bottom, centroidX, centroidY, padding = 6)

        val centroidInCanvasX = canvas.offsetX + (centroidX - left)
        val centroidInCanvasY = canvas.offsetY + (centroidY - top)
        assertTrue(abs(centroidInCanvasX - canvas.width / 2f) <= 1f)
        assertTrue(abs(centroidInCanvasY - canvas.height / 2f) <= 1f)
        assertTrue(canvas.offsetX >= 0 && canvas.offsetY >= 0)
        assertTrue(canvas.offsetX + (right - left) <= canvas.width)
        assertTrue(canvas.offsetY + (bottom - top) <= canvas.height)
    }

    @Test
    fun `focus lands on the earbud body, not between body and stem`() {
        val width = 100
        val height = 100
        // Body: circle of radius 20 at (40, 40). Stem: 6 px wide bar along the right side.
        val opaque = BooleanArray(width * height) { index ->
            val x = index % width + 0.5f
            val y = index / width + 0.5f
            val inBody = (x - 40f) * (x - 40f) + (y - 40f) * (y - 40f) <= 400f
            val inStem = x in 62f..68f && y in 20f..95f
            inBody || inStem
        }

        val focus = requireNotNull(findArtworkFocus(opaque, width, height))

        assertTrue(abs(focus.x - 40f) <= 1.5f)
        assertTrue(abs(focus.y - 40f) <= 1.5f)
        assertTrue(focus.radius in 17f..21f)
    }

    @Test
    fun `fully transparent artwork has no focus`() {
        assertEquals(null, findArtworkFocus(BooleanArray(16), width = 4, height = 4))
    }
}
