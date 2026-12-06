package io.github.nanomuse.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.openminis.app.provider.voice.VoiceProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Free offline voice, on the phone, through Sherpa-ONNX
 * (`com.github.k2-fsa:sherpa-onnx:1.12.26`, the same engine VoxSherpa-TTS
 * uses). No account, no credits, no internet once the model is on the phone.
 *
 * Two engines, one loaded at a time:
 *
 * - Kokoro-82M (`loadKokoro`): studio-grade, 53 speakers, Hindi and
 *   English from one model. Needs model.onnx, tokens.txt and voices.bin
 *   plus the espeak-ng data dir. Speakers are Kokoro voice keys, see
 *   [KOKORO_VOICES]; the defaults are Adam (American English, male) and
 *   Omega (Hindi, male).
 * - Piper/VITS (`loadPiper`): fast and light, one voice per language
 *   (Amy for English, Pratham for Hindi). Needs the .onnx model and its
 *   .onnx.json config, which Sherpa-ONNX takes as the tokens file, plus
 *   the espeak-ng data dir.
 *
 * The native library is loaded once; the provider tries XNNPACK first and
 * falls back to plain CPU, the same fallback VoxSherpa-TTS uses. Loading a
 * different engine or language releases the current one first. Generation
 * is synchronous CPU work and runs on Dispatchers.IO through [synthesize].
 *
 * The result is a real WAV: 16-bit mono PCM at the engine sample rate
 * (Kokoro 24,000 Hz, Piper 22,050 Hz), wrapped with the same helper live
 * speech recognition uses. Never a fake or silent file.
 *
 * nanoMuse: free offline voice (Kokoro and Piper).
 */
object OfflineTtsEngine {

    init {
        runCatching { System.loadLibrary("sherpa-onnx-jni") }
    }

    /** Kokoro voice key to speaker id, English and Hindi voices only. */
    val KOKORO_VOICES: Map<String, Int> = mapOf(
        "af_alloy" to 0, "af_aoede" to 1, "af_bella" to 2, "af_heart" to 3,
        "af_jessica" to 4, "af_kore" to 5, "af_nicole" to 6, "af_nova" to 7,
        "af_river" to 8, "af_sarah" to 9, "af_sky" to 10,
        "am_adam" to 11, "am_echo" to 12, "am_eric" to 13, "am_fenrir" to 14,
        "am_liam" to 15, "am_michael" to 16, "am_onyx" to 17, "am_puck" to 18,
        "am_santa" to 19,
        "bf_alice" to 20, "bf_emma" to 21, "bf_isabella" to 22, "bf_lily" to 23,
        "bm_daniel" to 24, "bm_fable" to 25, "bm_george" to 26, "bm_lewis" to 27,
        "hf_alpha" to 31, "hf_beta" to 32, "hm_omega" to 33, "hm_psi" to 34,
    )

    const val DEFAULT_ENGLISH_SPEAKER = "am_adam"
    const val DEFAULT_HINDI_SPEAKER = "hm_omega"

    data class SynthResult(
        val wavBytes: ByteArray,
        val sampleRate: Int,
        val durationSeconds: Double,
    )

    private var tts: OfflineTts? = null
    private var activeKind: String = ""
    private var activeLanguage: String = ""
    private var activeSpeakerId: Int = 0
    private val nativeLock = Any()

    @Volatile
    private var generating = false

    private fun threadCount(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return when {
            cores >= 8 -> 4
            cores >= 6 -> 3
            cores >= 4 -> 2
            else -> 1
        }
    }

    private fun baseModelConfig(provider: String, kokoro: OfflineTtsKokoroModelConfig?, vits: OfflineTtsVitsModelConfig?): OfflineTtsModelConfig {
        return OfflineTtsModelConfig(
            kokoro = kokoro ?: OfflineTtsKokoroModelConfig(),
            vits = vits ?: OfflineTtsVitsModelConfig(),
            numThreads = threadCount(),
            provider = provider,
            debug = false,
        )
    }

    /**
     * Load the Kokoro model for [language] ("en" or "hi") and [speakerId].
     * Returns "Success", or an "Error: ..." string. The model files and the
     * espeak-ng data dir must already be on the phone.
     */
    fun loadKokoro(context: Context, language: String, speakerId: Int): String {
        if (tts != null && activeKind == "kokoro" && activeLanguage == language) {
            activeSpeakerId = speakerId
            return "Success"
        }
        val dir = OfflineTtsModels.kokoroDir(context)
        val model = File(dir, "model.onnx")
        val tokens = File(dir, "tokens.txt")
        val voices = File(dir, "voices.bin")
        if (!model.exists() || model.length() == 0L) return "Error: Kokoro model file is missing."
        if (!tokens.exists() || tokens.length() == 0L) return "Error: Kokoro tokens file is missing."
        if (!voices.exists() || voices.length() == 0L) return "Error: Kokoro voices file is missing."
        val espeak = OfflineTtsModels.ensureEspeakData(context)
            ?: return "Error: espeak-ng data could not be prepared."
        val lang = if (language == "hi") "hi" else "en-us"
        for (provider in arrayOf("xnnpack", "cpu")) {
            try {
                val kokoro = OfflineTtsKokoroModelConfig(
                    model = model.absolutePath,
                    tokens = tokens.absolutePath,
                    voices = voices.absolutePath,
                    dataDir = espeak.absolutePath,
                    lang = lang,
                )
                val modelConfig = baseModelConfig(provider, kokoro, null)
                val config = OfflineTtsConfig(
                    model = modelConfig,
                    maxNumSentences = 1,
                    silenceScale = 0.2f,
                )
                val candidate = OfflineTts(null, config)
                val test = candidate.generate("...", speakerId, 1.0f)
                if (test != null && test.samples.isNotEmpty()) {
                    destroyLocked()
                    tts = candidate
                    activeKind = "kokoro"
                    activeLanguage = language
                    activeSpeakerId = speakerId
                    return "Success"
                }
                runCatching { candidate.release() }
            } catch (_: Throwable) {
            }
        }
        return "Error: Kokoro model failed to load on every provider."
    }

