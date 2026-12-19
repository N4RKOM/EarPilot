package com.n4r.earpilot.viewmodel

import androidx.annotation.StringRes
import com.n4r.earpilot.R
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.failureKind

/** A locale-independent message that is resolved only at the Compose UI boundary. */
data class UiMessage(@param:StringRes val stringRes: Int)

internal fun uiMessage(@StringRes stringRes: Int): UiMessage = UiMessage(stringRes)

/**
 * Keeps transport and protocol diagnostics out of user-facing text while retaining them in logs.
 * The message depends only on the failure's type ([failureKind]), never on its wording.
 */
internal fun userErrorMessage(
    error: Throwable?,
    @StringRes fallback: Int = R.string.message_error_generic,
): UiMessage = uiMessage(error?.failureKind()?.messageRes ?: fallback)

@get:StringRes
internal val FailureKind.messageRes: Int
    get() = when (this) {
        FailureKind.PERMISSION -> R.string.message_error_permission
        FailureKind.AUDIO -> R.string.message_error_audio
        FailureKind.UNSUPPORTED -> R.string.message_error_unsupported
        FailureKind.NO_RESPONSE -> R.string.message_error_no_response
        FailureKind.BLUETOOTH -> R.string.message_error_bluetooth
        FailureKind.CONNECTION -> R.string.message_error_connection
        FailureKind.PROTOCOL -> R.string.message_error_protocol
        FailureKind.REFRESH_REQUIRED -> R.string.message_error_refresh_required
        FailureKind.EARBUDS_IN_CASE -> R.string.message_error_earbuds_in_case
    }
