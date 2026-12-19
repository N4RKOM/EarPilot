package com.n4r.earpilot.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StringResourcesParityTest {
    @Test
    fun `russian and english string resources have matching keys`() {
        val russian = stringResources("values")
        val english = stringResources("values-en")

        assertEquals(russian.keys, english.keys)
    }

    @Test
    fun `primary navigation and device summary are translated`() {
        val russian = stringResources("values")
        val english = stringResources("values-en")
        val primaryKeys = setOf(
            "headset_switcher_title",
            "headset_switcher_manage",
            "nav_settings",
            "page_battery_history",
            "page_find_earbuds",
            "devices_nearby",
            "devices_status_connected",
            "battery_left",
            "battery_case",
            "battery_right",
            "headset_status_active",
            "find_title",
            "find_both_action",
            "ear_fit_title",
            "ear_fit_status_good",
            "controls_inactive_title",
            "controls_connections_title",
            "hearing_title",
            "hearing_start_setup",
            "hearing_result_title",
            "device_info_connection",
            "diagnostics_device_state",
            "audio_native_title",
            "eq_title",
            "headset_not_selected",
            "devices_fast_pair_case_closed",
            "protocol_identify_tl",
            "logs_show_raw_detail",
            "ble_services_title",
            "message_error_generic",
            "message_all_settings_updated",
            "action_open_bluetooth_settings",
        )

        primaryKeys.forEach { key ->
            val russianValue = requireNotNull(russian[key]) { "Missing Russian text for $key" }
            val englishValue = requireNotNull(english[key]) { "Missing English text for $key" }
            assertTrue("Expected Russian text for $key", russianValue.contains(CYRILLIC))
            assertFalse("English text contains Cyrillic for $key", englishValue.contains(CYRILLIC))
            assertTrue("Missing English text for $key", englishValue.isNotBlank())
        }
    }

    private fun stringResources(directory: String): Map<String, String> {
        val file = resourceFile(directory)
        return STRING_PATTERN.findAll(file.readText())
            .associate { match -> match.groupValues[1] to match.groupValues[2].trim() }
    }

    private fun resourceFile(directory: String): File {
        val relativePath = "src/main/res/$directory/strings.xml"
        return sequenceOf(File(relativePath), File("app/$relativePath"))
            .firstOrNull(File::isFile)
            ?: error("Cannot find $relativePath from ${File(".").absolutePath}")
    }

    private companion object {
        val STRING_PATTERN = Regex("<string\\s+name=\"([^\"]+)\"[^>]*>(.*?)</string>")
        val CYRILLIC = Regex("[А-Яа-яЁё]")
    }
}