    /**
     * Load the Piper model for [language] ("en" or "hi"). Returns "Success",
     * or an "Error: ..." string. The model files and the espeak-ng data dir
     * must already be on the phone.
     */
    fun loadPiper(context: Context, language: String): String {
        if (tts != null && activeKind == "piper" && activeLanguage == language) return "Success"
        val dir = OfflineTtsModels.piperDir(context, language)
        val files = dir.listFiles()?.filter { it.name.endsWith(".onnx") } ?: emptyList()
        val model = files.firstOrNull()
            ?: return "Error: Piper model file is missing."
        val configFile = File(dir, model.name + ".json")
        if (!configFile.exists() || configFile.length() == 0L) {
            return "Error: Piper model config file is missing."
        }
        val espeak = OfflineTtsModels.ensureEspeakData(context)
            ?: return "Error: espeak-ng data could not be prepared."
        for (provider in arrayOf("xnnpack", "cpu")) {
            try {
                val vits = OfflineTtsVitsModelConfig(
                    model = model.absolutePath,
                    tokens = configFile.absolutePath,
                    dataDir = espeak.absolutePath,
                    noiseScale = 0.35f,
                    noiseScaleW = 0.667f,
                    lengthScale = 1.0f,
                )
                val modelConfig = baseModelConfig(provider, null, vits)
                val config = OfflineTtsConfig(
                    model = modelConfig,
                    maxNumSentences = 5,
                )
                val candidate = OfflineTts(null, config)
                val test = candidate.generate("Hello", 0, 1.0f)
                if (test != null && test.samples.isNotEmpty()) {
                    destroyLocked()
                    tts = candidate
                    activeKind = "piper"
                    activeLanguage = language
                    activeSpeakerId = 0
                    return "Success"
                }
                runCatching { candidate.release() }
            } catch (_: Throwable) {
            }
        }
        return "Error: Piper model failed to load on every provider."
    }

    /** True when an engine is loaded and ready to synthesize. */
    fun isReady(): Boolean = tts != null

    /** Human label for the loaded engine, for tool results. */
    fun loadedLabel(): String = when (activeKind) {
        "kokoro" -> {
            val key = KOKORO_VOICES.entries.firstOrNull { it.value == activeSpeakerId }?.key
                ?: if (activeLanguage == "hi") DEFAULT_HINDI_SPEAKER else DEFAULT_ENGLISH_SPEAKER
            "Kokoro $key (${if (activeLanguage == "hi") "Hindi" else "English"})"
        }
        "piper" -> "Piper ${if (activeLanguage == "hi") "Pratham (Hindi)" else "Amy (English)"}"
        else -> "none"
    }

    /**
     * Synthesize [text] at [speed] with the loaded engine and return the
     * WAV bytes, sample rate and duration. Returns null when nothing is
     * loaded, the text is blank, generation is already running, or the
     * engine produced no samples. Runs on Dispatchers.IO.
     */
    suspend fun synthesize(text: String, speed: Float): SynthResult? =
        withContext(Dispatchers.IO) {
            val clean = text.trim()
            if (clean.isEmpty()) return@withContext null
            synchronized(this@OfflineTtsEngine) {
                if (tts == null || generating) return@withContext null
                generating = true
            }
            try {
                val audio: GeneratedAudio? = synchronized(nativeLock) {
                    runCatching { tts?.generate(clean, activeSpeakerId, speed) }.getOrNull()
                }
                val samples = audio?.samples
                val rate = runCatching { tts?.sampleRate() ?: 0 }.getOrNull() ?: 0
                if (samples == null || samples.isEmpty() || rate <= 0) return@withContext null
                val pcm = floatSamplesToPcm16(samples)
                val wav = VoiceProvider.wrapPcm16InWav(pcm, rate)
                SynthResult(
                    wavBytes = wav,
                    sampleRate = rate,
                    durationSeconds = samples.size.toDouble() / rate,
                )
            } catch (_: Exception) {
                null
            } finally {
                generating = false
            }
        }

    private fun floatSamplesToPcm16(samples: FloatArray): ByteArray {
        val pcm = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val clamped = samples[i].coerceIn(-1.0f, 1.0f)
            val value = (clamped * 32767.0f).toInt().toShort()
            pcm[i * 2] = (value.toInt() and 0xff).toByte()
            pcm[i * 2 + 1] = ((value.toInt() shr 8) and 0xff).toByte()
        }
        return pcm
    }

    private fun destroyLocked() {
        val old = tts
        tts = null
        activeKind = ""
        activeLanguage = ""
        activeSpeakerId = 0
        if (old != null) {
            Thread {
                synchronized(nativeLock) {
                    runCatching { old.release() }
                }
            }.start()
        }
    }

    /** Release the loaded engine, if any. Safe to call when nothing is loaded. */
    fun destroy() {
        destroyLocked()
    }
}
