package com.n4r.earpilot.diagnostics

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import timber.log.Timber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.ensure
import com.n4r.earpilot.util.fail

/**
 * Plays a moderate, generated broadband demo loop through the active Bluetooth media route.
 * The commercial audition asset from the original application is intentionally not copied.
 */
class HearingPreviewPlayer(
    private val context: Context,
    private val preferredAddress: () -> String? = { null },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var track: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null
    private var audioManager: AudioManager? = null
    private var playbackJob: Job? = null

    suspend fun start(): String = withContext(Dispatchers.IO) {
        stop()
        val manager = context.getSystemService(AudioManager::class.java)
            ?: fail(FailureKind.AUDIO, "Аудиосистема Android недоступна")
        val output = manager.findBluetoothAudioOutput(preferredAddress())
            ?: fail(FailureKind.AUDIO, "Аудиомаршрут сохранённых наушников не найден")
        check(manager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) {
            "Увеличьте громкость мультимедиа: сейчас она выключена"
        }
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener({ }, Handler(Looper.getMainLooper()))
            .build()
        ensure(manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED, FailureKind.AUDIO) {
            "Не удалось получить аудиофокус. Остановите другое воспроизведение и повторите"
        }
        val minimumBuffer = AudioTrack.getMinBufferSize(
            HearingPreviewSignal.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        ensure(minimumBuffer > 0, FailureKind.AUDIO) { "Bluetooth-аудиомаршрут не поддерживает стереосигнал" }
        val bufferBytes = max(
            minimumBuffer,
            HearingPreviewSignal.SAMPLE_RATE * HearingPreviewSignal.CHANNEL_COUNT * Short.SIZE_BYTES / 4,
        )
        val createdTrack = try {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(HearingPreviewSignal.SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
                .build()
        } catch (error: Throwable) {
            manager.abandonAudioFocusRequest(request)
            throw error
        }
        try {
            ensure(createdTrack.state == AudioTrack.STATE_INITIALIZED, FailureKind.AUDIO) {
                "Не удалось открыть Bluetooth-аудиомаршрут"
            }
            check(createdTrack.setPreferredDevice(output)) {
                "Android не смог направить сигнал на ${output.productName}"
            }
            createdTrack.setVolume(1f)
            val samples = HearingPreviewSignal.createLoop()
            val initialCount = minOf(STREAM_CHUNK_SAMPLES, samples.size)
            check(
                createdTrack.write(samples, 0, initialCount, AudioTrack.WRITE_BLOCKING) == initialCount,
            ) { "Не удалось подготовить демонстрационный сигнал" }
            createdTrack.play()
            synchronized(this@HearingPreviewPlayer) {
                audioManager = manager
                focusRequest = request
                track = createdTrack
                playbackJob = scope.launch {
                    streamLoop(createdTrack, output, samples, initialCount)
                }
            }
            Timber.tag(TAG).i("Hearing audition stream started: preferred=%s", output.productName)
        } catch (error: Throwable) {
            release(createdTrack, manager, request)
            throw error
        }
        output.productName?.toString().orEmpty().ifBlank { "Bluetooth-аудиоустройство" }
    }

    fun stop() {
        val resources = synchronized(this) {
            val current = PlaybackResources(track, audioManager, focusRequest, playbackJob)
            track = null
            audioManager = null
            focusRequest = null
            playbackJob = null
            current
        }
        resources.job?.cancel()
        resources.track?.let { current -> release(current, resources.manager, resources.request) }
    }

    private suspend fun streamLoop(
        currentTrack: AudioTrack,
        output: AudioDeviceInfo,
        samples: ShortArray,
        startOffset: Int,
    ) {
        var offset = startOffset % samples.size
        try {
            while (currentCoroutineContext().isActive) {
                val count = minOf(STREAM_CHUNK_SAMPLES, samples.size - offset)
                val written = currentTrack.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                ensure(written > 0, FailureKind.AUDIO) { "Bluetooth-аудиомаршрут прекратил принимать звук: $written" }
                offset = (offset + written) % samples.size
                currentTrack.routedDevice?.let { routed ->
                    check(routed.id == output.id) {
                        "Android перенаправил звук на ${routed.productName}"
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Timber.tag(TAG).e(error, "Hearing audition stream failed")
        } finally {
            val ownedResources = synchronized(this) {
                if (track !== currentTrack) return@synchronized null
                val current = PlaybackResources(track, audioManager, focusRequest, playbackJob)
                track = null
                audioManager = null
                focusRequest = null
                playbackJob = null
                current
            }
            ownedResources?.track?.let { ownedTrack ->
                release(ownedTrack, ownedResources.manager, ownedResources.request)
            }
        }
    }

    private fun release(
        currentTrack: AudioTrack,
        manager: AudioManager?,
        request: AudioFocusRequest?,
    ) {
        runCatching { currentTrack.pause() }
        runCatching { currentTrack.flush() }
        runCatching { currentTrack.stop() }
        currentTrack.release()
        if (manager != null && request != null) manager.abandonAudioFocusRequest(request)
    }

    private data class PlaybackResources(
        val track: AudioTrack?,
        val manager: AudioManager?,
        val request: AudioFocusRequest?,
        val job: Job?,
    )

    private companion object {
        const val STREAM_CHUNK_SAMPLES = 4_096
        const val TAG = "RlmeHearingPreview"
    }
}

/** Plays a user-selected audio document through the same Bluetooth media route as the demo loop. */
class HearingAudioFilePlayer(
    private val context: Context,
    private val preferredAddress: () -> String? = { null },
) {
    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var audioManager: AudioManager? = null

    suspend fun start(uri: Uri, startPositionMs: Int = 0): String = withContext(Dispatchers.IO) {
        stop()
        val manager = context.getSystemService(AudioManager::class.java)
            ?: fail(FailureKind.AUDIO, "Аудиосистема Android недоступна")
        val output = manager.findBluetoothAudioOutput(preferredAddress())
            ?: fail(FailureKind.AUDIO, "Аудиомаршрут сохранённых наушников не найден")
        check(manager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) {
            "Увеличьте громкость мультимедиа: сейчас она выключена"
        }
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener({ }, Handler(Looper.getMainLooper()))
            .build()
        ensure(manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED, FailureKind.AUDIO) {
            "Не удалось получить аудиофокус. Остановите другое воспроизведение и повторите"
        }
        val createdPlayer = MediaPlayer()
        try {
            createdPlayer.setAudioAttributes(attributes)
            createdPlayer.setDataSource(context, uri)
            createdPlayer.isLooping = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ensure(createdPlayer.setPreferredDevice(output), FailureKind.AUDIO) {
                    "Android не смог направить аудиофайл на ${output.productName}"
                }
            }
            createdPlayer.prepare()
            if (startPositionMs > 0) {
                createdPlayer.seekTo(startPositionMs.coerceAtMost(createdPlayer.duration.coerceAtLeast(0)))
            }
            createdPlayer.start()
            synchronized(this@HearingAudioFilePlayer) {
                player = createdPlayer
                audioManager = manager
                focusRequest = request
            }
            Timber.tag(TAG).i("User hearing audition started: preferred=%s", output.productName)
        } catch (error: Throwable) {
            release(createdPlayer, manager, request)
            throw error
        }
        output.productName?.toString().orEmpty().ifBlank { "Bluetooth-аудиоустройство" }
    }

    fun stop() {
        val resources = synchronized(this) {
            val current = PlaybackResources(player, audioManager, focusRequest)
            player = null
            audioManager = null
            focusRequest = null
            current
        }
        resources.player?.let { current -> release(current, resources.manager, resources.request) }
    }

    fun seekTo(positionMs: Int): HearingPreviewPlaybackState = synchronized(this) {
        val current = player ?: return@synchronized HearingPreviewPlaybackState()
        runCatching {
            current.seekTo(positionMs.coerceIn(0, current.duration.coerceAtLeast(0)))
            current.playbackState()
        }.getOrDefault(HearingPreviewPlaybackState())
    }

    fun playbackState(): HearingPreviewPlaybackState = synchronized(this) {
        player?.let { current ->
            runCatching { current.playbackState() }.getOrDefault(HearingPreviewPlaybackState())
        } ?: HearingPreviewPlaybackState()
    }

    private fun release(
        currentPlayer: MediaPlayer,
        manager: AudioManager?,
        request: AudioFocusRequest?,
    ) {
        runCatching { currentPlayer.pause() }
        runCatching { currentPlayer.stop() }
        currentPlayer.release()
        if (manager != null && request != null) manager.abandonAudioFocusRequest(request)
    }

    private data class PlaybackResources(
        val player: MediaPlayer?,
        val manager: AudioManager?,
        val request: AudioFocusRequest?,
    )

    private companion object {
        const val TAG = "RlmeHearingPreview"
    }
}

data class HearingPreviewPlaybackState(
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val isPlaying: Boolean = false,
)

private fun MediaPlayer.playbackState(): HearingPreviewPlaybackState = HearingPreviewPlaybackState(
    positionMs = currentPosition.coerceAtLeast(0),
    durationMs = duration.coerceAtLeast(0),
    isPlaying = isPlaying,
)

internal object HearingPreviewSignal {
    const val SAMPLE_RATE = 48_000
    const val CHANNEL_COUNT = 2
    private const val LOOP_SECONDS = 6
    private const val MAX_AMPLITUDE = 0.32

    /** Harmonic bass, voice and treble content makes profile switching audible without an asset. */
    fun createLoop(): ShortArray {
        val frames = SAMPLE_RATE * LOOP_SECONDS
        return ShortArray(frames * CHANNEL_COUNT).also { samples ->
            repeat(frames) { frame ->
                val time = frame.toDouble() / SAMPLE_RATE
                val slowEnvelope = 0.78 + 0.14 * sin(2.0 * PI * time / LOOP_SECONDS - PI / 2.0)
                val pulse = 0.75 + 0.25 * sin(2.0 * PI * 2.0 * time)
                val bass = 0.090 * sin(2.0 * PI * 82.0 * time) +
                    0.055 * sin(2.0 * PI * 164.0 * time)
                val body = 0.050 * sin(2.0 * PI * 246.0 * time) +
                    0.040 * sin(2.0 * PI * 656.0 * time)
                val detail = 0.025 * sin(2.0 * PI * 1_200.0 * time) +
                    0.014 * sin(2.0 * PI * 4_800.0 * time)
                val left = (bass * pulse + body + detail) * slowEnvelope
                val right = (
                    bass * pulse +
                        0.050 * sin(2.0 * PI * 246.0 * time + 0.18) +
                        0.040 * sin(2.0 * PI * 656.0 * time + 0.12) +
                        0.025 * sin(2.0 * PI * 1_200.0 * time + 0.08) +
                        0.014 * sin(2.0 * PI * 4_800.0 * time + 0.05)
                    ) * slowEnvelope
                samples[frame * CHANNEL_COUNT] = pcm(left)
                samples[frame * CHANNEL_COUNT + 1] = pcm(right)
            }
        }
    }

    private fun pcm(value: Double): Short =
        (value.coerceIn(-MAX_AMPLITUDE, MAX_AMPLITUDE) * Short.MAX_VALUE).toInt().toShort()
}
