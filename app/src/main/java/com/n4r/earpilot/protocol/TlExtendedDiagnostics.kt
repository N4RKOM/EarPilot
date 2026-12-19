package com.n4r.earpilot.protocol

import com.n4r.earpilot.util.FailureKind
import java.nio.charset.StandardCharsets

enum class DiagnosticEar(val wireValue: String, val title: String) {
    LEFT("L", "Левый"),
    RIGHT("R", "Правый");

    companion object {
        fun fromWire(value: String?): DiagnosticEar? = entries.firstOrNull {
            it.wireValue.equals(value, ignoreCase = true)
        }
    }
}

data class DiagnosticDeviceInfo(
    val hardwareVersion: Int? = null,
    val softwareVersion: Int? = null,
    val colorId: Int? = null,
    val useTimeSeconds: Long? = null,
)

data class DiagnosticBattery(
    val percent: Int? = null,
    val voltageMillivolts: Int? = null,
    val charging: Boolean? = null,
    val wirelessCharging: Boolean? = null,
)

data class DiagnosticExceptions(
    val crashes: Int? = null,
    val twsDisconnects: Int? = null,
    val phoneDisconnects: Int? = null,
    val callStutters: Int? = null,
    val musicStutters: Int? = null,
)

data class EarbudDiagnosticState(
    val deviceInfo: DiagnosticDeviceInfo? = null,
    val temperatureCelsius: Int? = null,
    val temperatureHistoryCelsius: List<Int> = emptyList(),
    val battery: DiagnosticBattery? = null,
    val userParameterErrorCode: Int? = null,
    val factoryParameterErrorCode: Int? = null,
    val exceptions: DiagnosticExceptions? = null,
    val rssiDbm: Int? = null,
)

sealed interface ExtendedDiagnosticError {
    data class Status(val status: Int) : ExtendedDiagnosticError
    data object MalformedResponse : ExtendedDiagnosticError
    data object MissingCommand : ExtendedDiagnosticError
    data class CommandRejected(val command: String) : ExtendedDiagnosticError
    data class MissingEar(val command: String) : ExtendedDiagnosticError
    /** [message] is diagnostic text for the log; [kind] decides what the user sees. */
    data class Transport(
        val message: String,
        val kind: FailureKind? = null,
    ) : ExtendedDiagnosticError
}

data class ExtendedDiagnosticState(
    val left: EarbudDiagnosticState = EarbudDiagnosticState(),
    val right: EarbudDiagnosticState = EarbudDiagnosticState(),
    val lastCommand: String? = null,
    val lastError: ExtendedDiagnosticError? = null,
    val updatedAtMillis: Long? = null,
) {
    val hasData: Boolean
        get() = left != EarbudDiagnosticState() || right != EarbudDiagnosticState()

    fun forEar(ear: DiagnosticEar): EarbudDiagnosticState = when (ear) {
        DiagnosticEar.LEFT -> left
        DiagnosticEar.RIGHT -> right
    }

    fun withEar(ear: DiagnosticEar, value: EarbudDiagnosticState): ExtendedDiagnosticState = when (ear) {
        DiagnosticEar.LEFT -> copy(left = value)
        DiagnosticEar.RIGHT -> copy(right = value)
    }
}

data class TlDiagnosticResponse(
    val status: Int,
    val command: String?,
    val ear: DiagnosticEar?,
    val succeeded: Boolean?,
    val json: String?,
)

/**
 * Read-only diagnostic channel used by the original Oplus Melody app.
 *
 * The wire command is TL 0x0F03; responses arrive on 0x8F03. The first response
 * payload byte is the TL status and the remaining bytes are a UTF-8 JSON object.
 */
object TlExtendedDiagnosticCodec {
    const val REQUEST_COMMAND = 0x0F03
    const val RESPONSE_COMMAND = 0x8F03

