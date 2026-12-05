package io.github.nanomuse.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes the audio track of a video or audio file to 16 kHz mono PCM16 and
 * measures the edit-relevant facts about it: peak and RMS level, clipping and
 * silent gaps. Pure Android framework (MediaExtractor + MediaCodec), no new
 * dependencies. The PCM this returns is what [AudioAnalyzeTool] hands to the
 * provider transcription layer, so one decode serves both metrics and text.
 *
 * nanoMuse: seeing engine, part 2 (video and audio analysis tools).
 */
internal object MediaDecode {

    /** 16 kHz mono PCM16 plus where it came from. */
    data class PcmAudio(
        val pcm: ByteArray,
        val sampleRate: Int = TARGET_SAMPLE_RATE,
        val durationSeconds: Double,
        val sourceSampleRate: Int,
        val sourceChannels: Int,
        /** True when decoding stopped at [maxSeconds] and later audio was skipped. */
        val truncated: Boolean,
    )

    /** Edit-relevant measurements computed from decoded PCM. */
    data class AudioMetrics(
        val durationSeconds: Double,
        val peakDbfs: Double,
        val rmsDbfs: Double,
        val clippedSamples: Int,
        val clippedPercent: Double,
        /** Gaps of near-silence, each as start and end seconds. */
        val silentGaps: List<Pair<Double, Double>>,
        val silentGapCount: Int,
    )

    const val TARGET_SAMPLE_RATE = 16_000

    /** Windows quieter than this count as silence when hunting gaps. */
    private const val SILENCE_DBFS = -45.0
    /** Only gaps at least this long are reported. */
    private const val MIN_GAP_SECONDS = 0.5
    /** Window used for the silence scan. */
    private const val WINDOW_SECONDS = 0.1
    /** A sample at or above this fraction of full scale counts as clipped. */
    private const val CLIP_FRACTION = 0.99

    /**
     * Decodes the first audio track of [file] to 16 kHz mono PCM16, stopping
     * after [maxSeconds] of audio. Returns null with [DecodeResult.error] set
     * when the file has no audio track or cannot be decoded.
     */
    data class DecodeResult(val audio: PcmAudio? = null, val error: String? = null)

