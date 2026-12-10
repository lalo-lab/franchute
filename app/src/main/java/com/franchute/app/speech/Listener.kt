package com.franchute.app.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.franchute.app.AppLog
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
import java.io.File
import kotlin.math.sqrt

data class Heard(val text: String, val lang: String, val audio: FloatArray)

/** El micrófono no se pudo usar (permiso, otra app usándolo, error del sistema). */
class MicException(msg: String) : Exception(msg)

/** Rutas de Whisper (encoder, decoder, tokens). */
data class WhisperFiles(val encoder: String, val decoder: String, val tokens: String)

/**
 * Oído de la app: graba del micrófono, detecta cuándo dejó de hablar (VAD) y transcribe.
 * Español → Parakeet (rápido). Francés → Whisper (más preciso con acento).
 * Para no agotar la memoria del teléfono, solo uno de los dos está cargado a la vez.
 */
class Listener(private val whisper: WhisperFiles, private val parakeetDir: File?, vadModel: String) {
    private val vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = vadModel, threshold = 0.5f, minSilenceDuration = 1.0f,
                minSpeechDuration = 0.25f, windowSize = 512, maxSpeechDuration = 25f,
            ),
            sampleRate = SAMPLE_RATE, numThreads = 1,
        )
    )
    private var loaded: OfflineRecognizer? = null
    private var loadedKind = ""   // "es" (Parakeet) o "fr" (Whisper)

    private val _level = MutableStateFlow(0f)
    /** Volumen del micrófono (0..1) para animar el botón. */
    val level: StateFlow<Float> = _level

    @Volatile private var stopRequested = false
    /** Termina la grabación en curso (el audio grabado hasta ahora se usa). */
    fun stop() { stopRequested = true }

    suspend fun listen(language: String, maxSeconds: Int = 30): Heard? {
        val samples = record(maxSeconds) ?: return null
        return withContext(Dispatchers.Default) { transcribe(samples, language) }
    }

    /**
     * Solo graba (sin transcribir) hasta que la persona se calla, se toca parar o se cumple el tiempo.
     * Nunca se queda pegado: tiene tope de tiempo real y se rinde si el micrófono falla.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(maxSeconds: Int = 30, endSilenceMs: Int = 1200): FloatArray? = withContext(Dispatchers.IO) {
        stopRequested = false
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) throw MicException("El teléfono no permite grabar a 16 kHz (código $minBuf)")
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 512 * 8))
        } catch (e: Exception) { throw MicException("No se pudo abrir el micrófono: ${e.message}") }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); throw MicException("No se pudo abrir el micrófono (¿permiso de micrófono desactivado?)")
        }
        val all = ArrayList<Float>(SAMPLE_RATE * 10)
        var speechStarted = false
        var silenceAfterSpeech = 0
        var errors = 0
        var zeros = 0
        val t0 = System.currentTimeMillis()
        val deadline = t0 + maxSeconds * 1000L + 1000
        vad.reset()
        try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING)
                throw MicException("El micrófono no arrancó (¿otra app lo está usando?)")
            AppLog.i("mic", "Grabando (máx $maxSeconds s)")
            val buf = ShortArray(512)
            while (isActive && !stopRequested && System.currentTimeMillis() < deadline) {
                val n = rec.read(buf, 0, buf.size)
                if (n < 0) { if (++errors > 20) throw MicException("El micrófono dejó de responder (error $n)"); Thread.sleep(10); continue }
                if (n == 0) { if (++zeros > 300) throw MicException("El micrófono no entrega sonido"); Thread.sleep(5); continue }
                val chunk = FloatArray(n) { buf[it] / 32768f }
                for (x in chunk) all.add(x)
                var sum = 0f; for (x in chunk) sum += x * x
                _level.value = (sqrt(sum / n) * 8f).coerceIn(0f, 1f)
                vad.acceptWaveform(chunk)
                while (!vad.empty()) vad.pop()   // no acumular segmentos en memoria
                if (vad.isSpeechDetected()) { speechStarted = true; silenceAfterSpeech = 0 }
                else if (speechStarted) silenceAfterSpeech += n
                if (speechStarted && silenceAfterSpeech > SAMPLE_RATE * endSilenceMs / 1000) break
                if (!speechStarted && all.size > SAMPLE_RATE * 8) break   // 8 s sin hablar: se cancela
            }
        } finally {
            runCatching { rec.stop() }; rec.release(); _level.value = 0f
        }
        val secs = all.size / SAMPLE_RATE.toFloat()
        AppLog.i("mic", "Fin grabación: %.1f s, voz=%s, parado=%s, errores=%d".format(secs, speechStarted, stopRequested, errors))
        if (!speechStarted && !stopRequested) return@withContext null
        if (all.size < SAMPLE_RATE / 3) return@withContext null
        trimSilence(all.toFloatArray())
    }

    /** Carga el reconocedor del idioma pedido y suelta el otro (memoria). */
    private fun recognizerFor(lang: String): Pair<OfflineRecognizer, String> {
        val kind = if (lang == "es" && parakeetDir != null) "es" else "fr"
        loaded?.let { if (loadedKind == kind) return it to kind }
        loaded?.release(); loaded = null
        val t = System.currentTimeMillis()
        val r = if (kind == "es") parakeet(parakeetDir!!) else whisperRec(lang)
        loaded = r; loadedKind = kind
        AppLog.i("oido", "Cargado ${if (kind == "es") "Parakeet" else "Whisper"} en ${System.currentTimeMillis() - t} ms")
        return r to kind
    }

    /** Carga por adelantado el oído que se va a usar (para que la primera vez no tarde). */
    @Synchronized
    fun preload(lang: String) { runCatching { recognizerFor(lang) }.onFailure { AppLog.e("oido", "No se pudo precargar", it) } }

    private fun whisperRec(lang: String) = OfflineRecognizer(config = OfflineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
        modelConfig = OfflineModelConfig(
            whisper = OfflineWhisperModelConfig(encoder = whisper.encoder, decoder = whisper.decoder,
                language = if (lang == "es") "es" else "fr", task = "transcribe"),
            tokens = whisper.tokens, numThreads = 4, modelType = "whisper",
        ),
    ))

    private fun parakeet(d: File): OfflineRecognizer {
        val f = { suffix: String -> d.walkTopDown().first { it.isFile && it.name.endsWith(suffix) }.absolutePath }
        return OfflineRecognizer(config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(encoder = f("encoder.int8.onnx"),
                    decoder = f("decoder.int8.onnx"), joiner = f("joiner.int8.onnx")),
                tokens = f("tokens.txt"), numThreads = 4, modelType = "nemo_transducer",
            ),
        ))
    }

    @Synchronized
    fun transcribe(samples: FloatArray, language: String): Heard {
        val t = System.currentTimeMillis()
        val (rec, kind) = recognizerFor(language)
        val stream = rec.createStream()
        stream.acceptWaveform(trimSilence(samples), SAMPLE_RATE)
        rec.decode(stream)
        val text = dedupe(rec.getResult(stream).text.trim())
        stream.release()
        AppLog.i("oido", "Transcrito ($kind, %.1f s de audio) en %d ms: «%s»".format(
            samples.size / SAMPLE_RATE.toFloat(), System.currentTimeMillis() - t, text.take(120)))
        return Heard(text, language, samples)
    }

    /** Suelta el modelo de voz cargado (p. ej. antes del ejercicio de pronunciación). */
    @Synchronized
    fun unload() { loaded?.release(); loaded = null; loadedKind = "" }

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

    fun release() { unload(); vad.release() }

    companion object {
        const val SAMPLE_RATE = 16000

        /** Quita repeticiones típicas de Whisper: "Bonjour. Bonjour." → "Bonjour." */
        fun dedupe(text: String): String {
            val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
            fun key(w: String) = w.lowercase().filter { it.isLetterOrDigit() }
            for (n in 1..words.size / 2) {
                if (words.size % n != 0) continue
                val first = words.subList(0, n).map(::key)
                if (words.indices.all { key(words[it]) == first[it % n] }) return words.subList(0, n).joinToString(" ")
            }
            val k = words.map(::key)
            for (n in words.size / 2 downTo 2) {
                if (k.subList(words.size - n, words.size) == k.subList(words.size - 2 * n, words.size - n))
                    return words.subList(0, words.size - n).joinToString(" ")
            }
            return text
        }
    }
}
