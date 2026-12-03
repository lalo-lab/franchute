package com.franchute.app.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

/**
 * Boca de la app: convierte texto a voz (español o francés) con Supertonic 3 y lo reproduce en orden.
 * La misma persona habla los dos idiomas. Mientras suena publica [mouth] (0..1) para el avatar.
 */
class Speaker(dir: File, speaker: Int) {
    private val tts = load(dir)
    /** Hablante de Supertonic (0..9); se puede cambiar en caliente. */
    @Volatile var speakerId: Int = speaker

    @Synchronized
    private fun gen(lang: String, text: String, spd: Float = speed) = tts.generateWithConfig(text, GenerationConfig(
        sid = speakerId, speed = spd, numSteps = 5, extra = mapOf("lang" to if (lang == "fr") "fr" else "es")))

    private val _mouth = MutableStateFlow(0f)
    val mouth: StateFlow<Float> = _mouth
    private val _viseme = MutableStateFlow(Visemes.REST)
    /** Posición de boca actual para el avatar fotorrealista. */
    val viseme: StateFlow<Int> = _viseme
    private val _playing = MutableStateFlow(false)
    /** true solo mientras suena audio (no mientras se sintetiza): para que el avatar hable a tiempo. */
    val playing: StateFlow<Boolean> = _playing
    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking

    /** Velocidad: 1.0 normal; más bajo = más lento (útil al principio). */
    @Volatile var speed: Float = 1.15f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var textQueue = Channel<Pair<String, String>>(Channel.UNLIMITED)
    private var audioQueue = Channel<Audio>(2)
    private var jobs = listOf<Job>()
    @Volatile private var pending = 0

    private class Audio(val samples: FloatArray, val rate: Int, val text: String, val lang: String)

    init { start() }

    private fun start() {
        textQueue = Channel(Channel.UNLIMITED)
        audioQueue = Channel(2)
        // Sintetiza la siguiente frase mientras suena la anterior.
        val synth = scope.launch {
            for ((lang, text) in textQueue) {
                val clean = text.trim()
                if (clean.isEmpty() || clean.none { it.isLetterOrDigit() }) { done(); continue }
                val a = gen(lang, clean)
                audioQueue.send(Audio(a.samples, a.sampleRate, clean, lang))
            }
        }
        val play = scope.launch(Dispatchers.IO) { for (a in audioQueue) { play(a); done() } }
        jobs = listOf(synth, play)
    }

    private fun done() {
        pending = (pending - 1).coerceAtLeast(0)
        if (pending == 0) _speaking.value = false
    }

    /** Pone una frase en la cola. lang = "es" o "fr". */
    fun say(lang: String, text: String) {
        pending++
        _speaking.value = true
        textQueue.trySend(lang to text)
    }

    /** Corta todo lo que está diciendo (p. ej. si la persona toca el micrófono). */
    fun stopNow() {
        jobs.forEach { it.cancel() }
        textQueue.close(); audioQueue.close()
        pending = 0; _speaking.value = false; _mouth.value = 0f; _viseme.value = Visemes.REST
        start()
    }

    /** Sintetiza sin reproducir (para comparar pronunciación o guardar). */
    fun synth(lang: String, text: String): FloatArray = gen(lang, text).samples

    /** La frase dicha por el profe, a 16 kHz y velocidad normal (referencia para la pronunciación). */
    fun synth16k(lang: String, text: String): FloatArray {
        val a = gen(lang, text, 1.0f)
        val ratio = a.sampleRate / 16000.0
        val n = (a.samples.size / ratio).toInt()
        return FloatArray(n) { i ->
            val p = i * ratio; val k = p.toInt(); val f = (p - k).toFloat()
            val x0 = a.samples[k]; val x1 = a.samples.getOrElse(k + 1) { x0 }
            x0 + (x1 - x0) * f
        }
    }

    private suspend fun play(a: Audio) {
        val pcm = ShortArray(a.samples.size) { (a.samples[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(a.rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        // Envolvente de volumen cada 30 ms → apertura de boca
        val hop = a.rate * 30 / 1000
        val env = FloatArray(a.samples.size / hop + 1) { i ->
            var s = 0f; val st = i * hop; val en = minOf(st + hop, a.samples.size)
            for (k in st until en) s += a.samples[k] * a.samples[k]
            if (en > st) (sqrt(s / (en - st)) * 5f).coerceIn(0f, 1f) else 0f
        }
        val mouths = Visemes.track(env, Visemes.fromText(a.text, a.lang))
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            _playing.value = true
            val endAt = System.currentTimeMillis() + pcm.size * 1000L / a.rate + 400
            while (System.currentTimeMillis() < endAt) {
                val pos = track.playbackHeadPosition
                if (pos >= pcm.size - hop / 2 || track.playState != AudioTrack.PLAYSTATE_PLAYING) break
                _mouth.value = env.getOrElse(pos / hop) { 0f }
                _viseme.value = mouths.getOrElse(pos / hop) { Visemes.REST }
                delay(30)
            }
        } finally {
            _playing.value = false
            _mouth.value = 0f
            _viseme.value = Visemes.REST
            track.stop(); track.release()
        }
    }

    fun release() { jobs.forEach { it.cancel() }; tts.release() }

    companion object {
        fun load(dir: File): OfflineTts {
            val base = dir.walkTopDown().first { it.isFile && it.name == "tts.json" }.parentFile!!
            val f = { n: String -> File(base, n).absolutePath }
            return OfflineTts(config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = f("duration_predictor.int8.onnx"),
                        textEncoder = f("text_encoder.int8.onnx"),
                        vectorEstimator = f("vector_estimator.int8.onnx"),
                        vocoder = f("vocoder.int8.onnx"),
                        ttsJson = f("tts.json"),
                        unicodeIndexer = f("unicode_indexer.bin"),
                        voiceStyle = f("voice.bin"),
                    ),
                    numThreads = 2,
                ),
                maxNumSentences = 1,
            ))
        }
    }
}
