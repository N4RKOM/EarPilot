package com.n4r.earpilot.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealmeRusClientColorTest {
    private val client = RealmeRusClient()
    private val key = "rus_img_realme Buds Air 5 Pro"

    private fun response(vararg colors: Int): String {
        val images = colors.joinToString(",") { color ->
            """
            "img_${color}_left": "https://cdn.realme.net/c$color/left.png",
            "img_${color}_right": "https://cdn.realme.net/c$color/right.png",
            "img_${color}_box": "https://cdn.realme.net/c$color/box.png",
            "img_${color}_device": "https://cdn.realme.net/c$color/device.png"
            """.trimIndent()
        }
        val ids = colors.joinToString(",") { "\"$it\"" }
        return """{"status":200,"result":{"$key":{"imgIdentifiers":[$ids],$images}}}"""
    }

    @Test
    fun `colour reported by the headset wins`() {
        val urls = client.parseResponse(response(1, 2, 3), key, preferredColorId = 3)

        assertEquals(3, urls?.colorId)
        assertTrue(urls?.left.orEmpty().contains("/c3/"))
    }

    @Test
    fun `unknown or unavailable colour falls back to black then to the first one`() {
        assertEquals(2, client.parseResponse(response(1, 2, 3), key)?.colorId)
        assertEquals(2, client.parseResponse(response(1, 2, 3), key, preferredColorId = 9)?.colorId)
        assertEquals(5, client.parseResponse(response(5, 7), key, preferredColorId = 9)?.colorId)
    }

    @Test
    fun `colour with no usable images is skipped`() {
        val json = """{"status":200,"result":{"$key":{"imgIdentifiers":["3","2"],
            "img_3_left":"http://evil.example/left.png",
            "img_2_left":"https://cdn.realme.net/c2/left.png"}}}"""

        assertEquals(2, client.parseResponse(json, key, preferredColorId = 3)?.colorId)
        assertNull(client.parseResponse("""{"status":200,"result":{}}""", key, preferredColorId = 3))
    }
}
