package com.n4r.earpilot.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.ui.theme.RlmeTheme
import org.junit.Rule
import org.junit.Test

class AccessibleRowsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun toggleRow_exposesLabelStateAndSingleAction() {
        composeRule.setContent {
            RlmeTheme {
                RlmeToggleRow(
                    title = "Пространственный звук",
                    description = "Объёмная пространственная обработка",
                    checked = true,
                    onCheckedChange = {},
                )
            }
        }

        composeRule.onNodeWithText("Пространственный звук")
            .assertHasClickAction()
            .assertIsOn()
    }

    @Test
    fun transportRow_remainsReadableAtLargeFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.3f)) {
                RlmeTheme {
                    Box(Modifier.width(360.dp)) {
                        TransportSettingRow(
                            mode = TransportMode.STANDARD_SPP,
                            selected = true,
                            title = "Standard SPP",
                            description = "Основное подключение для управления наушниками",
                            onClick = {},
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("Standard SPP").assertIsDisplayed().assertHasClickAction()
        composeRule.onNodeWithText("Основное подключение для управления наушниками").assertIsDisplayed()
        composeRule.onNodeWithText(appString(R.string.settings_default)).assertIsDisplayed()
    }

    @Test
    fun transportAndToggleRows_remainActionableAtMaximumFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                RlmeTheme {
                    Column(Modifier.width(320.dp)) {
                        TransportSettingRow(
                            mode = TransportMode.STANDARD_SPP,
                            selected = true,
                            title = "Standard SPP",
                            description = "Основное подключение для управления наушниками",
                            onClick = {},
                        )
                        RlmeToggleRow(
                            title = "Автоподключение",
                            description = "Подключаться к активным наушникам автоматически",
                            checked = true,
                            onCheckedChange = {},
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("Основное подключение для управления наушниками")
            .assertIsDisplayed()
        composeRule.onNodeWithText(appString(R.string.settings_default)).assertIsDisplayed()
        composeRule.onNodeWithText("Автоподключение")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertIsOn()
    }
}
