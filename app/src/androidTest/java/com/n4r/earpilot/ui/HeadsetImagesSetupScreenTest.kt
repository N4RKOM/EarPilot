package com.n4r.earpilot.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.n4r.earpilot.ui.theme.RlmeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HeadsetImagesSetupScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var downloads = 0
    private var retries = 0
    private var finished = 0

    private fun show(phase: ImagesSetupPhase) {
        composeRule.setContent {
            RlmeTheme {
                HeadsetImagesSetupContent(
                    deviceName = "realme Buds Air 5 Pro",
                    phase = phase,
                    artwork = null,
                    onDownload = { downloads++ },
                    onRetry = { retries++ },
                    onFinish = { finished++ },
                )
            }
        }
    }

    @Test
    fun prompt_downloadsOnlyOnExplicitButton() {
        show(ImagesSetupPhase.Prompt)

        composeRule.onNodeWithTag("artwork_download").performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, downloads) }
        composeRule.onNodeWithTag("artwork_skip").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(0, downloads); assertEquals(1, finished) }
        composeRule.onNodeWithTag("artwork_download").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, downloads) }
    }

    @Test
    fun loading_showsProgressAndCanBeSkipped() {
        show(ImagesSetupPhase.Loading(done = 2, total = 4))

        composeRule.onNodeWithTag("artwork_progress").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("artwork_loading").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("artwork_skip").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, finished) }
    }

    @Test
    fun failed_offersRetryAndContinuingWithoutImages() {
        show(ImagesSetupPhase.Failed)

        composeRule.onNodeWithTag("artwork_retry").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, retries) }
        composeRule.onNodeWithTag("artwork_skip").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, finished) }
    }

    @Test
    fun done_andUnavailable_continue() {
        show(ImagesSetupPhase.Done)

        composeRule.onNodeWithTag("artwork_continue").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, finished) }
    }
}