    const val ENTER = "enter_diagnostic"
    const val EXIT = "quit_diagnostic"
    const val SWITCH_EAR = "switch_role"
    const val DEVICE_INFO = "get_earbuds_msg"
    const val TEMPERATURE = "get_earbuds_temp"
    const val TEMPERATURE_HISTORY = "get_earbuds_temp_history"
    const val BATTERY = "get_earbuds_charge"
    const val USER_PARAMETERS = "user_para_check"
    const val FACTORY_PARAMETERS = "factory_para_check"
    const val EXCEPTIONS = "get_all_exception"
    const val TWS_RSSI = "get_tws_rssi"

    val air5ProReadOnlyCommands = listOf(
        DEVICE_INFO,
        TEMPERATURE,
        TEMPERATURE_HISTORY,
        BATTERY,
        USER_PARAMETERS,
        FACTORY_PARAMETERS,
        EXCEPTIONS,
        TWS_RSSI,
    )

    private val controlCommands = setOf(ENTER, EXIT, SWITCH_EAR)

    private val dataReducers: Map<String, (EarbudDiagnosticState, String) -> EarbudDiagnosticState> = mapOf(
        DEVICE_INFO to { previous, json ->
            previous.copy(
                deviceInfo = DiagnosticDeviceInfo(
                    hardwareVersion = json.intField("hw_ver"),
                    softwareVersion = json.intField("sw_ver"),
                    colorId = json.intField("color"),
                    useTimeSeconds = json.longField("user_time"),
                ),
            )
        },
        TEMPERATURE to { previous, json ->
            previous.copy(temperatureCelsius = json.intField("ntc"))
        },
        TEMPERATURE_HISTORY to { previous, json ->
            previous.copy(temperatureHistoryCelsius = json.intArrayField("ntc"))
        },
        BATTERY to { previous, json ->
            previous.copy(
                battery = DiagnosticBattery(
                    percent = json.intField("per"),
                    voltageMillivolts = json.intField("vol"),
                    charging = json.booleanField("charge"),
                    wirelessCharging = json.booleanField("wireless_charge"),
                ),
            )
        },
        USER_PARAMETERS to { previous, json ->
            previous.copy(userParameterErrorCode = json.intField("err_code"))
        },
        FACTORY_PARAMETERS to { previous, json ->
            previous.copy(factoryParameterErrorCode = json.intField("err_code"))
        },
        EXCEPTIONS to { previous, json ->
            previous.copy(
                exceptions = DiagnosticExceptions(
                    crashes = json.intField("crash_cnt"),
                    twsDisconnects = json.intField("tws_dis_cnt"),
                    phoneDisconnects = json.intField("phone_dis_cnt"),
                    callStutters = json.intField("call_caton_cnt"),
                    musicStutters = json.intField("music_caton_cnt"),
                ),
            )
        },
        TWS_RSSI to { previous, json ->
            previous.copy(rssiDbm = json.intField("rssi"))
        },
    )

    fun requestPayload(command: String, ear: DiagnosticEar? = null): ByteArray {
        require(command in air5ProReadOnlyCommands || command in setOf(ENTER, EXIT, SWITCH_EAR)) {
            "Unsupported diagnostic command"
        }
        val json = buildString {
            append("{\"cmd\":\"")
            append(command)
            append('"')
            if (ear != null) {
                append(",\"earside\":\"")
                append(ear.wireValue)
                append('"')
            }
            append('}')
        }
        return json.toByteArray(StandardCharsets.UTF_8)
    }

    fun parse(payload: ByteArray): TlDiagnosticResponse {
        val status = payload.firstOrNull()?.toInt()?.and(0xFF) ?: -1
        val json = payload.takeIf { it.size > 1 }
            ?.copyOfRange(1, payload.size)
            ?.toString(StandardCharsets.UTF_8)
            ?.trim()
            ?.takeIf { it.startsWith('{') && it.endsWith('}') }
        return TlDiagnosticResponse(
            status = status,
            command = json?.stringField("cmd"),
            ear = DiagnosticEar.fromWire(json?.stringField("earside")),
            succeeded = json?.booleanField("rsp"),
            json = json,
        )
    }

