package com.franchute.app.tutor

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Estado de una palabra en el repaso espaciado (cajas de Leitner). */
@Serializable
data class WordStat(var box: Int = 0, var seen: Int = 0, var right: Int = 0, var due: Long = 0)

@Serializable
data class ExamResult(val level: String, val date: Long, val score: Int, val passed: Boolean, val detail: String = "")

@Serializable
data class ChatLine(val role: String, val text: String, val hidden: Boolean = false)

@Serializable
data class Profile(
    var name: String = "",
    var voiceId: String = "grave",
    var smartModel: Boolean = false,
    /** Idioma en que el alumno va a hablar al micrófono: "es" o "fr". */
    var micLang: String = "es",
    var unitIndex: Int = 0,
    var words: MutableMap<String, WordStat> = mutableMapOf(),
    var memories: MutableList<String> = mutableListOf(),
    var exams: MutableList<ExamResult> = mutableListOf(),
    var sessions: Int = 0,
    var minutes: Int = 0,
    var history: MutableList<ChatLine> = mutableListOf(),
) {
    val unit get() = Curriculum.units[unitIndex.coerceIn(0, Curriculum.units.lastIndex)]

    /** Qué tanto francés usa el tutor (0 = todo en español, 1 = todo en francés). */
    val frenchRatio: Float get() {
        val progress = unitIndex.toFloat() / Curriculum.units.size
        return (0.05f + progress * 1.1f).coerceIn(0.05f, 1f)
    }

    /** 0: español con palabras en francés · 1: mitad · 2: casi todo francés · 3: solo francés */
    val stage: Int get() = when {
        frenchRatio < 0.25f -> 0
        frenchRatio < 0.5f -> 1
        frenchRatio < 0.85f -> 2
        else -> 3
    }

    fun stat(fr: String) = words.getOrPut(fr) { WordStat() }

    /** Registra un intento. Acertar sube de caja (se repasa más tarde); fallar vuelve a la caja 0. */
    fun record(fr: String, correct: Boolean, now: Long = System.currentTimeMillis()) {
        val s = stat(fr)
        s.seen++
        if (correct) { s.right++; s.box = (s.box + 1).coerceAtMost(5) } else s.box = 0
        val days = longArrayOf(0, 1, 3, 7, 16, 35)[s.box]
        s.due = now + days * 86_400_000L + (if (s.box == 0) 10 * 60_000L else 0)
    }

    /** Palabras para repasar hoy (de unidades ya vistas). */
    fun dueWords(now: Long = System.currentTimeMillis(), max: Int = 8): List<Word> =
        Curriculum.units.take(unitIndex + 1).flatMap { it.words }
            .filter { words[it.fr]?.let { s -> s.seen > 0 && s.due <= now } ?: false }
            .take(max)

    /** Porcentaje de dominio de la unidad actual (palabras en caja ≥ 2). */
    fun unitMastery(u: Unit = unit): Float =
        if (u.words.isEmpty()) 1f else u.words.count { (words[it.fr]?.box ?: 0) >= 2 }.toFloat() / u.words.size

    fun lastExam(level: String) = exams.lastOrNull { it.level == level }
}

class ProfileStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val backup = File(file.parentFile, file.name + ".respaldo")

    /**
     * Carga el progreso. Si el archivo está dañado prueba el respaldo; si tampoco sirve, guarda una copia
     * del archivo dañado (nunca se sobrescribe el progreso sin dejar copia).
     */
    fun load(): Profile {
        for (f in listOf(file, backup)) {
            if (!f.exists()) continue
            val p = runCatching { json.decodeFromString<Profile>(f.readText()) }.getOrNull()
            if (p != null) return p
            runCatching { f.copyTo(File(f.parentFile, f.name + ".danado-" + System.currentTimeMillis()), overwrite = false) }
        }
        return Profile()
    }

    /** Convierte el perfil a texto (llamar en el hilo principal: ahí se modifica el perfil). */
    fun encode(p: Profile): String {
        // Guardamos solo las últimas 60 líneas de chat
        if (p.history.size > 60) p.history = p.history.takeLast(60).toMutableList()
        return json.encodeToString(Profile.serializer(), p)
    }

    @Synchronized
    fun save(p: Profile) = write(encode(p), p.name.isNotBlank())

    /** Escribe de forma segura: archivo temporal + respaldo del anterior. */
    @Synchronized
    fun write(text: String, hasName: Boolean) {
        if (!hasName && file.exists()) return   // nunca pisar un progreso real con un perfil vacío
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (file.exists()) file.copyTo(backup, overwrite = true)
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
    }
}
