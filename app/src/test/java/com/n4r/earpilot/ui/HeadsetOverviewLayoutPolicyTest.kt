package com.n4r.earpilot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadsetOverviewLayoutPolicyTest {
    @Test
    fun narrowPhones_useCompactOverview() {
        assertTrue(usesCompactHeadsetOverview(widthDp = 320f, heightDp = 720f, fontScale = 1f))
        assertTrue(usesCompactHeadsetOverview(widthDp = 374.9f, heightDp = 800f, fontScale = 1f))
        assertFalse(usesCompactHeadsetOverview(widthDp = 375f, heightDp = 800f, fontScale = 1f))
    }

    @Test
    fun lowLandscapeAndLargeText_useCompactOverview() {
        assertTrue(usesCompactHeadsetOverview(widthDp = 800f, heightDp = 500f, fontScale = 1f))
        assertTrue(usesCompactHeadsetOverview(widthDp = 430f, heightDp = 800f, fontScale = 1.2f))
        assertFalse(usesCompactHeadsetOverview(widthDp = 430f, heightDp = 800f, fontScale = 1.19f))
    }

    @Test
    fun screenMargins_followMaterialWindowClasses() {
        assertEquals(16f, headsetOverviewHorizontalPadding(599.9f))
        assertEquals(24f, headsetOverviewHorizontalPadding(600f))
        assertEquals(24f, headsetOverviewHorizontalPadding(840f))
    }
}
