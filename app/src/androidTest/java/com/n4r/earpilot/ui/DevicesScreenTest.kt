package com.n4r.earpilot.ui

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.n4r.earpilot.transport.BondedDeviceInfo
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.ui.theme.RlmeTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DevicesScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val device = BondedDeviceInfo(
        name = "realme Buds Air 5 Pro",
        address = "AA:BB:CC:DD:EE:FF",
        bondState = 0,
        type = 0,
    )

    @Test
    fun connectedDeviceCard_opensControlsInsteadOfReconnecting() {
        var controlsOpened = false
        var reconnectRequested = false
        composeRule.setContent {
            RlmeTheme {
                RememberedDeviceCard(
                    device = device,
                    address = device.address,
                    state = TransportState.Ready(device.address),
                    headsetState = null,
                    artwork = null,
                    action = RememberedDeviceAction.OPEN_CONTROLS,
                    onOpenDevice = { controlsOpened = true },
                    onReconnect = { reconnectRequested = true },
                    onForget = {},
                )
            }
        }

        composeRule.onNodeWithTag("remembered_device_card").assertHasClickAction().performClick()

        composeRule.runOnIdle {
            assertTrue(controlsOpened)
            assertFalse(reconnectRequested)
        }
    }

    @Test
    fun pairedDeviceRow_remainsClickableWhenSelectionIsEnabled() {
        var selected = false
        composeRule.setContent {
            RlmeTheme {
                PairedDeviceRow(
                    device = device,
                    selected = true,
                    enabled = true,
                    onClick = { selected = true },
                )
            }
        }

        composeRule.onNodeWithTag("paired_device_${device.address}")
            .assertHasClickAction()
            .performClick()

        composeRule.runOnIdle { assertTrue(selected) }
    }
}
