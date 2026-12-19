package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.RawPacketParser
import com.n4r.earpilot.protocol.RawPacketStreamDecoder
import com.n4r.earpilot.protocol.RecognizedPacket
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.protocol.TlStateReducer
import com.n4r.earpilot.transport.HeadsetTransport
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.util.AppLog

/**
 * Turns raw transport reads into protocol-specific events and TL state updates.
 *
 * Hardware and lifecycle effects remain owned by [DiagnosticRepository] and are
 * exposed here as callbacks so stream parsing can be tested independently.
 */
internal class IncomingPacketRouter(
    private val parser: RawPacketParser,
    private val appLog: AppLog,
    private val confirmTlProtocol: () -> Boolean,
    /** Applies the reducer atomically and returns the resulting state. */
    private val updateTlState: ((TlHeadsetState) -> TlHeadsetState) -> TlHeadsetState,
    private val onWmFrame: (ByteArray) -> Unit,
    private val onRaceFrame: (ByteArray) -> Unit,
    private val onPhoneFinderAction: (PhoneFinderAction) -> Unit,
    private val onHearingPacket: (TlPacket) -> Unit,
    private val onBatteryPacket: (TlPacket, TlHeadsetState) -> Unit,
    private val onEarFitPacket: () -> Unit,
    private val completeTlResponse: (TlPacket) -> Unit,
) {
    private val streamDecoder = RawPacketStreamDecoder(parser)
    private val tlReducer = TlStateReducer()

    fun handle(transport: HeadsetTransport, bytes: ByteArray) {
        appLog.rawRx(bytes)
        if (transport.mode == TransportMode.BLE_EXPLORER) {
            val packet = parser.recognize(bytes)
            appLog.info("Parser: ${packet.summary}")
            handleLogicalPacket(packet)
            return
        }

        val result = streamDecoder.feed(bytes)
        if (result.droppedBytes > 0) {
            appLog.error("Stream decoder skipped ${result.droppedBytes} byte(s) before a known frame")
        }
        if (result.frames.isEmpty()) {
            appLog.info("Parser: buffered ${bytes.size} byte(s), waiting for a complete frame")
        }
        result.frames.forEach { frame ->
            appLog.info("Parser: ${frame.recognized.summary}")
            when (frame.recognized) {
                is RecognizedPacket.SimpleSpp -> onWmFrame(frame.raw)
                is RecognizedPacket.Race -> onRaceFrame(frame.raw)
                else -> Unit
            }
            val logical = frame.logicalPacket
            if (
                logical != null &&
                frame.recognized is RecognizedPacket.OppoV1 &&
                frame.recognized.inner == null
            ) {
                appLog.info("Reassembled: ${logical.summary}")
            }
            logical?.let(::handleLogicalPacket)
        }
    }

    fun reset() {
        streamDecoder.reset()
    }

    private fun handleLogicalPacket(recognized: RecognizedPacket) {
        val parsed = recognized as? RecognizedPacket.RealmeTl ?: return
        if (!confirmTlProtocol()) return
        val packet = TlPacket(parsed.command, parsed.transferId, parsed.payload)
        onPhoneFinderAction(TlPacketEffectPolicy.phoneFinderAction(packet))
        val reducedState = updateTlState { current -> tlReducer.reduce(current, packet) }
        onHearingPacket(packet)
        onBatteryPacket(packet, reducedState)
        if (TlPacketEffectPolicy.isEarFitPacket(packet)) {
            onEarFitPacket()
        }
        completeTlResponse(packet)
    }
}
