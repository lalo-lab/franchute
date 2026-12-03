package com.franchute.app.speech

import org.json.JSONObject
import java.io.File
import kotlin.math.sqrt

/**
 * Oído de fonemas: wav2vec2 (espeak-IPA, Meta, Apache-2.0). No transcribe palabras: dice QUÉ SONIDOS salieron.
 * Se compara con los sonidos del profe (la misma frase dicha por la voz de la app).
 */
class PhonemeModel(model: File, vocab: File) {
    private val handle: Long
    private val labels: Map<Int, String> = JSONObject(vocab.readText()).let { j ->
        j.keys().asSequence().associate { j.getInt(it) to it }
    }
    private val vocabSize = (labels.keys.maxOrNull() ?: 0) + 1

    init {
        System.loadLibrary("franchute_pron")
        handle = nativeLoad(model.absolutePath, 4)
        require(handle != 0L) { "No se pudo cargar el modelo de fonemas" }
    }

    /** Audio mono 16 kHz → lista de fonemas IPA. */
    @Synchronized
    fun phones(x: FloatArray): List<String> {
        if (x.size < 1600) return emptyList()
        var mean = 0.0; for (v in x) mean += v; mean /= x.size
        var varc = 0.0; for (v in x) varc += (v - mean) * (v - mean)
        val sd = sqrt(varc / x.size).toFloat() + 1e-7f
        val norm = FloatArray(x.size) { ((x[it] - mean) / sd).toFloat() }
        val logits = nativeRun(handle, norm) ?: return emptyList()
        val frames = logits.size / vocabSize
        val out = ArrayList<String>(); var prev = 0
        for (t in 0 until frames) {
            val o = t * vocabSize
            var best = 0; for (k in 1 until vocabSize) if (logits[o + k] > logits[o + best]) best = k
            if (best != prev && best != 0) labels[best]?.let { if (!it.startsWith("<")) out += it }
            prev = best
        }
        return out
    }

    fun release() { nativeFree(handle) }

    private companion object {
        @JvmStatic external fun nativeLoad(path: String, threads: Int): Long
        @JvmStatic external fun nativeRun(handle: Long, x: FloatArray): FloatArray?
        @JvmStatic external fun nativeFree(handle: Long)
    }
}

/** Resultado de un intento: puntaje 0..100 y errores (sonido esperado → sonido dicho). */
data class PronAttempt(val score: Int, val errors: List<Pron.Err>, val heard: List<String>)

object Pron {
    data class Err(val expected: String?, val got: String?)

    private fun base(p: String) = p.replace("ː", "").replace("ˑ", "")

    // Sonidos que suenan casi igual: medio error
    private val near = listOf(setOf("ʁ", "r", "ɾ", "χ", "ɣ"), setOf("e", "ɛ", "eː"), setOf("o", "ɔ"), setOf("ɑ̃", "ɔ̃"),
        setOf("a", "ɑ"), setOf("ə", "ø", "œ"), setOf("ʒ", "dʒ"), setOf("ʃ", "tʃ"), setOf("i", "ɪ"), setOf("u", "ʊ"))
    private fun cost(a: String, b: String): Float {
        val x = base(a); val y = base(b)
        return when { x == y -> 0f; near.any { x in it && y in it } -> 0.5f; else -> 1f }
    }

    fun compare(ref: List<String>, got: List<String>): PronAttempt {
        val n = ref.size; val m = got.size
        val d = Array(n + 1) { i -> FloatArray(m + 1) { j -> if (i == 0) j.toFloat() else if (j == 0) i.toFloat() else 0f } }
        for (i in 1..n) for (j in 1..m)
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost(ref[i - 1], got[j - 1]))
        val errs = ArrayList<Err>(); var i = n; var j = m
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + cost(ref[i - 1], got[j - 1])) {
                if (cost(ref[i - 1], got[j - 1]) > 0f) errs += Err(ref[i - 1], got[j - 1]); i--; j--
            } else if (i > 0 && d[i][j] == d[i - 1][j] + 1) { errs += Err(ref[i - 1], null); i-- }
            else { errs += Err(null, got[j - 1]); j-- }
        }
        val score = if (n == 0) 0 else ((1f - d[n][m] / n) * 100).toInt().coerceIn(0, 100)
        return PronAttempt(score, errs.reversed(), got)
    }

    /** Consejo en español para el error más importante (prioriza los sonidos típicos que fallan a un hispanohablante). */
    fun tip(a: PronAttempt): String? {
        val e = a.errors.firstOrNull { it.expected != null && base(it.expected) in tips }
            ?: a.errors.firstOrNull { it.expected == null && it.got != null && base(it.got) in finalLetters }
            ?: return a.errors.firstOrNull()?.let { "Escucha otra vez con atención y repite despacio." }
        if (e.expected == null) return "Sobra un sonido «${e.got}»: en francés casi nunca se pronuncian las consonantes del final."
        return tips[base(e.expected)]
    }

    private val finalLetters = setOf("s", "t", "p", "d", "x", "z")

    private val tips = mapOf(
        "ʒ" to "La «j» (o «ge») francesa no es la «j» española: es como una «sh» pero con voz, como un zumbido.",
        "dʒ" to "La «j» francesa no es la «j» española: es como una «sh» pero con voz, como un zumbido.",
        "ʃ" to "La «ch» francesa suena como cuando pides silencio: «shhh».",
        "ʁ" to "La «r» francesa sale de la garganta, como una «j» muy suave. No hagas vibrar la punta de la lengua.",
        "y" to "La «u» francesa: di «i» y, sin mover la lengua, pon los labios redondos como para silbar.",
        "u" to "«ou» se dice como la «u» española, con los labios bien redondos.",
        "ø" to "«eu»: di «e» pero con los labios redondos, como para decir «o».",
        "œ" to "«eu» abierta: di una «e» abierta con los labios redondeados.",
        "ə" to "La «e» sin acento es corta y relajada, casi como un suspiro; no es una «e» española.",
        "ɑ̃" to "«an/en» es una «a» por la nariz. No pronuncies la «n».",
        "ɔ̃" to "«on» es una «o» por la nariz. No pronuncies la «n».",
        "ɛ̃" to "«in/ain» es una «e» por la nariz. No pronuncies la «n».",
        "œ̃" to "«un» es una «e» redondeada por la nariz. No pronuncies la «n».",
        "ɛ" to "La «è/ai» es una «e» más abierta que la española, boca más abierta.",
        "e" to "La «é» es una «e» cerrada y tensa, como sonriendo.",
        "v" to "La «v» francesa sí suena distinta de la «b»: dientes de arriba sobre el labio de abajo.",
        "z" to "La «s» entre vocales suena como un zumbido de abeja: «zzz».",
        "o" to "La «au/eau» es una «o» cerrada, labios redondos.",
        "ɲ" to "«gn» suena como la «ñ».",
    )
}
