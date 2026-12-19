package com.n4r.earpilot.companion

import com.n4r.earpilot.protocol.AncMode

/**
 * Status messages of the notification, widget and tile. They travel through the snapshot,
 * and its stored copy, as stable codes and become text only where they are shown, so
 * rewording a string never breaks the translation.
 */
internal object CompanionMessage {
    const val DISCONNECTED = "disconnected"
    const val BLUETOOTH_OFF = "bluetooth_off"
    const val CONNECTING = "connecting"
    const val PREPARING = "preparing"
    const val CONNECTED = "connected"
    const val CONNECTION_ERROR = "connection_error"
    const val OPEN_APP_FOR_PERMISSION = "open_app_for_permission"
    const val PERMISSION_REQUIRED = "permission_required"
    const val CHANGE_MODE_FAILED = "change_mode_failed"
    const val CONNECT_FAILED = "connect_failed"

    private const val RECONNECTING = "reconnecting:"
    private const val SWITCHING = "switching:"
    private const val CONNECTING_AND_SWITCHING = "connecting_switching:"
    private const val MODE = "mode:"

    private val plain = setOf(
        DISCONNECTED, BLUETOOTH_OFF, CONNECTING, PREPARING, CONNECTED, CONNECTION_ERROR,
        OPEN_APP_FOR_PERMISSION, PERMISSION_REQUIRED, CHANGE_MODE_FAILED, CONNECT_FAILED,
    )

    fun reconnecting(attempt: Int): String = RECONNECTING + attempt
    fun switching(mode: AncMode): String = SWITCHING + mode.name
    fun connectingAndSwitching(mode: AncMode): String = CONNECTING_AND_SWITCHING + mode.name
    fun mode(mode: AncMode): String = MODE + mode.name

    fun reconnectAttempt(code: String): Int? =
        code.takeIf { it.startsWith(RECONNECTING) }?.removePrefix(RECONNECTING)?.toIntOrNull()

    fun switchingMode(code: String): AncMode? = modeAfter(code, SWITCHING)
    fun connectingAndSwitchingMode(code: String): AncMode? = modeAfter(code, CONNECTING_AND_SWITCHING)
    fun currentMode(code: String): AncMode? = modeAfter(code, MODE)

    /** A command is still running; the tile shows it as its subtitle. */
    fun isProgress(code: String): Boolean =
        code == CONNECTING || switchingMode(code) != null || connectingAndSwitchingMode(code) != null

    /** False for anything else, such as Russian texts stored by older versions. */
    fun isKnown(code: String): Boolean =
        code in plain || reconnectAttempt(code) != null || switchingMode(code) != null ||
            connectingAndSwitchingMode(code) != null || currentMode(code) != null

    private fun modeAfter(code: String, prefix: String): AncMode? =
        code.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
            ?.let { name -> AncMode.entries.firstOrNull { it.name == name } }
}
