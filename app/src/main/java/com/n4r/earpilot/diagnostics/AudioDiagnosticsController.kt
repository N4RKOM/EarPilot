package com.n4r.earpilot.diagnostics

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import timber.log.Timber
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.n4r.earpilot.R
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.ensure
import com.n4r.earpilot.util.fail
import com.n4r.earpilot.util.runSuspendCatching
import com.n4r.earpilot.viewmodel.UiMessage
import com.n4r.earpilot.viewmodel.uiMessage
import com.n4r.earpilot.viewmodel.userErrorMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

enum class TestChannel { LEFT, RIGHT, BOTH }

/** The test tone never reached the phone microphone within the measurement window. */
private class LatencySignalNotDetected : Exception("Latency signal not detected")

data class AudioDiagnosticState(
    val playingChannel: TestChannel? = null,
    val microphoneActive: Boolean = false,
    val microphoneLevel: Float = 0f,
    val measuringLatency: Boolean = false,
    val latencyMillis: Int? = null,
    val message: UiMessage? = null,
    val messageIsError: Boolean = true,
)

data class AudioRouteInfo(
    val name: String,
    val type: String,
    val sampleRates: List<Int>,
)

/** Local Android audio tests. No headset protocol command is sent by this class. */
class AudioDiagnosticsController(
    private val context: Context,
    /** Remembered headset; search tones must not reach another Bluetooth speaker. */
    private val preferredAddress: () -> String? = { null },
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(AudioDiagnosticState())
    val state = _state.asStateFlow()
    private var playbackJob: Job? = null
    private var playbackSessionId = 0L
    private var searchFinishedCallback: (() -> Unit)? = null
    private var microphoneJob: Job? = null
    private var latencyJob: Job? = null

    fun play(channel: TestChannel) {
        stopPlayback()
        val sessionId = ++playbackSessionId
        playbackJob = scope.launch {
            var error: Throwable? = null
            try {
                _state.update { it.copy(playingChannel = channel, message = null) }
                error = runSuspendCatching {
                    withContext(Dispatchers.IO) { playTone(channel, TEST_TONE_DURATION_MS) }
                }.exceptionOrNull()
            } finally {
                finishPlayback(sessionId, error)
            }
        }
    }

    /**
     * Repeats a moderate stereo tone on the selected Android audio channels for at most 30 seconds.
     * This never sends a headset protocol command; Android decides which active audio route receives it.
     */
    fun playSearch(channel: TestChannel, onFinished: () -> Unit = {}) {
        stopPlayback()
        val sessionId = ++playbackSessionId
        searchFinishedCallback = onFinished
        playbackJob = scope.launch {
            var error: Throwable? = null
            try {
                _state.update { it.copy(playingChannel = channel, message = null) }
                error = runSuspendCatching {
                    withContext(Dispatchers.IO) { playSearchPattern(channel) }
                }.exceptionOrNull()
            } finally {
                finishPlayback(sessionId, error)
            }
        }
    }

    fun stopPlayback(afterStopped: (() -> Unit)? = null) {
        val activeJob = playbackJob
        if (afterStopped != null) {
            if (activeJob == null) {
                afterStopped()
                return
            }
            searchFinishedCallback = afterStopped
        }
        activeJob?.cancel()
        _state.update { it.copy(playingChannel = null) }
        if (activeJob == null) completeSearchSession()
    }

    private fun finishPlayback(sessionId: Long, error: Throwable?) {
        if (sessionId != playbackSessionId) return
        playbackJob = null
        _state.update { current ->
            current.copy(
                playingChannel = null,
                message = error?.let { userErrorMessage(it, R.string.message_error_audio) },
                messageIsError = true,
            )
        }
        completeSearchSession()
    }

    private fun completeSearchSession() {
        val callback = searchFinishedCallback ?: return
        searchFinishedCallback = null
        callback()
    }

    fun toggleMicrophone() {
        if (microphoneJob?.isActive == true) {
            stopMicrophone()
        } else {
            startMicrophone()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicrophone() {
        if (!hasRecordPermission()) {
            _state.update { current ->
                current.copy(
                    message = uiMessage(R.string.message_error_permission),
                    messageIsError = true,
                )
            }
            return
        }
        microphoneJob = scope.launch(Dispatchers.IO) {
            var recorder: AudioRecord? = null
            try {
                val bufferSize = microphoneBufferSize()
                // Creation throws when the microphone is unavailable; this scope has no
                // exception handler, so it must stay inside the reported failure path.
                recorder = createRecorder(bufferSize)
                recorder.startRecording()
                _state.update { it.copy(microphoneActive = true, message = null) }
                val samples = ShortArray(bufferSize / 2)
                while (isActive) {
                    val read = recorder.read(samples, 0, samples.size)
                    if (read > 0) {
                        _state.update { it.copy(microphoneLevel = rms(samples, read)) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { current ->
                    current.copy(
                        message = userErrorMessage(error, R.string.message_error_audio),
                        messageIsError = true,
                    )
                }
            } finally {
                recorder?.let { active ->
                    runCatching { active.stop() }
                    active.release()
                }
                _state.update { it.copy(microphoneActive = false, microphoneLevel = 0f) }
            }
        }
    }

    fun stopMicrophone() {
        microphoneJob?.cancel()
        microphoneJob = null
        _state.update { it.copy(microphoneActive = false, microphoneLevel = 0f) }
    }

    @SuppressLint("MissingPermission")
    fun measureLatency() {
        if (!hasRecordPermission()) {
            _state.update { current ->
                current.copy(
                    message = uiMessage(R.string.message_error_permission),
                    messageIsError = true,
                )
            }
            return
        }
        stopMicrophone()
        stopPlayback()
        latencyJob?.cancel()
        latencyJob = scope.launch {
            _state.update { it.copy(measuringLatency = true, latencyMillis = null, message = null) }
            val result = runSuspendCatching { withContext(Dispatchers.IO) { measureAcousticLatency() } }
            _state.update { current ->
                current.copy(
                    measuringLatency = false,
                    latencyMillis = result.getOrNull(),
                    message = result.exceptionOrNull()?.let {
                        if (it is LatencySignalNotDetected) {
                            uiMessage(R.string.message_latency_no_signal)
                        } else {
                            userErrorMessage(it, R.string.message_error_audio)
                        }
                    },
                    messageIsError = true,
                )
            }
        }
    }

    private fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun measureAcousticLatency(): Int {
        val bufferSize = microphoneBufferSize()
        val recorder = createRecorder(bufferSize)
        var keepAlive: AudioTrack? = null
        val track = try {
            keepAlive = createToneTrack(
                TestChannel.BOTH,
                LATENCY_KEEP_ALIVE_MS,
                frequencyHz = LATENCY_KEEP_ALIVE_HZ,
                amplitude = LATENCY_KEEP_ALIVE_AMPLITUDE,
            )
            createToneTrack(TestChannel.BOTH, LATENCY_TONE_DURATION_MS, amplitude = LATENCY_TONE_AMPLITUDE)
        } catch (error: Throwable) {
            keepAlive?.release()
            recorder.release()
            throw error
        }
        // Short reads keep the timing resolution at a few milliseconds; reading the
        // whole recorder buffer at once quantized the result to ~100 ms blocks.
        val samples = ShortArray(LATENCY_CHUNK_FRAMES)
        // Sliding window for the narrow-band 1 kHz detector: a steady background or the
        // microphone start-up transient hardly changes the energy at exactly this frequency.
        val window = ShortArray(LATENCY_WINDOW_FRAMES)
        fun pushChunk(read: Int) {
            System.arraycopy(window, read, window, 0, window.size - read)
            System.arraycopy(samples, 0, window, window.size - read, read)
        }
        try {
            recorder.startRecording()
            // An idle Bluetooth audio link needs a few hundred milliseconds to start, which
            // would be counted as latency. An inaudible stream wakes the link before the tone.
            val streamStarted = SystemClock.elapsedRealtime()
            keepAlive?.play()
            val warmupEnd = SystemClock.elapsedRealtime() + LATENCY_WARMUP_MS
            while (SystemClock.elapsedRealtime() < warmupEnd) {
                recorder.read(samples, 0, samples.size)
            }
            var baseline = 0f
            val baselineEnd = max(
                SystemClock.elapsedRealtime() + LATENCY_BASELINE_MS,
                streamStarted + LATENCY_STREAM_SETTLE_MS,
            )
            while (SystemClock.elapsedRealtime() < baselineEnd) {
                val read = recorder.read(samples, 0, samples.size)
                if (read == samples.size) {
                    pushChunk(read)
                    baseline = max(baseline, toneAmplitude(window))
                }
            }
            val threshold = max(MIN_LATENCY_TONE, baseline * LATENCY_BASELINE_FACTOR)
            val started = SystemClock.elapsedRealtimeNanos()
            track.play()
            var peak = 0f
            var consecutive = 0
            var firstAboveNanos = 0L
            while ((SystemClock.elapsedRealtimeNanos() - started) / 1_000_000 < LATENCY_TIMEOUT_MS) {
                val read = recorder.read(samples, 0, samples.size)
                if (read != samples.size) continue
                pushChunk(read)
                val level = toneAmplitude(window)
                peak = max(peak, level)
                if (level >= threshold) {
                    if (consecutive == 0) {
                        // The chunk was returned after its last frame was captured; place the
                        // detection in the middle of the chunk instead of at its end.
                        val chunkNanos = read * 1_000_000_000L / SAMPLE_RATE
                        firstAboveNanos = SystemClock.elapsedRealtimeNanos() - chunkNanos / 2
                    }
                    consecutive++
                    if (consecutive >= LATENCY_CONFIRM_CHUNKS) {
                        val latencyMillis = ((firstAboveNanos - started) / 1_000_000).toInt().coerceAtLeast(0)
                        Timber.tag(TAG).i(
                            "Latency detected: %d ms baseline=%.4f threshold=%.4f level=%.4f",
                            latencyMillis, baseline, threshold, level,
                        )
                        return latencyMillis
                    }
                } else {
                    consecutive = 0
                }
            }
            Timber.tag(TAG).w("Latency signal not detected: baseline=%.4f threshold=%.4f peak=%.4f", baseline, threshold, peak)
            throw LatencySignalNotDetected()
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
            runCatching { track.stop() }
            track.release()
            keepAlive?.let { active ->
                runCatching { active.stop() }
                active.release()
            }
        }
    }

    private suspend fun playSearchPattern(channel: TestChannel) {
        val audioManager = context.getSystemService(AudioManager::class.java)
            ?: fail(FailureKind.AUDIO, "Аудиосистема Android недоступна")
        val bluetoothOutput = audioManager.findBluetoothAudioOutput(preferredAddress())
            ?: fail(FailureKind.AUDIO, "Аудиомаршрут сохранённых наушников не найден")
        val originalVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val searchVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val volumeRaised = originalVolume < searchVolume
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(searchAudioAttributes())
            .setOnAudioFocusChangeListener({ }, Handler(Looper.getMainLooper()))
            .build()
        ensure(audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED, FailureKind.AUDIO) {
            "Не удалось получить аудиофокус. Остановите другое воспроизведение и повторите"
        }
        try {
            if (volumeRaised) {
                saveInterruptedSearchVolume(originalVolume)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, searchVolume, 0)
            }
            val deadline = SystemClock.elapsedRealtime() + SEARCH_MAX_DURATION_MS
            val track = createStreamingSearchTrack(bluetoothOutput)
            var highTone = false
            try {
                track.play()
                _state.update { current ->
                    current.copy(
                        message = uiMessage(R.string.message_audio_routed),
                        messageIsError = false,
                    )
                }
                Timber.tag(TAG).i(
                    "Search playback started: channel=%s preferred=%s",
                    channel,
                    bluetoothOutput.productName,
                )
                while (SystemClock.elapsedRealtime() < deadline && currentCoroutineContext().isActive) {
                    val samples = createStereoSamples(
                        channel = channel,
                        durationMs = SEARCH_TONE_DURATION_MS,
                        frequencyHz = if (highTone) SEARCH_HIGH_FREQUENCY_HZ else SEARCH_LOW_FREQUENCY_HZ,
                        amplitude = SEARCH_AMPLITUDE,
                    )
                    ensure(track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING) == samples.size, FailureKind.AUDIO) {
                        "Не удалось передать сигнал в Bluetooth-аудиомаршрут"
                    }
                    val silence = ShortArray(SAMPLE_RATE * SEARCH_TONE_GAP_MS.toInt() / 1_000 * 2)
                    track.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
                    highTone = !highTone
                    val routed = track.routedDevice
                    if (routed != null && routed.id != bluetoothOutput.id) {
                        error("Android направил звук на ${routed.productName}, а не на выбранные наушники")
                    }
                }
            } finally {
                runCatching { track.stop() }
                track.release()
            }
        } finally {
            if (volumeRaised) {
                restoreSearchVolume(audioManager, originalVolume)
            }
            audioManager.abandonAudioFocusRequest(focusRequest)
        }
    }

    private suspend fun playTone(
        channel: TestChannel,
        durationMs: Int,
        frequencyHz: Double = TEST_FREQUENCY_HZ,
        amplitude: Double = TEST_AMPLITUDE,
        preferredDevice: AudioDeviceInfo? = null,
    ) {
        val track = createToneTrack(channel, durationMs, frequencyHz, amplitude, preferredDevice)
        try {
            track.play()
            delay(durationMs.toLong() + 80L)
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    private fun createToneTrack(
        channel: TestChannel,
        durationMs: Int,
        frequencyHz: Double = TEST_FREQUENCY_HZ,
        amplitude: Double = TEST_AMPLITUDE,
        preferredDevice: AudioDeviceInfo? = null,
    ): AudioTrack {
        val samples = createStereoSamples(channel, durationMs, frequencyHz, amplitude)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        if (preferredDevice != null && !track.setPreferredDevice(preferredDevice)) {
            track.release()
            error("Android не смог направить сигнал на ${preferredDevice.productName}")
        }
        track.setVolume(1f)
        check(track.write(samples, 0, samples.size) == samples.size) { "Не удалось подготовить тестовый сигнал" }
        return track
    }

    private fun createStreamingSearchTrack(preferredDevice: AudioDeviceInfo): AudioTrack {
        val minimum = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        ensure(minimum > 0, FailureKind.AUDIO) { "Bluetooth-аудиомаршрут не поддерживает стереосигнал" }
        val track = AudioTrack.Builder()
            .setAudioAttributes(searchAudioAttributes())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(max(minimum, SAMPLE_RATE / 2))
            .build()
        ensure(track.state == AudioTrack.STATE_INITIALIZED, FailureKind.AUDIO) { "Не удалось открыть Bluetooth-аудиомаршрут" }
        if (!track.setPreferredDevice(preferredDevice)) {
            track.release()
            error("Android не смог направить сигнал на ${preferredDevice.productName}")
        }
        track.setVolume(1f)
        return track
    }

    private fun createStereoSamples(
        channel: TestChannel,
        durationMs: Int,
        frequencyHz: Double,
        amplitude: Double,
    ): ShortArray {
        val frameCount = SAMPLE_RATE * durationMs / 1_000
        return ShortArray(frameCount * 2).also { samples ->
            repeat(frameCount) { frame ->
                val fade = minOf(frame / FADE_FRAMES.toFloat(), (frameCount - frame) / FADE_FRAMES.toFloat(), 1f)
                val value = (sin(2.0 * PI * frequencyHz * frame / SAMPLE_RATE) * amplitude * fade * Short.MAX_VALUE)
                    .toInt().toShort()
                samples[frame * 2] = if (channel == TestChannel.RIGHT) 0 else value
                samples[frame * 2 + 1] = if (channel == TestChannel.LEFT) 0 else value
            }
        }
    }

    private fun searchAudioAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Amplitude (0..1) of the test frequency in [window], by the Goertzel algorithm. */
    private fun toneAmplitude(window: ShortArray): Float {
        val coefficient = 2.0 * cos(2.0 * PI * TEST_FREQUENCY_HZ / SAMPLE_RATE)
        var previous = 0.0
        var beforePrevious = 0.0
        for (sample in window) {
            val current = sample / 32768.0 + coefficient * previous - beforePrevious
            beforePrevious = previous
            previous = current
        }
        val power = previous * previous + beforePrevious * beforePrevious -
            coefficient * previous * beforePrevious
        return (2.0 * sqrt(max(power, 0.0)) / window.size).toFloat()
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(bufferSize: Int): AudioRecord = AudioRecord.Builder()
        .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        .setAudioFormat(
            AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build(),
        )
        .setBufferSizeInBytes(bufferSize)
        .build()
        .also { ensure(it.state == AudioRecord.STATE_INITIALIZED, FailureKind.AUDIO) { "Микрофон недоступен" } }

    private fun microphoneBufferSize(): Int = max(
        AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ),
        SAMPLE_RATE / 5,
    )

    private fun rms(samples: ShortArray, count: Int): Float {
        if (count <= 0) return 0f
        var sum = 0.0
        repeat(count) { index ->
            val normalized = samples[index] / Short.MAX_VALUE.toDouble()
            sum += normalized * normalized
        }
        return sqrt(sum / count).toFloat().coerceIn(0f, 1f)
    }

    private fun saveInterruptedSearchVolume(volume: Int) {
        val saved = context.getSharedPreferences(
            SEARCH_VOLUME_PREFERENCES,
            Context.MODE_PRIVATE,
        ).edit().putInt(KEY_SEARCH_ORIGINAL_VOLUME, volume).commit()
        check(saved) { "Не удалось сохранить исходную громкость мультимедиа" }
    }

    private fun restoreSearchVolume(
        audioManager: AudioManager,
        originalVolume: Int,
    ) {
        if (
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) ==
            audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        ) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, originalVolume, 0)
        }
        context.getSharedPreferences(
            SEARCH_VOLUME_PREFERENCES,
            Context.MODE_PRIVATE,
        ).edit { remove(KEY_SEARCH_ORIGINAL_VOLUME) }
    }

    override fun close() {
        stopPlayback()
        stopMicrophone()
        latencyJob?.cancel()
        scope.cancel()
    }

    companion object {
        fun restoreInterruptedSearchVolume(context: Context) {
            val preferences = context.getSharedPreferences(
                SEARCH_VOLUME_PREFERENCES,
                Context.MODE_PRIVATE,
            )
            if (!preferences.contains(KEY_SEARCH_ORIGINAL_VOLUME)) return
            val audioManager = context.getSystemService(AudioManager::class.java)
            val originalVolume = preferences.getInt(KEY_SEARCH_ORIGINAL_VOLUME, -1)
            if (audioManager != null && originalVolume >= 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, originalVolume, 0)
            }
            preferences.edit { remove(KEY_SEARCH_ORIGINAL_VOLUME) }
        }

        fun inspectRoute(context: Context, preferredAddress: String?): AudioRouteInfo? {
            val manager = context.getSystemService(AudioManager::class.java) ?: return null
            val route = manager.findBluetoothAudioOutput(preferredAddress) ?: return null
            val type = when (route.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
                else -> "Bluetooth LE Audio"
            }
            return AudioRouteInfo(
                name = route.productName?.toString().orEmpty().ifBlank { "Bluetooth-аудиоустройство" },
                type = type,
                sampleRates = route.sampleRates.filter { it > 0 }.sorted(),
            )
        }

        private const val SAMPLE_RATE = 48_000
        private const val SEARCH_VOLUME_PREFERENCES = "audio_diagnostics"
        private const val KEY_SEARCH_ORIGINAL_VOLUME = "search_original_volume"
        private const val TAG = "RlmeAudioDiagnostics"
        private const val TEST_FREQUENCY_HZ = 1_000.0
        private const val TEST_AMPLITUDE = 0.18
        private const val SEARCH_AMPLITUDE = 0.42
        private const val TEST_TONE_DURATION_MS = 900
        private const val SEARCH_MAX_DURATION_MS = 30_000L
        private const val SEARCH_TONE_DURATION_MS = 420
        private const val SEARCH_TONE_GAP_MS = 140L
        private const val SEARCH_LOW_FREQUENCY_HZ = 900.0
        private const val SEARCH_HIGH_FREQUENCY_HZ = 1_400.0
        private const val LATENCY_TONE_DURATION_MS = 350
        private const val LATENCY_TONE_AMPLITUDE = 0.4
        /** Inaudible stream that keeps the Bluetooth link running until the tone starts. */
        private const val LATENCY_KEEP_ALIVE_MS = 5_000
        private const val LATENCY_KEEP_ALIVE_HZ = 300.0
        private const val LATENCY_KEEP_ALIVE_AMPLITUDE = 0.002
        private const val LATENCY_STREAM_SETTLE_MS = 1_500L
        private const val LATENCY_TIMEOUT_MS = 3_000L
        /** Skipped so that the microphone start-up transient does not inflate the noise floor. */
        private const val LATENCY_WARMUP_MS = 250L
        private const val LATENCY_BASELINE_MS = 400L
        private const val LATENCY_CHUNK_FRAMES = SAMPLE_RATE / 400
        /** Ten periods of the 1 kHz tone, so the detector sees whole cycles. */
        private const val LATENCY_WINDOW_FRAMES = SAMPLE_RATE / 100
        private const val LATENCY_CONFIRM_CHUNKS = 3
        private const val LATENCY_BASELINE_FACTOR = 3f
        private const val MIN_LATENCY_TONE = 0.006f
        private const val FADE_FRAMES = 480
    }
}
