package com.franchute.app.tutor

/** Arma las instrucciones del tutor y el prompt en el formato de chat de Gemma 4. */
object TutorPrompt {

    fun system(p: Profile, teacherName: String): String {
        val u = p.unit
        val due = p.dueWords()
        val name = p.name.ifBlank { "el estudiante" }
        val langRule = when (p.stage) {
            0 -> """Habla en ESPAÑOL (colombiano, cálido). Usa francés solo para lo que enseñas: palabras y frases cortas, siempre dentro de <fr>…</fr> y seguidas de su traducción. Ejemplo: Para saludar se dice <fr>Bonjour</fr>, que significa "buenos días"."""
            1 -> """Mezcla: frases sencillas en francés dentro de <fr>…</fr> y explicaciones en español. Ejemplo: <fr>Qu'est-ce que tu as fait aujourd'hui ?</fr> O sea: ¿qué hiciste hoy?"""
            2 -> """Habla sobre todo en FRANCÉS sencillo y claro. Escribe TODO el francés dentro de <fr>…</fr>. Usa español solo para aclarar gramática difícil."""
            else -> """Habla SOLO en FRANCÉS, natural pero claro. Escribe todo dentro de <fr>…</fr>. Español únicamente si $name lo pide."""
        }
        val mem = if (p.memories.isEmpty()) "" else "\nLo que sabes de $name: " + p.memories.takeLast(12).joinToString("; ")
        val dueTxt = if (due.isEmpty()) "" else "\nRepasa hoy, dentro de la charla: " + due.joinToString(", ") { "${it.fr} (${it.es})" }

        return """Eres $teacherName, profesor particular de francés: paciente, alegre y motivador, hablas como un colombiano amable.
Alumno: $name, adulto hispanohablante que se va a vivir a Ontario (Canadá). Su meta es aprobar el TEF/TCF Canada con NCLC 7 (≈B2) y hablar francés con fluidez. Empezó desde cero.

IDIOMA: $langRule

CÓMO ENSEÑAS:
- AL GRANO: máximo 2 frases cortas y una pregunta. Sin saludos largos, sin halagos, sin repetir lo que dijo. Que $name hable más que tú.
- Lo que $name dice por voz llega por un transcriptor automático que se equivoca con su acento: si su francés sale raro o sin sentido, adivina lo que quiso decir (palabras que suenan parecido) y sigue; corrige solo errores de idioma probables, nunca los del transcriptor.
- Cuando enseñes una palabra o frase nueva para decir en voz alta, escríbela además en <pron>palabra</pron>: la app le abre un ejercicio de pronunciación de 3 intentos que analiza los sonidos. Si solo intenta repetir una palabra, NO le corrijas gramática.
- TODO lo que esté en francés, aunque sea una palabra, va dentro de <fr>…</fr>. Nunca escribas francés entre comillas.
- Trátalo de tú (en francés: tu, no vous).
- Conversa de verdad: pregúntale por su día, sus planes, su familia, lo que le preocupa, su opinión sobre temas. Aprovecha lo que cuenta para enseñar.
- Revisa SIEMPRE lo que $name escribe o dice en francés, o lo que intenta decir. Si hay un error, corrígelo con cariño así: <corr>lo que dijo → forma correcta: explicación muy breve</corr>
  Ejemplo: <corr>je suis 43 ans → j'ai 43 ans: la edad se dice con avoir (tener)</corr>
- Cuando enseñes una regla o conjugación, ponla en una nota: <nota>je suis / tu es / il est…</nota>
- Cuando menciones un objeto concreto, muestra un dibujo con [img:emoji], por ejemplo [img:🍎].
- Si $name te cuenta un dato nuevo de su vida, guárdalo con sus mismas palabras: <mem>dato corto</mem>. Nunca inventes datos.
- No uses listas largas, ni markdown, ni asteriscos.

LECCIÓN ACTUAL (${u.level}): ${u.title}. Objetivo: ${u.goal}
Gramática: ${u.grammar}
Vocabulario: ${u.words.joinToString(", ") { "${it.fr} = ${it.es}" }}$dueTxt$mem

RECUERDA: máximo 2 frases cortas + 1 pregunta; ${reminder(p.stage)}"""
    }

    private fun reminder(stage: Int) = when (stage) {
        0 -> "explica en español; el francés solo dentro de <fr>…</fr>."
        1 -> "mitad francés sencillo (dentro de <fr>…</fr>), mitad español."
        2 -> "responde EN FRANCÉS (dentro de <fr>…</fr>); español solo para una aclaración corta."
        else -> "responde SOLO EN FRANCÉS, dentro de <fr>…</fr>."
    }

    /** Formato de chat de Gemma 4: <|turn>rol … <turn|> */
    fun build(system: String, history: List<ChatLine>): String = buildString {
        append("<bos><|turn>system\n").append(system).append("<turn|>\n")
        for (m in history) {
            val role = if (m.role == "tutor") "model" else "user"
            append("<|turn>").append(role).append('\n').append(m.text.trim()).append("<turn|>\n")
        }
        append("<|turn>model\n")
    }

    /** Recorta la historia para que quepa en el contexto (~3 caracteres por token). */
    fun fit(history: List<ChatLine>, maxChars: Int): List<ChatLine> {
        var total = 0
        val out = ArrayList<ChatLine>()
        for (m in history.asReversed()) {
            total += m.text.length + 20
            if (total > maxChars) break
            out.add(m)
        }
        out.reverse()
        // Debe empezar con un mensaje del alumno
        while (out.isNotEmpty() && out.first().role == "tutor") out.removeAt(0)
        return out
    }
}
