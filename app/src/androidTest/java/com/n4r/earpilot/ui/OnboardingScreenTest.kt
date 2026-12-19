package com.n4r.earpilot.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import com.n4r.earpilot.R
import com.n4r.earpilot.ui.theme.RlmeTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OnboardingScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun onboarding_explainsLocalPrivacyAndRequiresExplicitContinue() {
        var continued = false
        composeRule.setContent {
            RlmeTheme {
                OnboardingScreen(onContinue = { continued = true })
            }
        }

        composeRule.onNodeWithText(appString(R.string.onboarding_bluetooth_title)).assertIsDisplayed()
        composeRule.onNodeWithText(appString(R.string.onboarding_safety_title)).assertIsDisplayed()
        composeRule.onNodeWithText(appString(R.string.onboarding_setup_title)).assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_continue").performClick()

        composeRule.runOnIdle { assertTrue(continued) }
    }

    @Test
    fun bluetoothPermission_isRequestedOnlyAfterUserAction() {
        var requested = false
        composeRule.setContent {
            RlmeTheme {
                BluetoothPermissionScreen(onRequestPermission = { requested = true })
            }
        }

        composeRule.onNodeWithTag("request_bluetooth_permission").assertIsDisplayed().performClick()

        composeRule.runOnIdle { assertTrue(requested) }
    }

    @Test
    fun onboarding_waitsForPermissionAndExplicitFinalConfirmation() {
        var step by mutableStateOf(0)
        var permission by mutableStateOf(false)
        var requested = false
        var completed = false
        composeRule.setContent {
            RlmeTheme {
                OnboardingFlow(
                    step, permission, true,
                    onStepChange = { step = it },
                    onRequestPermission = { requested = true },
                    onBackgroundServiceChange = {},
                    onComplete = { completed = true },
                    headsetContent = { _, onSkip -> StubStep("stub_headset_skip", onSkip) },
                )
            }
        }
        composeRule.onNodeWithTag("onboarding_continue").performScrollTo().performClick()
        composeRule.runOnIdle { assertFalse(completed); assertEquals(1, step) }
        composeRule.onNodeWithTag("request_bluetooth_permission").performScrollTo().performClick()
        composeRule.runOnIdle { assertTrue(requested); assertFalse(completed) }
        composeRule.onNodeWithTag("onboarding_finish").assertDoesNotExist()
        composeRule.onNodeWithTag("stub_headset_skip").assertDoesNotExist()
        composeRule.runOnIdle { permission = true }
        // After access comes the headset choice, not the final setup.
        composeRule.onNodeWithTag("onboarding_finish").assertDoesNotExist()
        composeRule.onNodeWithTag("stub_headset_skip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("onboarding_finish").performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { assertFalse(completed) }
        composeRule.onNodeWithTag("onboarding_finish").performClick()
        composeRule.runOnIdle { assertTrue(completed) }
    }

    @Test
    fun onboarding_asksForPicturesAfterTheHeadsetAndBeforeFinalSetup() {
        var step by mutableStateOf(1)
        var headset by mutableStateOf(OnboardingHeadset())
        composeRule.setContent {
            RlmeTheme {
                OnboardingFlow(
                    step, true, true,
                    onStepChange = { step = it },
                    onRequestPermission = {},
                    onBackgroundServiceChange = {},
                    onComplete = {},
                    headset = headset,
                    headsetContent = { _, onSkip -> StubStep("stub_headset_skip", onSkip) },
                    imagesContent = { name, _, onFinish ->
                        androidx.compose.material3.Text(name, Modifier.testTag("stub_images_name"))
                        StubStep("stub_images_finish", onFinish)
                    },
                )
            }
        }
        composeRule.onNodeWithTag("stub_headset_skip").assertIsDisplayed()
        // Choosing a headset moves on to its pictures, which show that headset's name.
        composeRule.runOnIdle { headset = OnboardingHeadset("realme Buds Air 5 Pro", imagesPending = true) }
        composeRule.onNodeWithTag("stub_images_name").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_finish").assertDoesNotExist()
        composeRule.onNodeWithTag("stub_images_finish").performClick()
        composeRule.runOnIdle { assertEquals(STEP_SETUP, step) }
        composeRule.onNodeWithTag("onboarding_finish").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun onboarding_existingPermissionDoesNotSkipFinalSetup() {
        var completed = false
        composeRule.setContent {
            RlmeTheme {
                OnboardingFlow(STEP_SETUP, true, true, {}, {}, {}, { completed = true })
            }
        }
        composeRule.onNodeWithTag("onboarding_finish").performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { assertFalse(completed) }
    }

    @Test
    fun finalSetupPreview_showsTheChosenHeadsetNotAHardcodedModel() {
        composeRule.setContent {
            RlmeTheme {
                OnboardingSetupScreen(
                    backgroundService = true,
                    onBackgroundServiceChange = {},
                    onBack = {},
                    onContinue = {},
                    headsetName = "My Test Buds",
                )
            }
        }
        composeRule.onAllNodesWithText("My Test Buds").onFirst().performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("realme Buds Air 5 Pro").assertCountEquals(0)
    }

    @androidx.compose.runtime.Composable
    private fun StubStep(tag: String, onClick: () -> Unit) {
        androidx.compose.material3.Button(onClick = onClick, modifier = Modifier.testTag(tag)) {
            androidx.compose.material3.Text("next")
        }
    }
}
