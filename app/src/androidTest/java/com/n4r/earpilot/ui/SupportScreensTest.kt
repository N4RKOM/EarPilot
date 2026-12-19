package com.n4r.earpilot.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.n4r.earpilot.R
import com.n4r.earpilot.ui.theme.RlmeTheme
import org.junit.Rule
import org.junit.Test

class SupportScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun about_explainsCompatibilityAndHidesProtocolsOutsideAdvancedMode() {
        composeRule.setContent {
            RlmeTheme { AboutContent(showProtocols = false, onCopyVersion = {}, onCopyReport = {}, onOpenAppInfo = {}) }
        }

        composeRule.onNodeWithText("EarPilot").assertIsDisplayed()
        composeRule.onNodeWithText(appString(R.string.about_compat_title)).assertIsDisplayed()
        composeRule.onNodeWithText(appString(R.string.about_transports)).assertDoesNotExist()
    }

    @Test
    fun emptyState_exposesTitleAndExplanation() {
        composeRule.setContent {
            RlmeTheme { EmptyState("Нет данных", "Подключите наушники") }
        }

        composeRule.onNodeWithText("Нет данных").assertIsDisplayed()
        composeRule.onNodeWithText("Подключите наушники").assertIsDisplayed()
    }
}
