package com.n4r.earpilot.ui

import com.n4r.earpilot.artwork.ArtworkTransfer
import com.n4r.earpilot.artwork.isArtworkEligibleModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagesSetupPhaseTest {
    private val name = "realme Buds Air 5 Pro"

    @Test
    fun `downloads off always asks first`() {
        assertEquals(ImagesSetupPhase.Prompt, imagesSetupPhase(false, ArtworkTransfer.Done(name), name))
    }

    @Test
    fun `downloads on without a result for this headset shows progress`() {
        assertEquals(ImagesSetupPhase.Loading(0, 0), imagesSetupPhase(true, ArtworkTransfer.Idle, name))
        assertEquals(
            ImagesSetupPhase.Loading(0, 0),
            imagesSetupPhase(true, ArtworkTransfer.Done("realme Buds T300"), name),
        )
    }

    @Test
    fun `progress and results map to their phases`() {
        assertEquals(ImagesSetupPhase.Loading(2, 4), imagesSetupPhase(true, ArtworkTransfer.Loading(name, 2, 4), name))
        assertEquals(ImagesSetupPhase.Done, imagesSetupPhase(true, ArtworkTransfer.Done(name), name))
        assertEquals(ImagesSetupPhase.Unavailable, imagesSetupPhase(true, ArtworkTransfer.Unavailable(name), name))
        assertEquals(ImagesSetupPhase.Failed, imagesSetupPhase(true, ArtworkTransfer.Failed(name), name))
    }

    @Test
    fun `only realme family names are eligible for the server lookup`() {
        assertTrue(isArtworkEligibleModel("realme Buds Air 5 Pro"))
        assertTrue(isArtworkEligibleModel("RMA2201"))
        assertFalse(isArtworkEligibleModel("Sony WH-1000XM5"))
        assertFalse(isArtworkEligibleModel("ab"))
    }
}
