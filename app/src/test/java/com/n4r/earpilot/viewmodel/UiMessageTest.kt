package com.n4r.earpilot.viewmodel

import com.n4r.earpilot.R
import com.n4r.earpilot.util.AppFailure
import com.n4r.earpilot.util.AppIoFailure
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.asConnectionFailure
import java.io.IOException
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class UiMessageTest {
    @Test
    fun `classified failures choose their message by kind`() {
        FailureKind.entries.forEach { kind ->
            assertEquals(kind.messageRes, userErrorMessage(AppFailure(kind, "any wording")).stringRes)
        }
        assertMessage(R.string.message_error_bluetooth, AppIoFailure(FailureKind.BLUETOOTH, "off"))
    }

    @Test
    fun `wording never changes the message`() {
        // These texts matched the old keyword classifier; without a kind they are generic.
        assertMessage(R.string.message_error_generic, IllegalStateException("Требуется разрешение Bluetooth"))
        assertMessage(R.string.message_error_generic, IllegalStateException("Протокол TL не обнаружен"))
        // The same kind is reported whatever the text says.
        assertMessage(
            R.string.message_error_refresh_required,
            AppFailure(FailureKind.REFRESH_REQUIRED, "permission timeout bluetooth"),
        )
    }

    @Test
    fun `well known exception types are classified`() {
        assertMessage(R.string.message_error_permission, SecurityException("denied"))
        assertMessage(R.string.message_error_no_response, TimeoutException("late"))
        assertMessage(R.string.message_error_unsupported, UnsupportedOperationException("no"))
    }

    @Test
    fun `the cause chain is searched, explicit kinds first`() {
        val wrapped = IllegalStateException("outer", TimeoutException("inner"))
        assertMessage(R.string.message_error_no_response, wrapped)
        val explicitInside = UnsupportedOperationException(
            "outer",
            AppFailure(FailureKind.PROTOCOL, "inner"),
        )
        assertMessage(R.string.message_error_protocol, explicitInside)
    }

    @Test
    fun `plain I O errors are not reported as a lost headset`() {
        // A file error must not say that the earbuds are disconnected.
        assertMessage(R.string.message_error_generic, IOException("No such file"))
        assertMessage(R.string.message_error_connection, IOException("socket closed").asConnectionFailure())
        val permission = SecurityException("denied")
        assertSame(permission, permission.asConnectionFailure())
    }

    @Test
    fun `unknown failures use the supplied fallback`() {
        val fallback = R.string.message_error_protocol_setup
        assertEquals(fallback, userErrorMessage(IllegalStateException("opaque diagnostic"), fallback).stringRes)
        assertEquals(fallback, userErrorMessage(null, fallback).stringRes)
    }

    private fun assertMessage(expected: Int, error: Throwable) {
        assertEquals(expected, userErrorMessage(error).stringRes)
    }
}
