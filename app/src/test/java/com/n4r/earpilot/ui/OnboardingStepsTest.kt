package com.n4r.earpilot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingStepsTest {
    private val none = OnboardingHeadset()
    private val chosen = OnboardingHeadset(name = "realme Buds Air 5 Pro", imagesPending = true)
    private val chosenAnswered = chosen.copy(imagesPending = false)

    @Test
    fun `order is welcome, Bluetooth, headset, images, setup`() {
        assertEquals(STEP_WELCOME, onboardingEffectiveStep(0, permissionGranted = false, headset = none))
        assertEquals(STEP_BLUETOOTH, onboardingEffectiveStep(1, permissionGranted = false, headset = none))
        // Access granted: the headset is chosen next, then its pictures, and only then the final setup.
        assertEquals(STEP_HEADSET, onboardingEffectiveStep(1, permissionGranted = true, headset = none))
        assertEquals(STEP_IMAGES, onboardingEffectiveStep(1, permissionGranted = true, headset = chosen))
        assertEquals(STEP_SETUP, onboardingEffectiveStep(4, permissionGranted = true, headset = chosenAnswered))
    }

    @Test
    fun `choosing the headset advances by itself and answered pictures are not asked again`() {
        assertEquals(STEP_HEADSET, onboardingEffectiveStep(STEP_HEADSET, true, none))
        assertEquals(STEP_IMAGES, onboardingEffectiveStep(STEP_HEADSET, true, chosen))
        assertEquals(STEP_SETUP, onboardingEffectiveStep(STEP_HEADSET, true, chosenAnswered))
    }

    @Test
    fun `a headset without server pictures skips that step`() {
        val other = OnboardingHeadset(name = "Some headset", imagesPending = false)
        assertEquals(STEP_SETUP, onboardingEffectiveStep(STEP_HEADSET, true, other))
    }

    @Test
    fun `skipping the headset goes straight to setup and can come back via the welcome screen`() {
        assertEquals(STEP_SETUP, onboardingEffectiveStep(STEP_SETUP, true, none))
        assertEquals(STEP_WELCOME, onboardingEffectiveStep(STEP_WELCOME, true, chosen))
    }

    @Test
    fun `revoked access always returns to the permission step`() {
        assertEquals(STEP_BLUETOOTH, onboardingEffectiveStep(STEP_SETUP, false, chosenAnswered))
    }
}
