package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.EarFitTestIssue
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.util.AppLog
import com.n4r.earpilot.util.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Owns bounded TL feature sessions whose lifecycle continues after a command returns. */
internal class TlTimedSessionController(
    private val scope: CoroutineScope,
    private val appLog: AppLog,
    private val currentState: () -> TlHeadsetState,
    private val updateState: ((TlHeadsetState) -> TlHeadsetState) -> Unit,
    private val ensureNotification: suspend (Int) -> Unit,
    private val commands: ProtocolCommandSender,
    private val refreshWearStatus: suspend () -> Result<Unit> = { Result.success(Unit) },
    private val delayAction: suspend (Long) -> Unit = { delay(it) },
    private val onFindModeStopped: () -> Unit = {},
) {
    private var findModeStopJob: Job? = null
    private var earFitTimeoutJob: Job? = null

    suspend fun setFindMode(enabled: Boolean): Result<Unit> = runSuspendCatching {
        check(currentState().capabilities?.findEarbuds == true) {
            "Наушники не сообщили о поддержке режима поиска"
        }
        val wasActive = currentState().findModeActive
        if (enabled == wasActive) {
            // Keep the automatic stop of an active search: cancelling it here would let
            // a repeated start request leave the earbuds ringing indefinitely.
            appLog.info("Find earbuds mode is already ${if (enabled) "started" else "stopped"}")
            return@runSuspendCatching
        }
        findModeStopJob?.cancel()
        findModeStopJob = null
        if (enabled && currentState().capabilities?.wearStatus == true) {
            refreshWearStatus().getOrThrow()
            check(listOfNotNull(currentState().leftWear, currentState().rightWear).none { it.inEar }) {
                "Снимите наушники перед запуском поиска"
            }
        }
        commands.tl(TL_SET_FIND_MODE, byteArrayOf(if (enabled) 1 else 0)).getOrThrow()
        updateState { it.copy(findModeActive = enabled) }
        if (!enabled) onFindModeStopped()
        findModeStopJob = if (enabled) {
            scope.launch {
                delayAction(FIND_MODE_MAX_DURATION_MS)
                stopFindMode().onSuccess {
                    appLog.info("Find earbuds mode stopped automatically")
                }
            }
        } else {
            null
        }
        appLog.info("Find earbuds mode ${if (enabled) "started" else "stopped"}")
    }

    /** Sends OFF even when the new process has no in-memory record of the active session. */
    suspend fun forceStopFindMode(): Result<Unit> {
        findModeStopJob?.cancel()
        findModeStopJob = null
        return stopFindMode().onSuccess {
            appLog.info("Interrupted find earbuds mode stopped during recovery")
        }
    }

    private suspend fun stopFindMode(): Result<Unit> =
        commands.tl(TL_SET_FIND_MODE, byteArrayOf(0)).map {
            updateState { it.copy(findModeActive = false) }
            onFindModeStopped()
        }

    suspend fun setEarFitTest(enabled: Boolean): Result<Unit> = runSuspendCatching {
        check(currentState().capabilities?.earFitTest == true) {
            "Наушники не сообщили о поддержке проверки прилегания"
        }
        if (enabled) {
            if (currentState().capabilities?.wearStatus == true) {
                refreshWearStatus().getOrThrow()
            }
            val knownWearStates = listOfNotNull(
                currentState().leftWear,
                currentState().rightWear,
            )
            check(knownWearStates.none { !it.inEar }) {
                "Вставьте оба наушника в уши перед проверкой"
            }
            ensureNotification(TL_EVENT_EAR_FIT)
        }
        commands.tl(
            TL_SET_EAR_FIT_TEST,
            byteArrayOf(if (enabled) 1 else 0),
        ).getOrThrow()
        earFitTimeoutJob?.cancel()
        updateState { state ->
            if (enabled) {
                state.copy(
                    earFitTestActive = true,
                    leftEarFitResult = null,
                    rightEarFitResult = null,
                    earFitTestIssue = null,
                )
            } else {
                state.copy(earFitTestActive = false)
            }
        }
        earFitTimeoutJob = if (enabled) {
            scope.launch {
                delayAction(EAR_FIT_TEST_TIMEOUT_MS)
                commands.tl(TL_SET_EAR_FIT_TEST, byteArrayOf(0))
                updateState { state ->
                    state.copy(
                        earFitTestActive = false,
                        earFitTestIssue = EarFitTestIssue.TIMED_OUT,
                    )
                }
                appLog.error("Ear fit test timed out")
            }
        } else {
            null
        }
        appLog.info("Ear fit test ${if (enabled) "started" else "stopped"}")
    }

    fun onEarFitPacket() {
        earFitTimeoutJob?.cancel()
        earFitTimeoutJob = null
    }

    fun resetSession() {
        findModeStopJob?.cancel()
        findModeStopJob = null
        onEarFitPacket()
    }

    private companion object {
        const val TL_SET_FIND_MODE = 0x0400
        const val TL_SET_EAR_FIT_TEST = 0x0405
        const val FIND_MODE_MAX_DURATION_MS = 50_000L
        const val EAR_FIT_TEST_TIMEOUT_MS = 30_000L
        const val TL_EVENT_EAR_FIT = 4
    }
}
