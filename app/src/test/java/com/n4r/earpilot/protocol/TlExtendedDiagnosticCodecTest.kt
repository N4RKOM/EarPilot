package com.n4r.earpilot.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TlExtendedDiagnosticCodecTest {
    @Test
    fun requestPayloadMatchesOriginalJsonContract() {
        assertEquals(
            "{\"cmd\":\"get_earbuds_temp\"}",
            TlExtendedDiagnosticCodec.requestPayload(TlExtendedDiagnosticCodec.TEMPERATURE).decodeToString(),
        )
        assertEquals(
            "{\"cmd\":\"switch_role\",\"earside\":\"L\"}",
            TlExtendedDiagnosticCodec.requestPayload(
                TlExtendedDiagnosticCodec.SWITCH_EAR,
                DiagnosticEar.LEFT,
            ).decodeToString(),
        )
    }

    @Test
    fun enterFrameMatchesOriginalOppoV1WireFormat() {
        val packet = TlPacket(
            command = TlExtendedDiagnosticCodec.REQUEST_COMMAND,
            transferId = 0,
            payload = TlExtendedDiagnosticCodec.requestPayload(TlExtendedDiagnosticCodec.ENTER),
        )

        assertEquals(
            "AA 21 00 00 03 0F 00 1A 00 7B 22 63 6D 64 22 3A 22 65 6E 74 65 72 5F " +
                "64 69 61 67 6E 6F 73 74 69 63 22 7D",
            OppoV1Codec.wrapSingle(packet.serialize()).toHex(" "),
        )
    }

    @Test
    fun reducerCollectsTemperatureBatteryAndSignalPerEar() {
        val codec = TlExtendedDiagnosticCodec
        var state = ExtendedDiagnosticState()
        state = codec.reduce(
            state,
            response("{\"cmd\":\"get_earbuds_temp\",\"earside\":\"L\",\"rsp\":true,\"ntc\":31}"),
            nowMillis = 100,
        )
        state = codec.reduce(
            state,
            response(
                "{\"cmd\":\"get_earbuds_charge\",\"earside\":\"L\",\"rsp\":1," +
                    "\"charge\":0,\"wireless_charge\":false,\"per\":76,\"vol\":3978}",
            ),
            nowMillis = 200,
        )
        state = codec.reduce(
            state,
            response("{\"cmd\":\"get_tws_rssi\",\"earside\":\"R\",\"rsp\":true,\"rssi\":-61}"),
            nowMillis = 300,
        )

        assertEquals(31, state.left.temperatureCelsius)
        assertEquals(76, state.left.battery?.percent)
        assertEquals(3978, state.left.battery?.voltageMillivolts)
        assertEquals(false, state.left.battery?.charging)
        assertEquals(-61, state.right.rssiDbm)
        assertEquals(300L, state.updatedAtMillis)
        assertTrue(state.hasData)
    }

    @Test
    fun reducerCollectsHistoryChecksAndExceptionCounters() {
        val codec = TlExtendedDiagnosticCodec
        var state = codec.reduce(
            ExtendedDiagnosticState(),
            response(
                "{\"cmd\":\"get_earbuds_temp_history\",\"earside\":\"R\",\"rsp\":true," +
                    "\"num\":3,\"ntc\":[29,30,31]}",
            ),
        )
        state = codec.reduce(
            state,
            response("{\"cmd\":\"user_para_check\",\"earside\":\"R\",\"rsp\":true,\"err_code\":0}"),
        )
        state = codec.reduce(
            state,
            response(
                "{\"cmd\":\"get_all_exception\",\"earside\":\"R\",\"rsp\":true," +
                    "\"crash_cnt\":1,\"tws_dis_cnt\":2,\"phone_dis_cnt\":3," +
                    "\"call_caton_cnt\":4,\"music_caton_cnt\":5}",
            ),
        )

        assertEquals(listOf(29, 30, 31), state.right.temperatureHistoryCelsius)
        assertEquals(0, state.right.userParameterErrorCode)
        assertEquals(1, state.right.exceptions?.crashes)
        assertEquals(5, state.right.exceptions?.musicStutters)
    }

    @Test
    fun reducerCollectsDeviceInfoAndFactoryParameterResult() {
        var state = TlExtendedDiagnosticCodec.reduce(
            ExtendedDiagnosticState(),
            response(
                "{\"cmd\":\"get_earbuds_msg\",\"earside\":\"L\",\"rsp\":true," +
                    "\"hw_ver\":3,\"sw_ver\":42,\"color\":7,\"user_time\":9876543210}",
            ),
            nowMillis = 400,
        )
        state = TlExtendedDiagnosticCodec.reduce(
            state,
            response("{\"cmd\":\"factory_para_check\",\"earside\":\"L\",\"rsp\":true,\"err_code\":9}"),
            nowMillis = 500,
        )

        assertEquals(3, state.left.deviceInfo?.hardwareVersion)
        assertEquals(42, state.left.deviceInfo?.softwareVersion)
        assertEquals(7, state.left.deviceInfo?.colorId)
        assertEquals(9_876_543_210L, state.left.deviceInfo?.useTimeSeconds)
        assertEquals(9, state.left.factoryParameterErrorCode)
        assertEquals(500L, state.updatedAtMillis)
    }

    @Test
    fun reducerClassifiesEnvelopeFailuresAndControlCommands() {
        data class ErrorCase(
            val payload: ByteArray,
            val expected: ExtendedDiagnosticError,
        )

        val initial = ExtendedDiagnosticState(
            left = EarbudDiagnosticState(temperatureCelsius = 30),
            lastCommand = "previous",
        )
        val errors = listOf(
            ErrorCase(byteArrayOf(), ExtendedDiagnosticError.Status(-1)),
            ErrorCase(byteArrayOf(7), ExtendedDiagnosticError.Status(7)),
            ErrorCase(response("not-json"), ExtendedDiagnosticError.MalformedResponse),
            ErrorCase(response("{}"), ExtendedDiagnosticError.MissingCommand),
            ErrorCase(
                response("{\"cmd\":\"get_earbuds_temp\",\"rsp\":true}"),
                ExtendedDiagnosticError.MissingEar(TlExtendedDiagnosticCodec.TEMPERATURE),
            ),
        )

        errors.forEach { case ->
            val state = TlExtendedDiagnosticCodec.reduce(initial, case.payload)
            assertEquals(case.expected, state.lastError)
            assertEquals(30, state.left.temperatureCelsius)
        }

        listOf(
            TlExtendedDiagnosticCodec.ENTER,
            TlExtendedDiagnosticCodec.EXIT,
            TlExtendedDiagnosticCodec.SWITCH_EAR,
        ).forEach { command ->
            val state = TlExtendedDiagnosticCodec.reduce(
                initial,
                response("{\"cmd\":\"$command\",\"rsp\":true}"),
            )
            assertEquals(command, state.lastCommand)
            assertEquals(null, state.lastError)
        }
    }

    @Test
    fun unknownDiagnosticCommandDoesNotMutateEarDataOrTimestamp() {
        val initial = ExtendedDiagnosticState(
            right = EarbudDiagnosticState(rssiDbm = -55),
            updatedAtMillis = 123,
        )

        val state = TlExtendedDiagnosticCodec.reduce(
            initial,
            response("{\"cmd\":\"future_read_only_command\",\"earside\":\"R\",\"rsp\":true}"),
            nowMillis = 999,
        )

        assertEquals("future_read_only_command", state.lastCommand)
        assertEquals(null, state.lastError)
        assertEquals(-55, state.right.rssiDbm)
        assertEquals(123L, state.updatedAtMillis)
    }

    @Test
    fun tlStateReducerRoutesDiagnosticResponseWithoutDroppingExistingState() {
        val initial = TlHeadsetState(leftBattery = BatteryState(50, false))
        val state = TlStateReducer().reduce(
            initial,
            TlPacket(
                TlExtendedDiagnosticCodec.RESPONSE_COMMAND,
                7,
                response("{\"cmd\":\"get_tws_rssi\",\"earside\":\"L\",\"rsp\":true,\"rssi\":-57}"),
            ),
        )

        assertEquals(50, state.leftBattery?.level)
        assertEquals(-57, state.extendedDiagnostics.left.rssiDbm)
    }

    @Test
    fun malformedOrRejectedResponseIsReportedAndPreviousDataIsKept() {
        val initial = ExtendedDiagnosticState(
            left = EarbudDiagnosticState(temperatureCelsius = 30),
        )
        val malformed = TlExtendedDiagnosticCodec.reduce(initial, byteArrayOf(0, 1, 2, 3))
        val rejected = TlExtendedDiagnosticCodec.reduce(
            initial,
            response("{\"cmd\":\"get_earbuds_temp\",\"earside\":\"L\",\"rsp\":false}"),
        )

        assertEquals(30, malformed.left.temperatureCelsius)
        assertEquals(ExtendedDiagnosticError.MalformedResponse, malformed.lastError)
        assertEquals(30, rejected.left.temperatureCelsius)
        assertEquals(
            ExtendedDiagnosticError.CommandRejected(TlExtendedDiagnosticCodec.TEMPERATURE),
            rejected.lastError,
        )
    }

    private fun response(json: String): ByteArray = byteArrayOf(0) + json.toByteArray()
}