    fun reduce(
        current: ExtendedDiagnosticState,
        payload: ByteArray,
        nowMillis: Long = System.currentTimeMillis(),
    ): ExtendedDiagnosticState = when (val action = classify(parse(payload))) {
        is ReductionAction.Error -> current.copy(
            lastCommand = action.command ?: current.lastCommand,
            lastError = action.error,
        )
        is ReductionAction.Control -> current.copy(
            lastCommand = action.command,
            lastError = null,
        )
        is ReductionAction.Data -> reduceData(current, action, nowMillis)
    }

    private fun classify(response: TlDiagnosticResponse): ReductionAction = when {
        response.status != 0 -> ReductionAction.Error(
            command = null,
            error = ExtendedDiagnosticError.Status(response.status),
        )
        response.json == null -> ReductionAction.Error(
            command = null,
            error = ExtendedDiagnosticError.MalformedResponse,
        )
        response.command == null -> ReductionAction.Error(
            command = null,
            error = ExtendedDiagnosticError.MissingCommand,
        )
        response.succeeded == false -> ReductionAction.Error(
            command = response.command,
            error = ExtendedDiagnosticError.CommandRejected(response.command),
        )
        response.command in controlCommands -> ReductionAction.Control(response.command)
        response.ear == null -> ReductionAction.Error(
            command = response.command,
            error = ExtendedDiagnosticError.MissingEar(response.command),
        )
        else -> ReductionAction.Data(
            command = response.command,
            ear = response.ear,
            json = response.json,
        )
    }

    private fun reduceData(
        current: ExtendedDiagnosticState,
        action: ReductionAction.Data,
        nowMillis: Long,
    ): ExtendedDiagnosticState {
        val reducer = dataReducers[action.command]
            ?: return current.copy(lastCommand = action.command, lastError = null)
        val updated = reducer(current.forEar(action.ear), action.json)
        return current.withEar(action.ear, updated).copy(
            lastCommand = action.command,
            lastError = null,
            updatedAtMillis = nowMillis,
        )
    }

    private sealed interface ReductionAction {
        data class Error(
            val command: String?,
            val error: ExtendedDiagnosticError,
        ) : ReductionAction

        data class Control(val command: String) : ReductionAction

        data class Data(
            val command: String,
            val ear: DiagnosticEar,
            val json: String,
        ) : ReductionAction
    }

    private fun String.stringField(name: String): String? =
        Regex("\\\"${Regex.escape(name)}\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"\\\\])*)\\\"")
            .find(this)
            ?.groupValues
            ?.getOrNull(1)
            ?.replace("\\\"", "\"")
            ?.replace("\\\\", "\\")

    private fun String.intField(name: String): Int? = longField(name)?.toInt()

    private fun String.longField(name: String): Long? =
        Regex("\\\"${Regex.escape(name)}\\\"\\s*:\\s*(-?\\d+)")
            .find(this)
            ?.groupValues
            ?.getOrNull(1)
            ?.toLongOrNull()

    private fun String.booleanField(name: String): Boolean? {
        val raw = Regex("\\\"${Regex.escape(name)}\\\"\\s*:\\s*(true|false|0|1)", RegexOption.IGNORE_CASE)
            .find(this)
            ?.groupValues
            ?.getOrNull(1)
            ?: return null
        return raw.equals("true", ignoreCase = true) || raw == "1"
    }

    private fun String.intArrayField(name: String): List<Int> {
        val body = Regex("\\\"${Regex.escape(name)}\\\"\\s*:\\s*\\[([^]]*)]", RegexOption.DOT_MATCHES_ALL)
            .find(this)
            ?.groupValues
            ?.getOrNull(1)
            ?: return emptyList()
        return Regex("-?\\d+").findAll(body).mapNotNull { it.value.toIntOrNull() }.toList()
    }
}
