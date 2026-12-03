package com.franchute.app.tutor

/**
 * Adivina si un trozo de texto está en francés o en español.
 * Es el respaldo para cuando el modelo olvida poner <fr>…</fr>.
 */
object LangGuess {
    private val fr = setOf("je", "j", "tu", "il", "elle", "nous", "vous", "ils", "elles", "est", "et", "les", "des", "du",
        "une", "avec", "pour", "qui", "pas", "ne", "ce", "c", "mon", "ma", "mes", "au", "aux", "ai", "as", "avons", "suis",
        "bonjour", "merci", "oui", "très", "où", "ça", "qu", "d", "l", "m", "t", "s", "n", "sont", "êtes", "fait", "été",
        "aujourd", "hui", "comment", "quoi", "bien", "aussi", "mais", "dans", "sur", "chez", "votre", "ton", "ta", "tes", "leur")
    private val es = setOf("yo", "tú", "el", "los", "las", "del", "y", "con", "para", "por", "es", "está", "una", "mi",
        "me", "se", "sí", "muy", "pero", "como", "qué", "más", "dice", "decir", "significa", "hoy", "cómo", "estás",
        "bueno", "también", "ahora", "vamos", "palabra", "francés", "español", "eso", "esto", "cuando", "hay", "tu", "su")

    /** "fr", "es" o null si no está claro. */
    fun guess(text: String): String? {
        val t = text.lowercase()
        var f = 0; var s = 0
        if (Regex("[çèêëœùûî]").containsMatchIn(t)) f += 2
        if (Regex("[ñ¿¡íóú]").containsMatchIn(t)) s += 2
        for (w in t.split(Regex("[^\\p{L}]+"))) {
            if (w.isEmpty()) continue
            if (w in fr && w !in es) f++
            if (w in es && w !in fr) s++
        }
        return when {
            f >= s + 2 || (f > 0 && s == 0) -> "fr"
            s >= f + 2 || (s > 0 && f == 0) -> "es"
            else -> null
        }
    }

    /** Parte un texto sin etiquetas en trozos (citas aparte) y asigna idioma a cada uno. */
    fun split(text: String, default: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val re = Regex("[\"“«]([^\"”»]+)[\"”»]")
        var i = 0
        for (m in re.findAll(text)) {
            val before = text.substring(i, m.range.first)
            if (before.isNotBlank()) out += (guess(before) ?: default) to before
            val inner = m.groupValues[1]
            out += (guess(inner) ?: default) to inner
            i = m.range.last + 1
        }
        val rest = text.substring(i)
        if (rest.isNotBlank()) out += (guess(rest) ?: default) to rest
        return out
    }
}
