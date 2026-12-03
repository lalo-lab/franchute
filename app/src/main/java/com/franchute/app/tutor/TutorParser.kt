package com.franchute.app.tutor

/** Lo que el tutor "hace" mientras habla. */
sealed interface TutorEvent {
    data class Speak(val lang: String, val text: String) : TutorEvent
    data class Note(val text: String) : TutorEvent
    data class Correction(val text: String) : TutorEvent
    data class Image(val emoji: String) : TutorEvent
    data class Memory(val text: String) : TutorEvent
    /** Palabra o frase francesa para practicar la pronunciación (3 intentos). */
    data class Pron(val text: String) : TutorEvent
}

/**
 * Lee la respuesta del modelo a medida que llega y la parte en eventos:
 * frases para decir en voz alta (en español o francés), notas, correcciones e imágenes.
 * Así la voz empieza con la primera frase sin esperar la respuesta completa.
 */
class TutorParser(private val defaultLang: String) {
    private val buf = StringBuilder()
    private var pos = 0

    private val blockTags = listOf("nota", "corr", "mem", "pron")

    fun feed(text: String): List<TutorEvent> { buf.append(text); return drain(final = false) }
    fun finish(): List<TutorEvent> = drain(final = true)

    private fun drain(final: Boolean): List<TutorEvent> {
        val out = ArrayList<TutorEvent>()
        while (pos < buf.length) {
            val rest = buf.substring(pos)
            // Pensamiento interno del modelo (si aparece): se descarta
            if (rest.startsWith("<|channel>")) {
                val end = rest.indexOf("<channel|>")
                if (end < 0) { if (final) pos = buf.length; break }
                pos += end + "<channel|>".length; continue
            }
            val blk = blockTags.firstOrNull { rest.startsWith("<$it>") }
            if (blk != null) {
                val close = "</$blk>"
                val end = rest.indexOf(close)
                if (end < 0) { if (final) { emitBlock(blk, rest.removePrefix("<$blk>"), out); pos = buf.length }; break }
                emitBlock(blk, rest.substring(blk.length + 2, end), out)
                pos += end + close.length; continue
            }
            if (rest.startsWith("[img:")) {
                val end = rest.indexOf(']')
                if (end < 0) { if (final) pos = buf.length; break }
                out.add(TutorEvent.Image(rest.substring(5, end).trim()))
                pos += end + 1; continue
            }
            val langTag = listOf("fr", "es").firstOrNull { rest.startsWith("<$it>") }
            if (langTag != null) {
                val close = "</$langTag>"
                val end = rest.indexOf(close)
                val inner = if (end < 0) rest.substring(4) else rest.substring(4, end)
                // Frases francesas largas: se van diciendo por oraciones
                val cut = if (end < 0) lastSentenceEnd(inner) else inner.length
                if (cut <= 0) { if (final) { speak(langTag, inner, out); pos = buf.length }; break }
                speak(langTag, inner.substring(0, cut), out)
                if (end >= 0 && cut == inner.length) pos += end + close.length
                else { buf.replace(pos, pos + 4 + cut, "<$langTag>") } // deja abierto el resto
                continue
            }
            // Texto suelto (idioma por defecto) hasta la próxima etiqueta o fin de oración
            val nextTag = Regex("<(fr|es|nota|corr|mem|pron)>|\\[img:|<\\|channel>").find(rest)?.range?.first ?: -1
            val segment = if (nextTag >= 0) rest.substring(0, nextTag) else rest
            if (nextTag == 0) break // etiqueta incompleta: esperar más texto
            val cut = if (nextTag >= 0) segment.length else lastSentenceEnd(segment)
            if (cut <= 0) {
                // Puede ser el inicio de una etiqueta partida ("<f"): esperamos
                if (final) { for ((lang, piece) in LangGuess.split(segment, defaultLang)) speak(lang, piece, out); pos = buf.length }
                break
            }
            // Sin etiqueta: se adivina el idioma (respaldo por si el modelo olvidó <fr>)
            for ((lang, piece) in LangGuess.split(segment.substring(0, cut), defaultLang)) speak(lang, piece, out)
            pos += cut
        }
        return out
    }

    private fun emitBlock(tag: String, inner: String, out: MutableList<TutorEvent>) {
        val clean = inner.replace(Regex("</?(fr|es)>"), "").trim()
        when (tag) {
            "nota" -> out.add(TutorEvent.Note(clean))
            "corr" -> out.add(TutorEvent.Correction(clean))
            "mem" -> out.add(TutorEvent.Memory(clean))
            "pron" -> if (clean.isNotEmpty()) out.add(TutorEvent.Pron(clean))
        }
    }

    private fun speak(lang: String, text: String, out: MutableList<TutorEvent>) {
        val t = text.replace("*", "").replace(Regex("\\s+"), " ").trim()
        if (t.any { it.isLetterOrDigit() }) out.add(TutorEvent.Speak(lang, t))
    }

    /** Posición justo después del último fin de oración (. ! ? : salto de línea), o 0. */
    private fun lastSentenceEnd(s: String): Int {
        var i = s.length - 1
        while (i >= 0) {
            val c = s[i]
            if (c == '\n' || ((c == '.' || c == '!' || c == '?' || c == ':') && i + 1 < s.length && s[i + 1].isWhitespace()))
                return i + 1
            i--
        }
        return 0
    }

    companion object {
        /** Texto para mostrar en pantalla, sin etiquetas internas. */
        fun display(raw: String): String = raw
            .replace(Regex("<\\|channel>.*?<channel\\|>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<mem>.*?</mem>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<nota>.*?</nota>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<corr>.*?</corr>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<pron>.*?</pron>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("\\[img:[^\\]]*]"), "")
            .replace("*", "")
            .trim()
    }
}
