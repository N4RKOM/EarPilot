package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.*
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.util.AppFailure
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.ensure
import com.n4r.earpilot.util.fail
import com.n4r.earpilot.util.failureKind
import com.n4r.earpilot.util.runSuspendCatching
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Coordinates protocol confirmation, session authentication, family-specific
 * synchronization, and service diagnostics after a transport is connected.
 */
internal class ProtocolSessionController(
    private val mode: StateFlow<TransportMode>,
    private val protocolFamily: StateFlow<ProtocolFamily>,
    private val transportState: StateFlow<TransportState>,
    private val tlState: MutableStateFlow<TlHeadsetState>,
    private val wmState: MutableStateFlow<WmHeadsetState>,
    private val airohaState: StateFlow<AirohaHeadsetState>,
    private val confirmProtocolFamily: (ProtocolFamily) -> Boolean,
    private val requestTlAll: suspend () -> Result<Unit>,
    private val requestTlAllWithCurrentCapabilities: suspend () -> Result<Unit>,
    private val requestTlStartupSync: suspend () -> Result<Unit>,
    private val commands: ProtocolCommandSender,
    private val readExtendedDiagnostics: suspend (String) -> Result<ExtendedDiagnosticState>,
) {
    suspend fun confirmAndProbeTlProtocol(): Result<Unit> = runSuspendCatching {
        check(mode.value == TransportMode.STANDARD_SPP) { "Для TL требуется Standard SPP" }
        ensure(protocolFamily.value in setOf(ProtocolFamily.UNKNOWN, ProtocolFamily.TL_OPPO_V1), FailureKind.PROTOCOL) {
            "Для этого MAC уже подтверждён протокол ${protocolFamily.value.title}"
        }
        probeAndConfirmTl().getOrThrow()
        requestTlAllWithCurrentCapabilities().getOrThrow()
    }

    /**
     * Prepares a newly connected headset without requiring the diagnostics UI.
     * A saved family is reused; an unknown Standard SPP device is tested with
     * the same read-only TL probe and WM authentication used by manual setup.
     */
    suspend fun detectAndSyncProtocol(): Result<ProtocolFamily> = runSuspendCatching {
        ensure(transportState.value is TransportState.Ready, FailureKind.CONNECTION) { "Наушники не подключены" }
        when (protocolFamily.value) {
            ProtocolFamily.TL_OPPO_V1 -> when {
                tlState.value.sessionSynchronized -> Unit
                tlState.value.capabilities != null -> requestTlStartupSync().getOrThrow()
                else -> requestTlAll().getOrThrow()
            }
            ProtocolFamily.WM_SIMPLE_SPP -> authenticateAndReadWm().getOrThrow()
            ProtocolFamily.LD_AIROHA_RACE -> requestAirohaOverview().getOrThrow()
            ProtocolFamily.BLE_GATT -> Unit
            ProtocolFamily.UNKNOWN -> detectStandardSppProtocol().getOrThrow()
        }
        protocolFamily.value.takeIf { it != ProtocolFamily.UNKNOWN }
            ?: fail(FailureKind.PROTOCOL, "Наушники не подтвердили поддерживаемый протокол")
    }

    private suspend fun detectStandardSppProtocol(): Result<Unit> = runSuspendCatching {
        check(mode.value == TransportMode.STANDARD_SPP) {
            "Автоматическое определение TL/WM доступно только через Standard SPP"
        }
        val tlResult = probeAndConfirmTl(AUTO_DETECTION_TIMEOUT_MS)
        if (tlResult.isSuccess) {
            requestTlAllWithCurrentCapabilities().getOrThrow()
            return@runSuspendCatching
        }
        // A valid incoming frame may confirm TL even when the exact probe timed out.
        if (protocolFamily.value != ProtocolFamily.UNKNOWN) {
            tlResult.getOrThrow()
        }

        val wmResult = authenticateAndReadWm(AUTO_DETECTION_TIMEOUT_MS)
        if (wmResult.isSuccess) return@runSuspendCatching
        if (protocolFamily.value != ProtocolFamily.UNKNOWN) {
            wmResult.getOrThrow()
        }

        fail(
            FailureKind.PROTOCOL,
            "Не удалось автоматически определить протокол наушников. " +
                "Убедитесь, что они подключены к телефону, и повторите настройку.",
        )
    }

    private suspend fun probeAndConfirmTl(
        timeoutMillis: Long = COMMAND_TIMEOUT_MS,
    ): Result<Unit> = runSuspendCatching {
        commands.tl(
            TL_GET_CAPABILITIES,
            byteArrayOf(),
            allowProtocolProbe = true,
            timeoutMillis = timeoutMillis,
        ).getOrThrow()
        ensure(tlState.value.protocolDetected, FailureKind.PROTOCOL) { "Устройство не подтвердило протокол TL" }
        ensure(confirmProtocolFamily(ProtocolFamily.TL_OPPO_V1), FailureKind.PROTOCOL) {
            "Ответ TL конфликтует с протоколом, сохранённым для этого устройства"
        }
    }

    suspend fun requestTlExtendedDiagnostics(): Result<Unit> = runSuspendCatching {
        ensure(protocolFamily.value == ProtocolFamily.TL_OPPO_V1, FailureKind.PROTOCOL) {
            "Протокол TL не подтверждён для этого устройства"
        }
        val address = (transportState.value as? TransportState.Ready)?.address
            ?: fail(FailureKind.CONNECTION, "Наушники не подключены по Standard SPP")
        val diagnostics = readExtendedDiagnostics(address).getOrThrow()
        tlState.update { state -> state.copy(extendedDiagnostics = diagnostics) }
    }.onFailure { error ->
        val message = if (error is TimeoutCancellationException) {
            "Наушники не ответили через служебный Oplus SPP-канал."
        } else {
            error.message ?: "Наушники не ответили на диагностический запрос"
        }
        tlState.update { state ->
            state.copy(
                extendedDiagnostics = state.extendedDiagnostics.copy(
                    lastError = ExtendedDiagnosticError.Transport(message, error.failureKind()),
                ),
            )
        }
    }

    suspend fun syncKnownProtocol(): Result<Unit> = when (protocolFamily.value) {
        ProtocolFamily.TL_OPPO_V1 -> requestTlAll()
        ProtocolFamily.WM_SIMPLE_SPP -> authenticateAndReadWm()
        ProtocolFamily.LD_AIROHA_RACE -> requestAirohaOverview()
        ProtocolFamily.BLE_GATT -> Result.success(Unit)
        ProtocolFamily.UNKNOWN -> Result.failure(
            AppFailure(FailureKind.PROTOCOL, "Сначала явно выберите семейство протокола устройства"),
        )
    }

    suspend fun confirmAndAuthenticateWm(): Result<Unit> = runSuspendCatching {
        check(mode.value == TransportMode.STANDARD_SPP) { "Для WM требуется Standard SPP" }
        ensure(protocolFamily.value in setOf(ProtocolFamily.UNKNOWN, ProtocolFamily.WM_SIMPLE_SPP), FailureKind.PROTOCOL) {
            "Для этого MAC уже подтверждён протокол ${protocolFamily.value.title}"
        }
        authenticateAndReadWm().getOrThrow()
        ensure(confirmProtocolFamily(ProtocolFamily.WM_SIMPLE_SPP), FailureKind.PROTOCOL) {
            "Ответ WM конфликтует с протоколом, сохранённым для этого устройства"
        }
    }

    suspend fun authenticateAndReadWm(): Result<Unit> =
        authenticateAndReadWm(COMMAND_TIMEOUT_MS)

    private suspend fun authenticateAndReadWm(challengeTimeoutMillis: Long): Result<Unit> = runSuspendCatching {
        check(mode.value == TransportMode.STANDARD_SPP) { "Для WM требуется Standard SPP" }
        ensure(protocolFamily.value in setOf(ProtocolFamily.UNKNOWN, ProtocolFamily.WM_SIMPLE_SPP), FailureKind.PROTOCOL) {
            "Протокол WM не подтверждён для этого устройства"
        }
        val challenge = SimpleSppCodec.randomChallenge()
        val challengeResponse = commands.wm(
            SimpleSppCodec.COMMAND_AUTH_CHALLENGE,
            challenge,
            allowProtocolConfirmation = true,
            timeoutMillis = challengeTimeoutMillis,
        ).getOrThrow()
        check(challengeResponse.payload.size >= WM_CHALLENGE_RESPONSE_SIZE) {
            "Некорректный ответ WM на проверку приложения"
        }
        val reportedHmac = challengeResponse.payload.copyOfRange(1, 33)
        ensure(reportedHmac.contentEquals(SimpleSppCodec.hmacSha256(challenge)), FailureKind.PROTOCOL) {
            "WM не подтвердил HMAC приложения"
        }
        val deviceChallenge = challengeResponse.payload.copyOfRange(33, 49)
        val authPayload = byteArrayOf(SimpleSppCodec.AUTH_RESPONSE_MARKER.toByte()) +
            SimpleSppCodec.hmacSha256(deviceChallenge)
        val authResponse = commands.wm(
            SimpleSppCodec.COMMAND_AUTH_RESPONSE,
            authPayload,
        ).getOrThrow()
        check(
            authResponse.payload.size >= 2 &&
                authResponse.payload[1].u8() == SimpleSppCodec.AUTH_RESPONSE_MARKER
        ) {
            "WM отклонил HMAC устройства"
        }
        wmState.update { it.copy(protocolDetected = true, authenticated = true) }
        ensure(confirmProtocolFamily(ProtocolFamily.WM_SIMPLE_SPP), FailureKind.PROTOCOL) {
            "Ответ WM конфликтует с протоколом, сохранённым для этого устройства"
        }
        requestWmSettings().getOrThrow()
    }

    suspend fun requestWmSettings(): Result<Unit> = runSuspendCatching {
        ensure(wmState.value.authenticated, FailureKind.PROTOCOL) { "Сессия WM не авторизована" }
        val response = commands.wm(
            SimpleSppCodec.COMMAND_READ_SETTINGS,
            byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()),
        ).getOrThrow()
        wmState.update { previous -> SimpleSppCodec.parseSettings(response.payload, previous) }
    }

    suspend fun setWmNoiseMode(mode: WmNoiseMode): Result<Unit> =
        setWmAttribute(SimpleSppCodec.ATTR_NOISE_MODE, mode.rawValue) {
            wmState.value.noiseMode == mode
        }

    suspend fun setWmGameMode(enabled: Boolean): Result<Unit> =
        setWmAttribute(SimpleSppCodec.ATTR_GAME_MODE, if (enabled) 1 else 0) {
            wmState.value.gameMode == enabled
        }

    suspend fun setWmAncCycle(mask: Int): Result<Unit> =
        setWmAttribute(SimpleSppCodec.ATTR_ANC_CYCLE, mask and 0x07) {
            wmState.value.ancCycleMask == (mask and 0x07)
        }

    suspend fun setWmTouchValue(attribute: Int, value: Int): Result<Unit> =
        runSuspendCatching {
            check(
                attribute in SimpleSppCodec.ATTR_TOUCH_FIRST..SimpleSppCodec.ATTR_TOUCH_LAST ||
                    attribute == SimpleSppCodec.ATTR_TOUCH_BOTH_HOLD
            ) {
                "Неизвестный WM touch attribute"
            }
            setWmAttribute(attribute, value) {
                wmState.value.touchValues[attribute] == value
            }.getOrThrow()
        }

    suspend fun requestAirohaOverview(): Result<Unit> = runSuspendCatching {
        check(mode.value == TransportMode.AIROHA_SPP) { "Для LD требуется Airoha SPP" }
        ensure(confirmProtocolFamily(ProtocolFamily.LD_AIROHA_RACE), FailureKind.PROTOCOL) {
            "Ответ Airoha конфликтует с протоколом, сохранённым для этого устройства"
        }
        commands.race(
            AirohaRaceCodec.ID_AVAILABLE_DESTINATIONS,
            AirohaRaceCodec.getAvailableDestinations(),
        ).getOrThrow()
        commands.race(
            AirohaRaceCodec.ID_NVKEY_READ_FULL,
            AirohaRaceCodec.checkAgentChannel(),
        ).getOrThrow()
        commands.race(
            AirohaRaceCodec.ID_BLUETOOTH_BATTERY,
            AirohaRaceCodec.getBattery(),
        ).getOrThrow()
        airohaState.value.partnerDestination?.let { destination ->
            commands.race(
                AirohaRaceCodec.ID_RELAY_PASS,
                AirohaRaceCodec.getPartnerBattery(destination),
            ).getOrThrow()
        }
        commands.race(
            AirohaRaceCodec.ID_HOST_AUDIO_MMI_ENUM,
            AirohaRaceCodec.getGameMode(),
        ).getOrThrow()
    }

    suspend fun setAirohaGameMode(enabled: Boolean): Result<Unit> = runSuspendCatching {
        val response = commands.race(
            AirohaRaceCodec.ID_MMI_KEY_COMMAND,
            AirohaRaceCodec.setGameMode(enabled),
        ).getOrThrow()
        check(response.status == 0) {
            "Airoha отклонил изменение игрового режима: ${response.status}"
        }
        commands.race(
            AirohaRaceCodec.ID_HOST_AUDIO_MMI_ENUM,
            AirohaRaceCodec.getGameMode(),
        ).getOrThrow()
        ensure(airohaState.value.gameMode == enabled, FailureKind.REFRESH_REQUIRED) {
            "Airoha не подтвердил игровой режим повторным чтением"
        }
    }

    private suspend fun setWmAttribute(
        attribute: Int,
        value: Int,
        confirmed: () -> Boolean,
    ): Result<Unit> = runSuspendCatching {
        ensure(wmState.value.authenticated, FailureKind.PROTOCOL) { "Сессия WM не авторизована" }
        val response = commands.wm(
            SimpleSppCodec.COMMAND_WRITE_SETTING,
            byteArrayOf(2, attribute.toByte(), value.toByte()),
        ).getOrThrow()
        check(response.payload.size >= 2 && response.payload[1].u8() == 0) {
            "WM отклонил изменение настройки"
        }
        requestWmSettings().getOrThrow()
        ensure(confirmed(), FailureKind.REFRESH_REQUIRED) { "WM не подтвердил настройку повторным чтением" }
    }

    private fun Byte.u8() = toInt() and 0xFF

    private companion object {
        const val TL_GET_CAPABILITIES = 0x0100
        const val WM_CHALLENGE_RESPONSE_SIZE = 49
        const val AUTO_DETECTION_TIMEOUT_MS = 2_500L
        const val COMMAND_TIMEOUT_MS = 4_000L
    }
}
