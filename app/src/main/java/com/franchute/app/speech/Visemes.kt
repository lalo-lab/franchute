package com.franchute.app.speech

import java.text.Normalizer

/**
 * Posiciones de boca. El orden coincide con las imágenes en assets/avatar/ (boca_0.jpg … boca_6.jpg).
 * 0 cerrada · 1 A (abierta) · 2 E · 3 I (sonrisa) · 4 O (redonda) · 5 U (labios adelante) · 6 F/V
 */
object Visemes {
    const val REST = 0; const val A = 1; const val E = 2; const val I = 3; const val O = 4; const val U = 5; const val F = 6
    const val COUNT = 7

    /** Secuencia aproximada de bocas para un texto (vocales y algunas consonantes visibles). */
    fun fromText(text: String, lang: String): IntArray {
        val t = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        val out = ArrayList<Int>()
        var i = 0
        while (i < t.length) {
            val c = t[i]; val nx = t.getOrNull(i + 1)
            when {
                lang == "fr" && c == 'o' && nx == 'u' -> { out += U; i++ }
                lang == "fr" && (c == 'a' || c == 'e') && nx == 'u' -> { out += O; i++ }
                lang == "fr" && c == 'o' && nx == 'i' -> { out += U; out += A; i++ }
                lang == "fr" && c == 'u' -> out += U          // la "u" francesa se hace con labios adelante
                c == 'a' -> out += A
                c == 'e' -> out += E
                c == 'i' || c == 'y' -> out += I
                c == 'o' -> out += O
                c == 'u' -> out += U
                c == 'm' || c == 'b' || c == 'p' -> out += REST
                c == 'f' || c == 'v' -> out += F
            }
            i++
        }
        return out.toIntArray()
    }

    /**
     * Reparte la secuencia de bocas sobre los cuadros de audio con voz.
     * [env]: volumen por cuadro (0..1). Devuelve una boca por cuadro.
     */
    fun track(env: FloatArray, seq: IntArray): IntArray {
        val voiced = env.indices.filter { env[it] > 0.12f }
        val out = IntArray(env.size) { REST }
        if (voiced.isEmpty() || seq.isEmpty()) {
            for (k in env.indices) out[k] = if (env[k] > 0.12f) (if (env[k] > 0.5f) A else E) else REST
            return out
        }
        voiced.forEachIndexed { n, frame ->
            val v = seq[(n.toLong() * seq.size / voiced.size).toInt().coerceIn(0, seq.lastIndex)]
            // Si suena bajito, la boca se abre menos
            out[frame] = if (env[frame] < 0.25f && (v == A || v == O)) E else v
        }
        return out
    }
}
