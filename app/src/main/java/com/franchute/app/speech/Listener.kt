package com.franchute.app.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

data class Heard(val text: String, val lang: String, val audio: FloatArray)

/**
 * Oído de la app: graba del micrófono, detecta cuándo dejó de hablar (VAD)
 * y transcribe con Whisper. Entiende español y francés.
 */
class Listener(encoder: String, decoder: String, tokens: String, vadModel: String, spanishDir: java.io.File? = null) {
    /** Parakeet para español (rápido). Si no está, se usa Whisper para todo. */
    private val spanish: OfflineRecognizer? = spanishDir?.let { d ->
        runCatching {
            val f = { suffix: String -> d.walkTopDown().first { it.isFile && it.name.endsWith(suffix) }.absolutePath }
            OfflineRecognizer(config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),  // igual que en la prueba de PC; NeMo toma lo suyo del modelo
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(encoder = f("encoder.int8.onnx"),
                        decoder = f("decoder.int8.onnx"), joiner = f("joiner.int8.onnx")),
                    tokens = f("tokens.txt"), numThreads = 4, modelType = "nemo_transducer",
                ),
            ))
        }.getOrNull()
    }
    private val baseConfig = OfflineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
        modelConfig = OfflineModelConfig(
            whisper = OfflineWhisperModelConfig(encoder = encoder, decoder = decoder, language = "", task = "transcribe"),
            tokens = tokens,
            numThreads = 4,
            modelType = "whisper",
        ),
    )
    private val recognizer = OfflineRecognizer(config = baseConfig)
    private var currentLang = ""
    private val vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = vadModel, threshold = 0.5f, minSilenceDuration = 1.0f,
                minSpeechDuration = 0.25f, windowSize = 512, maxSpeechDuration = 25f,
            ),
            sampleRate = SAMPLE_RATE, numThreads = 1,
        )
    )

    private val _level = MutableStateFlow(0f)
    /** Volumen del micrófono (0..1) para animar el botón. */
    val level: StateFlow<Float> = _level

    @Volatile private var stopRequested = false
    fun stop() { stopRequested = true }

    /**
     * Graba hasta que la persona se calla (o se pulsa parar) y devuelve lo que dijo.
     * [language]: "" detecta solo, "fr" o "es" lo fuerza (útil en ejercicios de pronunciación).
     */
    @SuppressLint("MissingPermission")
    suspend fun listen(language: String = "", maxSeconds: Int = 30): Heard? {
        val samples = record(maxSeconds) ?: return null
        return withContext(Dispatchers.Default) { transcribe(samples, language) }
    }

    /** Solo graba (sin transcribir) hasta que la persona se calla. Devuelve el audio sin el silencio de los bordes. */
    @SuppressLint("MissingPermission")
    suspend fun record(maxSeconds: Int = 30, endSilenceMs: Int = 1200): FloatArray? = withContext(Dispatchers.IO) {
        stopRequested = false
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 512 * 8),
        )
        val all = ArrayList<Float>(SAMPLE_RATE * 10)
        var speechStarted = false
        var silenceAfterSpeech = 0
        vad.reset()
        rec.startRecording()
        try {
            val buf = ShortArray(512)
            val maxSamples = SAMPLE_RATE * maxSeconds
            while (isActive && !stopRequested && all.size < maxSamples) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                val chunk = FloatArray(n) { buf[it] / 32768f }
                chunk.forEach { all.add(it) }
                var sum = 0f; for (x in chunk) sum += x * x
                _level.value = (sqrt(sum / n) * 8f).coerceIn(0f, 1f)
                vad.acceptWaveform(chunk)
                if (vad.isSpeechDetected()) { speechStarted = true; silenceAfterSpeech = 0 }
                else if (speechStarted) silenceAfterSpeech += n
                // 1.2 s de silencio después de hablar = terminó
                if (speechStarted && silenceAfterSpeech > SAMPLE_RATE * endSilenceMs / 1000) break
                // Si en 8 s no dijo nada, se cancela
                if (!speechStarted && all.size > SAMPLE_RATE * 8) break
            }
        } finally {
            rec.stop(); rec.release(); _level.value = 0f
        }
        if (!speechStarted && !stopRequested) return@withContext null
        val samples = all.toFloatArray()
        if (samples.size < SAMPLE_RATE / 3) return@withContext null
        trimSilence(samples)
    }

    @Synchronized
    fun transcribe(samples: FloatArray, language: String = ""): Heard {
        if (language == "es" && spanish != null) {
            val s = spanish.createStream()
            s.acceptWaveform(trimSilence(samples), SAMPLE_RATE)
            spanish.decode(s)
            val text = spanish.getResult(s).text.trim(); s.release()
            return Heard(dedupe(text), "es", samples)
        }
        if (language != currentLang) {
            recognizer.setConfig(baseConfig.copy(modelConfig = baseConfig.modelConfig.copy(
                whisper = baseConfig.modelConfig.whisper.copy(language = language))))
            currentLang = language
        }
        val stream = recognizer.createStream()
        stream.acceptWaveform(trimSilence(samples), SAMPLE_RATE)
        recognizer.decode(stream)
        val r = recognizer.getResult(stream)
        stream.release()
        val lang = r.lang.trim('<', '>', '|', ' ').ifEmpty { language }
        return Heard(dedupe(r.text.trim()), lang, samples)
    }

    /** Recorta silencio al principio y al final (Whisper alucina y repite con mucho silencio). */
    fun trimSilence(x: FloatArray): FloatArray {
        val hop = SAMPLE_RATE / 50
        fun loud(i: Int): Boolean { var s = 0f; for (k in i until minOf(i + hop, x.size)) s += x[k] * x[k]; return sqrt(s / hop) > 0.015f }
        var a = 0; while (a < x.size && !loud(a)) a += hop
        var b = x.size - hop; while (b > a && !loud(b)) b -= hop
        if (a >= b) return x
        val pad = SAMPLE_RATE * 3 / 10
        return x.copyOfRange(maxOf(0, a - pad), minOf(x.size, b + hop + pad))
    }

    companion object {
        const val SAMPLE_RATE = 16000

        /** Quita repeticiones típicas de Whisper: "Bonjour. Bonjour." → "Bonjour." */
        fun dedupe(text: String): String {
            val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
            fun key(w: String) = w.lowercase().filter { it.isLetterOrDigit() }
            // Si el texto es el mismo bloque repetido 2+ veces, deja uno
            for (n in 1..words.size / 2) {
                if (words.size % n != 0) continue
                val first = words.subList(0, n).map(::key)
                if (words.indices.all { key(words[it]) == first[it % n] }) return words.subList(0, n).joinToString(" ")
            }
            // Si la segunda mitad repite el final de la primera, la corta
            val k = words.map(::key)
            for (n in words.size / 2 downTo 2) {
                if (k.subList(words.size - n, words.size) == k.subList(words.size - 2 * n, words.size - n))
                    return words.subList(0, words.size - n).joinToString(" ")
            }
            return text
        }
    }

    fun release() { recognizer.release(); spanish?.release(); vad.release() }
}
