package com.n4r.earpilot.diagnostics

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.fail

data class AudioWaveformData(
    val amplitudes: List<Float>,
    val durationMs: Long,
)

/** Decodes an audio document once and retains only compact peak buckets for the UI. */
class AudioWaveformExtractor(private val context: Context) {
    suspend fun extract(uri: Uri, bucketCount: Int = DEFAULT_BUCKET_COUNT): Result<AudioWaveformData> =
        withContext(Dispatchers.Default) {
            runCatching { decode(uri, bucketCount.coerceIn(MIN_BUCKET_COUNT, MAX_BUCKET_COUNT)) }
        }

    private suspend fun decode(uri: Uri, bucketCount: Int): AudioWaveformData {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: fail(FailureKind.AUDIO, "В выбранном файле нет аудиодорожки")
            extractor.selectTrack(trackIndex)
            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: fail(FailureKind.AUDIO, "Формат аудиодорожки не определён")
            val declaredDurationUs = inputFormat.getLongOrDefault(MediaFormat.KEY_DURATION, 0L)
            val decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }
            codec = decoder

            val peaks = FloatArray(bucketCount)
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var outputFormat = inputFormat
            var lastPresentationUs = 0L
            while (!outputEnded) {
                currentCoroutineContext().ensureActive()
                if (!inputEnded) {
                    val inputIndex = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                            ?: error("Декодер не предоставил входной буфер")
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                sampleSize,
                                extractor.sampleTime.coerceAtLeast(0L),
                                0,
                            )
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = decoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outputFormat = decoder.outputFormat
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outputIndex >= 0) {
                        if (info.size > 0) {
                            val outputBuffer = decoder.getOutputBuffer(outputIndex)
                            if (outputBuffer != null) {
                                val peak = pcmPeak(
                                    buffer = outputBuffer,
                                    offset = info.offset,
                                    size = info.size,
                                    encoding = outputFormat.getIntegerOrDefault(
                                        MediaFormat.KEY_PCM_ENCODING,
                                        AudioFormat.ENCODING_PCM_16BIT,
                                    ),
                                )
                                lastPresentationUs = max(lastPresentationUs, info.presentationTimeUs)
                                val durationUs = declaredDurationUs.coerceAtLeast(lastPresentationUs + 1L)
                                val bucket = ((info.presentationTimeUs.coerceAtLeast(0L) * bucketCount) / durationUs)
                                    .toInt()
                                    .coerceIn(0, bucketCount - 1)
                                peaks[bucket] = max(peaks[bucket], peak)
                            }
                        }
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            val durationUs = declaredDurationUs.coerceAtLeast(lastPresentationUs)
            return AudioWaveformData(
                amplitudes = normalizeWaveformPeaks(peaks),
                durationMs = (durationUs / 1_000L).coerceAtLeast(1L),
            )
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    private fun pcmPeak(buffer: ByteBuffer, offset: Int, size: Int, encoding: Int): Float {
        if (size <= 0) return 0f
        val pcm = buffer.duplicate().order(ByteOrder.nativeOrder()).apply {
            position(offset.coerceIn(0, limit()))
            limit((offset + size).coerceIn(position(), capacity()))
        }.slice().order(ByteOrder.nativeOrder())
        var peak = 0f
        when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val samples = pcm.asFloatBuffer()
                while (samples.hasRemaining()) peak = max(peak, abs(samples.get()).coerceAtMost(1f))
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                while (pcm.hasRemaining()) {
                    peak = max(peak, abs((pcm.get().toInt() and 0xFF) - 128) / 128f)
                }
            }
            else -> {
                val samples = pcm.asShortBuffer()
                while (samples.hasRemaining()) peak = max(peak, abs(samples.get().toInt()) / 32768f)
            }
        }
        return peak
    }

    private companion object {
        const val DEFAULT_BUCKET_COUNT = 112
        const val MIN_BUCKET_COUNT = 48
        const val MAX_BUCKET_COUNT = 256
        const val CODEC_TIMEOUT_US = 10_000L
    }
}

internal fun normalizeWaveformPeaks(peaks: FloatArray): List<Float> {
    if (peaks.isEmpty()) return emptyList()
    val filled = peaks.copyOf()
    for (index in filled.indices) {
        if (filled[index] == 0f) {
            filled[index] = max(
                filled.getOrElse(index - 1) { 0f },
                peaks.getOrElse(index + 1) { 0f },
            )
        }
    }
    val maximum = filled.maxOrNull()?.takeIf { it > 0f } ?: return List(filled.size) { 0.08f }
    return filled.map { peak -> sqrt((peak / maximum).coerceIn(0f, 1f)).coerceAtLeast(0.08f) }
}

private fun MediaFormat.getLongOrDefault(key: String, defaultValue: Long): Long =
    if (containsKey(key)) getLong(key) else defaultValue

private fun MediaFormat.getIntegerOrDefault(key: String, defaultValue: Int): Int =
    if (containsKey(key)) getInteger(key) else defaultValue
