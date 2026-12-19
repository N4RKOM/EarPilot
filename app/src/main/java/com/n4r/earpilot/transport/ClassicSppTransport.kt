package com.n4r.earpilot.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.n4r.earpilot.util.AppIoFailure
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.asConnectionFailure
import com.n4r.earpilot.util.fail
import com.n4r.earpilot.util.runAbortable
import com.n4r.earpilot.util.runSuspendCatching
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Bluetooth Classic RFCOMM transport used by WM and TL-over-OPPOv1 devices. */
@Singleton
@SuppressLint("MissingPermission")
open class ClassicSppTransport @Inject constructor(@ApplicationContext context: Context) : HeadsetTransport {
    private data class SocketSession(
        val address: String,
        val socket: BluetoothSocket,
        var reader: Job? = null,
    )

    protected open val serviceUuid: UUID = STANDARD_SPP_UUID
    override open val mode = TransportMode.STANDARD_SPP
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    override val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<TransportEvent>(extraBufferCapacity = 128)
    override val events = _events.asSharedFlow()
    private val sessions = ActiveSessionSlot<SocketSession>()
    private val lifecycleMutex = Mutex()
    private val writeMutex = Mutex()

    override suspend fun connect(address: String): Result<Unit> = withContext(Dispatchers.IO) {
        val bluetoothEnabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        if (!bluetoothEnabled) {
            return@withContext rejectBluetoothOff(address)
        }

        val opened = openSession(address)
        if (opened.isFailure) {
            return@withContext Result.failure(opened.exceptionOrNull()!!)
        }
        connectSession(opened.getOrThrow())
    }

    private suspend fun rejectBluetoothOff(address: String): Result<Unit> {
        lifecycleMutex.withLock {
            disconnectLocked()
            _state.value = TransportState.BluetoothOff(address)
            emit("Bluetooth is off; RFCOMM socket was not opened")
        }
        return Result.failure(AppIoFailure(FailureKind.BLUETOOTH, "Bluetooth выключен"))
    }

    private suspend fun openSession(address: String): Result<SocketSession> = lifecycleMutex.withLock {
        try {
            disconnectLocked()
            _state.value = TransportState.Connecting(address)
            emit("Opening RFCOMM socket $serviceUuid")
            adapter?.cancelDiscovery()
            val created = adapter?.getRemoteDevice(address)?.createRfcommSocketToServiceRecord(serviceUuid)
                ?: fail(FailureKind.BLUETOOTH, "Bluetooth adapter is unavailable")
            Result.success(SocketSession(address, created).also(sessions::replace))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _state.value = TransportState.Error(address, error.message ?: error.javaClass.simpleName)
            emit("Connection failed: ${error.message ?: error.javaClass.simpleName}")
            Result.failure(error.asConnectionFailure())
        }
    }

    private suspend fun connectSession(session: SocketSession): Result<Unit> =
        try {
            // BluetoothSocket.connect() ignores interruption; closing the socket is the only
            // way to end it, so a timeout or cancellation closes it and returns at once.
            runAbortable(
                scope = scope,
                timeoutMillis = CONNECT_TIMEOUT_MILLIS,
                abort = { session.socket.close() },
            ) { session.socket.connect() }
            activateSession(session)
        } catch (timeout: TimeoutCancellationException) {
            val error = AppIoFailure(FailureKind.NO_RESPONSE, "Bluetooth connection timed out", timeout)
            if (failSession(session, error)) {
                emit("Connection failed: ${error.message}")
            }
            Result.failure(error)
        } catch (cancelled: CancellationException) {
            cancelSession(session)
            throw cancelled
        } catch (error: Throwable) {
            if (failSession(session, error)) {
                emit("Connection failed: ${error.message ?: error.javaClass.simpleName}")
            }
            Result.failure(error.asConnectionFailure())
        }

    private suspend fun activateSession(session: SocketSession): Result<Unit> = lifecycleMutex.withLock {
        if (!sessions.isCurrent(session)) {
            Result.failure(CancellationException("Connection attempt was superseded"))
        } else {
            _state.value = TransportState.Ready(session.address)
            emit("Connected. Passive RX monitoring started; no data was sent.")
            session.reader = scope.launch { readLoop(session) }
            Result.success(Unit)
        }
    }

    private suspend fun cancelSession(session: SocketSession) {
        withContext(NonCancellable) {
            lifecycleMutex.withLock {
                if (sessions.clearIfCurrent(session)) {
                    closeSession(session)
                    _state.value = TransportState.Disconnected
                }
            }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            disconnectLocked()
        }
    }

    private fun disconnectLocked() {
        sessions.clear()?.let(::closeSession)
        if (_state.value !is TransportState.Disconnected) emit("Disconnected")
        _state.value = TransportState.Disconnected
    }

    private fun closeSession(session: SocketSession) {
        session.reader?.cancel()
        session.reader = null
        runCatching { session.socket.close() }
    }

    private suspend fun failSession(
        failedSession: SocketSession,
        error: Throwable,
    ): Boolean = lifecycleMutex.withLock {
        if (!sessions.clearIfCurrent(failedSession)) {
            false
        } else {
            closeSession(failedSession)
            _state.value = TransportState.Error(
                failedSession.address,
                error.message ?: error.javaClass.simpleName,
            )
            true
        }
    }

    override suspend fun send(bytes: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        var attemptedSession: SocketSession? = null
        val result = runSuspendCatching {
            require(bytes.isNotEmpty()) { "Refusing to send an empty frame" }
            writeMutex.withLock {
                val active = sessions.current() ?: fail(FailureKind.CONNECTION, "SPP is not connected")
                attemptedSession = active
                active.socket.outputStream.write(bytes)
                active.socket.outputStream.flush()
            }
            _events.emit(TransportEvent.RawTx(bytes.copyOf()))
        }
        result.exceptionOrNull()?.let { error ->
            emit("TX failed: ${error.message ?: error.javaClass.simpleName}")
            if (error is IOException || error is SecurityException) {
                attemptedSession?.let { failed ->
                    failSession(failed, error)
                }
            }
        }
        result.exceptionOrNull()
            ?.takeIf { it is IOException }
            ?.let { Result.failure(it.asConnectionFailure()) }
            ?: result
    }

    private suspend fun readLoop(session: SocketSession) {
        try {
            readFrames(session)
        } catch (error: IOException) {
            if (currentCoroutineContext().isActive) emit("RX stopped: ${error.message ?: "I/O error"}")
        } catch (error: SecurityException) {
            emit("Bluetooth permission lost: ${error.message}")
        } finally {
            finishReadLoop(session)
        }
    }

    private suspend fun readFrames(session: SocketSession) {
        val buffer = ByteArray(4096)
        val input = session.socket.inputStream
        while (currentCoroutineContext().isActive) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) _events.emit(TransportEvent.RawRx(buffer.copyOf(count)))
        }
    }

    private suspend fun finishReadLoop(session: SocketSession) {
        withContext(NonCancellable) {
            lifecycleMutex.withLock {
                // An explicit disconnect or replacement clears ownership first.
                // Only the active session may turn EOF into an error state.
                if (sessions.clearIfCurrent(session)) {
                    closeSession(session)
                    if (_state.value !is TransportState.Disconnected) {
                        _state.value = TransportState.Error(session.address, "Connection closed")
                    }
                } else {
                    runCatching { session.socket.close() }
                }
            }
        }
    }
    protected fun emit(message: String) { _events.tryEmit(TransportEvent.Log(message)) }

    companion object {
        val STANDARD_SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val CONNECT_TIMEOUT_MILLIS = 15_000L
    }
}
