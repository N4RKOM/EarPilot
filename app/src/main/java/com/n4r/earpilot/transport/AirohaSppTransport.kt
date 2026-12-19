package com.n4r.earpilot.transport

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** LD passive RACE transport using Airoha's dedicated RFCOMM UUID. */
@Singleton
class AirohaSppTransport @Inject constructor(@ApplicationContext context: Context) : ClassicSppTransport(context) {
    override val serviceUuid: UUID = AIROHA_SPP_UUID
    override val mode = TransportMode.AIROHA_SPP
    companion object { val AIROHA_SPP_UUID: UUID = UUID.fromString("00000000-0000-0000-0099-AABBCCDDEEFF") }
}
