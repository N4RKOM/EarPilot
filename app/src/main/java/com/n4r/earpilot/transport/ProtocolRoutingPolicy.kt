package com.n4r.earpilot.transport

/** Pure policy used by every command layer before writing to an RFCOMM socket. */
object ProtocolRoutingPolicy {
    fun canSend(
        confirmed: ProtocolFamily,
        target: ProtocolFamily,
        explicitConfirmation: Boolean = false,
    ): Boolean = confirmed == target || (confirmed == ProtocolFamily.UNKNOWN && explicitConfirmation)
}
