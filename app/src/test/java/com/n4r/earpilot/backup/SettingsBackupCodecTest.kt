package com.n4r.earpilot.backup

import com.n4r.earpilot.protocol.HearingEar
import com.n4r.earpilot.protocol.HearingProfile
import com.n4r.earpilot.protocol.HearingProfileLibrary
import com.n4r.earpilot.protocol.HearingThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupCodecTest {
    @Test
    fun `round trip keeps settings and hearing profiles with non-ascii names`() {
        val backup = SettingsBackup(
            settings = mapOf("ui.background_service" to false, "connection.auto_reconnect" to true),
            hearingLibraries = mapOf(
                ADDRESS to HearingProfileLibrary(listOf(profile(7, "Профиль · метро", 100)), selectedUid = 7),
            ),
        )

        val encoded = SettingsBackupCodec.encode(backup)
        val decoded = SettingsBackupCodec.decode(encoded)

        assertTrue(encoded.startsWith("EarPilot backup v1\n"))
        assertEquals(backup, decoded)
    }

    @Test
    fun `backups made before the rename still load`() {
        val decoded = SettingsBackupCodec.decode("RLME Connect backup v1\nsetting.ui.fast_discovery=true")

        assertEquals(mapOf("ui.fast_discovery" to true), decoded.settings)
    }

    @Test
    fun `foreign or damaged files are rejected before anything is applied`() {
        assertThrows(IllegalArgumentException::class.java) {
            SettingsBackupCodec.decode("hello")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsBackupCodec.decode("RLME Connect backup v1\nsetting.ui.dynamic_color=maybe")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsBackupCodec.decode("RLME Connect backup v1\nhearing.NOT-A-MAC=AAAA")
        }
    }

    @Test
    fun `unknown entries from newer versions are ignored`() {
        val decoded = SettingsBackupCodec.decode(
            "RLME Connect backup v1\nfuture.feature=1\nsetting.ui.fast_discovery=true",
        )

        assertEquals(mapOf("ui.fast_discovery" to true), decoded.settings)
        assertTrue(decoded.hearingLibraries.isEmpty())
    }

    @Test
    fun `merge adds new profiles, keeps local ones and the local selection`() {
        val local = HearingProfileLibrary(listOf(profile(1, "Local", 200)), selectedUid = 1)
        val imported = HearingProfileLibrary(
            listOf(profile(1, "Old copy", 50), profile(2, "Imported", 300)),
            selectedUid = 2,
        )

        val merged = SettingsBackupCodec.mergeHearingLibraries(local, imported, maxProfiles = 10)

        assertEquals(listOf(2, 1), merged.profiles.map(HearingProfile::uid))
        assertEquals("Local", merged.profiles.single { it.uid == 1 }.name)
        assertEquals(1, merged.selectedUid)
    }

    @Test
    fun `merge respects the library limit and uses imported selection when none is local`() {
        val imported = HearingProfileLibrary(
            (1..5).map { profile(it, "P$it", it * 10L) },
            selectedUid = 5,
        )

        val merged = SettingsBackupCodec.mergeHearingLibraries(HearingProfileLibrary(), imported, maxProfiles = 3)

        assertEquals(listOf(5, 4, 3), merged.profiles.map(HearingProfile::uid))
        assertEquals(5, merged.selectedUid)
    }

    private fun profile(uid: Int, name: String, createdAt: Long) = HearingProfile(
        uid = uid,
        name = name,
        createdAtMillis = createdAt,
        thresholds = HearingEar.entries.flatMap { ear ->
            (1..6).map { frequency -> HearingThreshold(ear, frequency, 20 + frequency) }
        },
    )

    private companion object {
        const val ADDRESS = "84:0F:2A:AC:9F:7E"
    }

    @Test
    fun `scenarios travel as an opaque block and stay absent when there are none`() {
        val json = """{"version":1,"scenarios":[{"id":"a","name":"Дома"}]}"""
        val text = SettingsBackupCodec.encode(SettingsBackup(settings = mapOf("x" to true), scenariosJson = json))
        assertEquals(json, SettingsBackupCodec.decode(text).scenariosJson)
        val empty = SettingsBackupCodec.encode(SettingsBackup(settings = mapOf("x" to true)))
        assertEquals(null, SettingsBackupCodec.decode(empty).scenariosJson)
    }
}