    fun decodeAudioToPcm16Mono16k(file: File, maxSeconds: Int): DecodeResult {
        val extractor = MediaExtractor()
        try {
            runCatching { extractor.setDataSource(file.absolutePath) }.onFailure {
                return DecodeResult(error = "Cannot open audio file: ${it.message}")
            }
            var trackIndex = -1
            var mime: String? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val m = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) {
                    trackIndex = i
                    mime = m
                    break
                }
            }
            if (trackIndex < 0 || mime == null) {
                return DecodeResult(error = "No audio track in ${file.name}")
            }
            val format = extractor.getTrackFormat(trackIndex)
            val sourceRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                TARGET_SAMPLE_RATE
            }
            val sourceChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                1
            }
            extractor.selectTrack(trackIndex)

            val codec = runCatching { MediaCodec.createDecoderByType(mime) }.getOrNull()
                ?: return DecodeResult(error = "No decoder for audio format $mime")
            val raw = ByteArrayOutputStream()
            var outputRate = sourceRate
            var outputChannels = sourceChannels
            var truncated = false
            val maxRawBytes = (maxSeconds.toLong() * sourceRate * sourceChannels * 2)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                var inputEos = false
                var outputEos = false
                val info = MediaCodec.BufferInfo()
                var guard = 0
                while (!outputEos && guard++ < 100_000) {
                    if (!inputEos) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val inBuf = codec.getInputBuffer(inIndex) ?: continue
                            val read = extractor.readSampleData(inBuf, 0)
                            if (read < 0) {
                                codec.queueInputBuffer(
                                    inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputEos = true
                            } else {
                                codec.queueInputBuffer(
                                    inIndex, 0, read, extractor.sampleTime, 0,
                                )
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIndex >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIndex)
                            if (outBuf != null && info.size > 0) {
                                val bytes = ByteArray(info.size)
                                outBuf.position(info.offset)
                                outBuf.get(bytes)
                                if (raw.size() + bytes.size > maxRawBytes) {
                                    val room = maxRawBytes - raw.size()
                                    if (room > 0) raw.write(bytes, 0, room)
                                    truncated = true
                                    outputEos = true
                                } else {
                                    raw.write(bytes)
                                }
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                outputEos = true
                            }
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFormat = codec.outputFormat
                            if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                outputRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                outputChannels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (inputEos) outputEos = true
                        }
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            val rawBytes = raw.toByteArray()
            if (rawBytes.isEmpty()) {
                return DecodeResult(error = "No audio samples decoded from ${file.name}")
            }
            val pcm = resampleToMono16k(rawBytes, outputRate, outputChannels)
            val durationSeconds = pcm.size.toDouble() / (TARGET_SAMPLE_RATE * 2)
            return DecodeResult(
                audio = PcmAudio(
                    pcm = pcm,
                    durationSeconds = durationSeconds,
                    sourceSampleRate = outputRate,
                    sourceChannels = outputChannels,
                    truncated = truncated,
                ),
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Mixes interleaved PCM16 down to mono and linearly resamples to 16 kHz.
     * Linear interpolation is plenty for speech transcription and level
     * measurement, and it keeps this dependency free.
     */
    private fun resampleToMono16k(raw: ByteArray, sourceRate: Int, channels: Int): ByteArray {
        val safeChannels = channels.coerceAtLeast(1)
        val frameCount = raw.size / (2 * safeChannels)
        if (frameCount == 0) return ByteArray(0)
        val mono = ShortArray(frameCount)
        for (f in 0 until frameCount) {
            var sum = 0
            for (c in 0 until safeChannels) {
                val idx = (f * safeChannels + c) * 2
                val lo = raw[idx].toInt() and 0xFF
                val hi = raw[idx + 1].toInt()
                sum += (hi shl 8) or lo
            }
            mono[f] = (sum / safeChannels).toShort()
        }
        if (sourceRate == TARGET_SAMPLE_RATE) {
            val out = ByteArray(mono.size * 2)
            for (i in mono.indices) {
                out[i * 2] = (mono[i].toInt() and 0xFF).toByte()
                out[i * 2 + 1] = (mono[i].toInt() shr 8).toByte()
            }
            return out
        }
        val ratio = sourceRate.toDouble() / TARGET_SAMPLE_RATE
        val outFrames = (frameCount / ratio).roundToInt().coerceAtLeast(1)
        val out = ByteArray(outFrames * 2)
        for (i in 0 until outFrames) {
            val pos = i * ratio
            val base = pos.toInt().coerceAtMost(frameCount - 1)
            val frac = pos - base
            val next = min(base + 1, frameCount - 1)
            val sample = mono[base] + ((mono[next] - mono[base]) * frac).toInt()
            val clamped = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (clamped and 0xFF).toByte()
            out[i * 2 + 1] = (clamped shr 8).toByte()
        }
        return out
    }

    /** Peak and RMS level, clipping and silent gaps from 16 kHz mono PCM16. */
    fun computeMetrics(pcm: ByteArray, durationSeconds: Double): AudioMetrics {
        val samples = pcm.size / 2
        if (samples == 0) {
            return AudioMetrics(durationSeconds, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, 0, 0.0, emptyList(), 0)
        }
        var peak = 0
        var sumSquares = 0.0
        var clipped = 0
        val clipLevel = (Short.MAX_VALUE * CLIP_FRACTION).toInt()
        for (i in 0 until samples) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val s = (hi shl 8) or lo
            val a = abs(s)
            if (a > peak) peak = a
            if (a >= clipLevel) clipped++
            sumSquares += s.toDouble() * s.toDouble()
        }
        val peakDbfs = if (peak == 0) Double.NEGATIVE_INFINITY else 20.0 * log10(peak / 32768.0)
        val rms = kotlin.math.sqrt(sumSquares / samples) / 32768.0
        val rmsDbfs = if (rms <= 0.0) Double.NEGATIVE_INFINITY else 20.0 * log10(rms)

        val windowSamples = (TARGET_SAMPLE_RATE * WINDOW_SECONDS).toInt()
        val gaps = mutableListOf<Pair<Double, Double>>()
        var gapStart: Double? = null
        var w = 0
        while (w * windowSamples < samples) {
            val from = w * windowSamples
            val to = min(from + windowSamples, samples)
            var wSum = 0.0
            for (i in from until to) {
                val lo = pcm[i * 2].toInt() and 0xFF
                val hi = pcm[i * 2 + 1].toInt()
                val s = ((hi shl 8) or lo).toDouble()
                wSum += s * s
            }
            val wRms = kotlin.math.sqrt(wSum / (to - from)) / 32768.0
            val wDb = if (wRms <= 0.0) Double.NEGATIVE_INFINITY else 20.0 * log10(wRms)
            val silent = wDb < SILENCE_DBFS
            val windowStart = from.toDouble() / TARGET_SAMPLE_RATE
            if (silent && gapStart == null) {
                gapStart = windowStart
            } else if (!silent && gapStart != null) {
                val end = windowStart
                if (end - gapStart >= MIN_GAP_SECONDS) gaps.add(gapStart to end)
                gapStart = null
            }
            w++
        }
        if (gapStart != null) {
            val end = durationSeconds
            if (end - gapStart >= MIN_GAP_SECONDS) gaps.add(gapStart to end)
        }
        return AudioMetrics(
            durationSeconds = durationSeconds,
            peakDbfs = peakDbfs,
            rmsDbfs = rmsDbfs,
            clippedSamples = clipped,
            clippedPercent = clipped.toDouble() / samples * 100.0,
            silentGaps = gaps.take(20),
            silentGapCount = gaps.size,
        )
    }

    /** Formats a dBFS value for the tool reply, with silence spelled out. */
    fun formatDbfs(value: Double): String =
        if (value == Double.NEGATIVE_INFINITY) "silence" else "%.1f dBFS".format(value)
}
