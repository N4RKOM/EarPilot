package com.n4r.earpilot.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RealmeRusCryptoTest {
    @Test
    fun `AES GCM request envelope round trips`() {
        val key = ByteArray(32) { it.toByte() }
        val plaintext = "{\"typeList\":[\"rus_img_realme Buds Air 5 Pro\"],\"queryType\":1}"

        val encrypted = RealmeRusCrypto.encryptAesGcm(plaintext, key)

        assertEquals(plaintext, RealmeRusCrypto.decryptAesGcm(encrypted, key))
    }

    @Test
    fun `artwork URLs are restricted to Realme HTTPS CDN`() {
        assertTrue(RealmeRusClient.isAllowedAssetUrl("https://r35.realme.net/object.png"))
        assertTrue(RealmeRusClient.isAllowedAssetUrl("https://realme.net/object.png"))
        assertFalse(RealmeRusClient.isAllowedAssetUrl("http://r35.realme.net/object.png"))
        assertFalse(RealmeRusClient.isAllowedAssetUrl("https://realme.net.example.org/object.png"))
        assertFalse(RealmeRusClient.isAllowedAssetUrl("https://user@r35.realme.net/object.png"))
    }
}
