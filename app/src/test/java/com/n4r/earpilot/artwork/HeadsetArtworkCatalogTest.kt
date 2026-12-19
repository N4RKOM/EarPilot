package com.n4r.earpilot.artwork

import org.junit.Assert.assertEquals
import org.junit.Test

class HeadsetArtworkCatalogTest {
    @Test
    fun `device name is normalized for cache lookups`() {
        assertEquals("realmebudsair5pro", HeadsetArtworkCatalog.normalizeDeviceName(" realme Buds Air 5 Pro "))
        assertEquals("", HeadsetArtworkCatalog.normalizeDeviceName(null))
    }
}
