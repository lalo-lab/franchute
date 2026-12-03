package com.franchute.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.franchute.app.llm.LlmEngine
import com.franchute.app.models.ModelCatalog
import com.franchute.app.models.ModelFile
import com.franchute.app.models.ModelStore
import com.franchute.app.speech.Listener
import com.franchute.app.speech.PhonemeModel
import com.franchute.app.speech.Pron
import com.franchute.app.speech.PronAttempt
import com.franchute.app.speech.Speaker
import com.franchute.app.tutor.ChatLine
import com.franchute.app.tutor.Curriculum
import com.franchute.app.tutor.LangGuess
import com.franchute.app.tutor.Profile
import com.franchute.app.tutor.ProfileStore
import com.franchute.app.tutor.TutorEvent
import com.franchute.app.tutor.TutorParser
import com.franchute.app.tutor.TutorPrompt
import com.franchute.app.tutor.Word
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer

enum class Phase { SETUP, DOWNLOADING, LOADING, READY, ERROR }

/** Un mensaje en pantalla. Las notas, correcciones e imágenes van pegadas al mensaje del tutor. */
class UiMessage(val role: String, text: String = "") {
    var text by mutableStateOf(text)
    val notes = mutableStateListOf<String>()
    val corrections = mutableStateListOf<String>()
    val images = mutableStateListOf<String>()
}

/** Estado del modo práctica (vocabulario con voz). */
data class PracticeItem(val word: Word)
data class PracticeResult(val expected: String, val heard: String, val correct: Boolean, val wordMarks: List<Pair<String, Boolean>>)

/** Ejercicio de pronunciación: 3 intentos de la misma palabra o frase. */
class PronDrill(val target: String) {
    val attempts = mutableStateListOf<PronAttempt>()
    var busy by mutableStateOf(false)
    var best by mutableStateOf(-1)
    var tip by mutableStateOf<String?>(null)
    var ref: List<String>? = null
    val finished get() = attempts.size >= PRON_TRIES
    companion object { const val PRON_TRIES = 3 }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ModelStore(app)
    private val profileStore = ProfileStore(File(app.filesDir, "perfil.json"))
    var profile by mutableStateOf(profileStore.load()); private set

    var phase by mutableStateOf(if (profile.name.isBlank()) Phase.SETUP else Phase.DOWNLOADING); private set
    var error by mutableStateOf<String?>(null); private set
    val progress = mutableStateMapOf<String, Float>()

    val messages = mutableStateListOf<UiMessage>()
    var thinking by mutableStateOf(false); private set
    var listening by mutableStateOf(false); private set
    var bigImage by mutableStateOf<String?>(null); private set

    private var llm: LlmEngine? = null
    private var listener: Listener? = null
    var speaker by mutableStateOf<Speaker?>(null); private set
    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> get() = listener?.level ?: _micLevel

    private var systemPrompt = ""
    private var genJob: Job? = null
    @Volatile private var cancelGen = false
    private val sessionStart = System.currentTimeMillis()

    // Actualizaciones (GitHub Releases)
    var update by mutableStateOf<UpdateInfo?>(null); private set
    var updateProgress by mutableStateOf<Float?>(null); private set
    var updateMsg by mutableStateOf<String?>(null)

    fun checkUpdate(manual: Boolean = false) {
        viewModelScope.launch {
            val u = Updater.check(getApplication())
            update = u
            if (manual && u == null) updateMsg = "Ya tienes la última versión (${Updater.currentVersion(getApplication())})."
        }
    }

    fun dismissUpdate() { update = null }

    fun installUpdate() {
        val u = update ?: return
        val ctx = getApplication<Application>()
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            // Primera vez: Android pide permitir "instalar apps de esta fuente"
            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:${ctx.packageName}")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            updateMsg = "Activa «Permitir de esta fuente», vuelve y toca Actualizar otra vez."
            return
        }
        updateProgress = 0f
        viewModelScope.launch {
            try {
                Updater.downloadAndInstall(ctx, u) { p -> viewModelScope.launch(Dispatchers.Main) { updateProgress = p } }
                update = null
            } catch (e: Exception) {
                updateMsg = "No se pudo bajar la actualización: ${e.message}"
            } finally { updateProgress = null }
        }
    }

    // Pronunciación
    /** Palabra que el profe acaba de presentar: se ofrece un botón para practicarla. */
    var pronOffer by mutableStateOf<String?>(null); private set
    var drill by mutableStateOf<PronDrill?>(null); private set
    private var phonemes: PhonemeModel? = null
    private var lastShortFr: String? = null

    // Práctica
    var practice by mutableStateOf<List<PracticeItem>?>(null); private set
    var practiceIndex by mutableStateOf(0); private set
    var practiceResult by mutableStateOf<PracticeResult?>(null); private set
    var practiceScore by mutableStateOf(0); private set

    val teacherName get() = ModelCatalog.voice(profile.voiceId).name

    init {
        if (phase != Phase.SETUP) prepare()
        checkUpdate()
    }

    // ───────────── Configuración inicial y descargas ─────────────

    fun neededFiles(p: Profile = profile): List<ModelFile> {
        return listOf(if (p.smartModel) ModelCatalog.llmSmart else ModelCatalog.llmFast,
            ModelCatalog.whisper, ModelCatalog.parakeet, ModelCatalog.vad, ModelCatalog.tts, ModelCatalog.phonemes, ModelCatalog.phonemeVocab)
    }

    fun finishSetup(name: String, voiceId: String, smart: Boolean) {
        updateProfile { it.name = name.trim(); it.voiceId = voiceId; it.smartModel = smart }
        prepare()
    }

    fun changeVoice(voiceId: String) {
        if (voiceId == profile.voiceId) return
        updateProfile { it.voiceId = voiceId }
        speaker?.speakerId = ModelCatalog.voice(voiceId).speaker
    }

    private fun prepare() {
        phase = Phase.DOWNLOADING
        viewModelScope.launch {
            try {
                // El cerebro que no está en uso se conserva (se puede volver a elegir sin bajarlo).
                withContext(Dispatchers.IO) { store.removeExcept(neededFiles() + ModelCatalog.llmFast + ModelCatalog.llmSmart) }
                for (f in neededFiles()) {
                    progress[f.title] = if (store.isReady(f)) 1f else 0f
                }
                for (f in neededFiles()) store.ensure(f) { progress[f.title] = it }
                phase = Phase.LOADING
                loadEngines()
                phase = Phase.READY
                startSession()
            } catch (e: Exception) {
                error = (e.message ?: e.toString()) + "\n\nRevisa la conexión a internet y vuelve a intentar."
                phase = Phase.ERROR
            }
        }
    }

    fun retry() { error = null; prepare() }

    private suspend fun loadEngines() = withContext(Dispatchers.Default) {
        val v = ModelCatalog.voice(profile.voiceId)
        if (speaker == null) {
            val s = Speaker(store.dir(ModelCatalog.tts), v.speaker)
            withContext(Dispatchers.Main) { speaker = s }
        }
        if (listener == null) {
            val w = ModelCatalog.whisper
            listener = Listener(
                encoder = store.find(w) { it.name.endsWith("encoder.int8.onnx") }!!.absolutePath,
                decoder = store.find(w) { it.name.endsWith("decoder.int8.onnx") }!!.absolutePath,
                tokens = store.find(w) { it.name.endsWith("tokens.txt") }!!.absolutePath,
                vadModel = store.path(ModelCatalog.vad).absolutePath,
                spanishDir = store.dir(ModelCatalog.parakeet),
            )
        }
        if (llm == null) {
            val m = if (profile.smartModel) ModelCatalog.llmSmart else ModelCatalog.llmFast
            llm = LlmEngine.load(store.path(m).absolutePath, nCtx = 4096)
        }
    }

    // ───────────── Conversación ─────────────

    private fun startSession() {
        systemPrompt = TutorPrompt.system(profile, teacherName)
        messages.clear()
        // Muestra lo último de la sesión anterior para dar continuidad
        profile.history.filter { !it.hidden }.takeLast(6).forEach { line ->
            messages.add(UiMessage(line.role, TutorParser.display(line.text)))
        }
        updateProfile { it.sessions++ }
        val first = profile.sessions <= 1
        val kickoff = if (first)
            "(Primera clase. En 2 frases: preséntate y enseña la palabra <fr>Bonjour</fr> con <pron>Bonjour</pron>. Dile que toque el botón para practicarla.)"
        else
            "(Nueva clase. Saluda a ${profile.name} con una frase corta acorde a su nivel y pregúntale qué hizo hoy.)"
        send(kickoff, hidden = true)
    }

    fun send(text: String, hidden: Boolean = false) {
        val t = text.trim()
        if (t.isEmpty() || llm == null) return
        speaker?.stopNow()
        cancelGen = true
        genJob?.cancel()
        if (!hidden) messages.add(UiMessage("user", t))
        profile.history.add(ChatLine("user", t, hidden))
        val reply = UiMessage("tutor")
        messages.add(reply)
        pronOffer = null; lastShortFr = null
        val defaultLang = if (profile.stage >= 2) "fr" else "es"
        val parser = TutorParser(defaultLang)
        val prompt = TutorPrompt.build(systemPrompt, TutorPrompt.fit(profile.history, 7000))
        cancelGen = false
        thinking = true
        genJob = viewModelScope.launch {
            val raw = StringBuilder()
            withContext(Dispatchers.Default) {
                llm!!.generate(prompt, maxTokens = 160, temperature = 0.6f) { chunk ->
                    raw.append(chunk)
                    val events = parser.feed(chunk)
                    val shown = TutorParser.display(raw.toString())
                    viewModelScope.launch(Dispatchers.Main) { thinking = false; reply.text = shown; handle(events, reply) }
                    !cancelGen && !raw.contains("<turn|>") && !raw.contains("<|turn>")
                }
            }
            val end = parser.finish()
            handle(end, reply)
            val clean = raw.toString().substringBefore("<turn|>").substringBefore("<|turn>").trim()
            reply.text = TutorParser.display(clean)
            thinking = false
            // Si el profe no marcó <pron>, se ofrece la última frase francesa corta que dijo
            if (pronOffer == null && drill == null) pronOffer = lastShortFr
            if (clean.isNotEmpty()) profile.history.add(ChatLine("tutor", clean))
            saveProfile()
        }
    }

    private fun handle(events: List<TutorEvent>, msg: UiMessage) {
        for (e in events) when (e) {
            is TutorEvent.Speak -> {
                val t = e.text.replace(Regex("</?(fr|es)>"), "")
                speaker?.say(e.lang, t)
                if (e.lang == "fr" && t.split(' ').count { it.isNotBlank() } in 1..6) lastShortFr = t.trim().trimEnd('?', '!').trim()
            }
            is TutorEvent.Pron -> if (drill == null) pronOffer = e.text
            is TutorEvent.Note -> msg.notes.add(e.text)
            is TutorEvent.Correction -> msg.corrections.add(e.text)
            is TutorEvent.Image -> { msg.images.add(e.emoji); bigImage = e.emoji }
            // Solo datos cortos en español; el modelo pequeño a veces guarda frases enteras del alumno
            is TutorEvent.Memory -> if (e.text.isNotBlank() && e.text.length <= 80 && LangGuess.guess(e.text) != "fr" &&
                profile.memories.none { it.equals(e.text, true) }) {
                profile.memories.add(e.text)
                if (profile.memories.size > 40) profile.memories.removeAt(0)
            }
        }
    }

    fun clearImage() { bigImage = null }

    fun toggleMicLang() = updateProfile { it.micLang = if (it.micLang == "fr") "es" else "fr" }

    fun stopSpeaking() { speaker?.stopNow(); cancelGen = true }

    /** Botón de micrófono: escucha, transcribe y envía. Si está escuchando, lo detiene. */
    fun micTap() {
        val l = listener ?: return
        if (listening) { l.stop(); return }
        if (drill != null) { drillListen(); return }
        stopSpeaking()
        listening = true
        viewModelScope.launch {
            // Nunca autodetección: Whisper confunde el francés de principiante con inglés o japonés
            val lang = if (practice != null) "fr" else profile.micLang
            val heard = try { l.listen(language = lang) } finally { listening = false }
            if (heard == null || heard.text.isBlank()) return@launch
            if (practice != null) checkPractice(heard.text) else send(heard.text)
        }
    }

    // ───────────── Pronunciación: 3 intentos ─────────────

    fun startDrill(target: String) {
        stopSpeaking()
        pronOffer = null
        val d = PronDrill(target)
        drill = d
        d.busy = true
        speaker?.say("es", "Escucha y repite tres veces.")
        speaker?.say("fr", target)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    if (phonemes == null) phonemes = PhonemeModel(store.path(ModelCatalog.phonemes), store.path(ModelCatalog.phonemeVocab))
                    d.ref = phonemes!!.phones(speaker!!.synth16k("fr", target))
                }
            } catch (e: Exception) {
                drill = null
                speaker?.say("es", "No pude preparar el ejercicio de pronunciación.")
            } finally { d.busy = false }
        }
    }

    fun drillHear() { drill?.let { speaker?.stopNow(); speaker?.say("fr", it.target) } }

    private fun drillListen() {
        val d = drill ?: return
        val l = listener ?: return
        if (d.busy || d.finished || d.ref == null) return
        stopSpeaking()
        listening = true
        viewModelScope.launch {
            val audio = try { l.record(maxSeconds = 8, endSilenceMs = 800) } finally { listening = false }
            if (audio == null) { speaker?.say("es", "No te escuché. Toca el micrófono y repite."); return@launch }
            d.busy = true
            val a = withContext(Dispatchers.Default) { Pron.compare(d.ref!!, phonemes!!.phones(audio)) }
            d.attempts.add(a)
            d.busy = false
            if (!d.finished) {
                speaker?.say("es", "${a.score} puntos. Otra vez.")
                return@launch
            }
            val best = d.attempts.indices.maxBy { d.attempts[it].score }
            d.best = best
            d.tip = if (d.attempts[best].score >= 85) null else Pron.tip(d.attempts[best])
            val names = listOf("primera", "segunda", "tercera")
            speaker?.say("es", "La ${names[best]} fue la mejor, con ${d.attempts[best].score} puntos.")
            d.tip?.let { speaker?.say("es", it) } ?: speaker?.say("es", "¡Muy bien pronunciado!")
            speaker?.say("es", "Escucha otra vez:")
            speaker?.say("fr", d.target)
        }
    }

    fun drillAgain() { drill?.let { startDrill(it.target) } }

    fun drillDone() {
        val d = drill ?: return
        drill = null
        stopSpeaking()
        if (d.best < 0) return
        val a = d.attempts[d.best]
        send("(El alumno practicó la pronunciación de «${d.target}» 3 veces; mejor intento ${a.score}/100." +
            (d.tip?.let { " Le cuesta: $it" } ?: "") +
            " No corrijas gramática por esto. Una frase corta de ánimo y sigue con la lección.)", hidden = true)
    }

    // ───────────── Práctica de vocabulario con voz ─────────────

    fun startPractice() {
        stopSpeaking()
        val u = profile.unit
        val pool = (profile.dueWords() + u.words.filter { (profile.words[it.fr]?.box ?: 0) < 2 })
            .distinctBy { it.fr }.shuffled().take(8)
            .ifEmpty { u.words.shuffled().take(6) }
        practice = pool.map { PracticeItem(it) }
        practiceIndex = 0; practiceScore = 0; practiceResult = null
        askCurrent()
    }

    private fun askCurrent() {
        val item = practice?.getOrNull(practiceIndex) ?: return
        bigImage = item.word.pic.ifBlank { null }
        speaker?.say("es", "¿Cómo se dice ${item.word.es} en francés?")
    }

    fun checkPractice(answer: String) {
        val item = practice?.getOrNull(practiceIndex) ?: return
        val expected = item.word.fr
        val exp = words(expected)
        val got = words(answer)
        val marks = exp.map { w -> w to got.any { similar(it, w) } }
        val ratio = marks.count { it.second }.toFloat() / marks.size.coerceAtLeast(1)
        val ok = ratio >= 0.75f
        profile.record(expected, ok)
        if (ok) practiceScore++
        practiceResult = PracticeResult(expected, answer, ok, marks)
        speaker?.say("es", if (ok) "¡Muy bien!" else "Casi. Escucha:")
        speaker?.say("fr", expected)
        saveProfile()
    }

    fun nextPractice() {
        practiceResult = null
        val list = practice ?: return
        if (practiceIndex + 1 < list.size) { practiceIndex++; askCurrent(); return }
        // Fin de la ronda
        val total = list.size
        val mastery = profile.unitMastery()
        practice = null; bigImage = null
        val summary = StringBuilder("(El alumno terminó una práctica de vocabulario: $practiceScore de $total correctas. ")
        if (mastery >= 0.8f && profile.unitIndex < Curriculum.units.lastIndex) {
            val done = profile.unit.title
            updateProfile { it.unitIndex++ }
            systemPrompt = TutorPrompt.system(profile, teacherName)
            summary.append("Dominó la unidad \"$done\". Felicítalo y presenta la nueva lección: ${profile.unit.title}.)")
        } else {
            summary.append("Dominio de la unidad: ${(mastery * 100).toInt()}%. Anímalo y sigue con la lección.)")
        }
        send(summary.toString(), hidden = true)
    }

    fun cancelPractice() { practice = null; practiceResult = null; bigImage = null; stopSpeaking() }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace('’', '\'')
    private fun words(s: String) = norm(s).split(Regex("[^a-z0-9']+")).flatMap { it.split('\'') }.filter { it.isNotBlank() && it != "…" }

    private fun similar(a: String, b: String): Boolean {
        if (a == b) return true
        val d = levenshtein(a, b)
        return d <= maxOf(1, b.length / 4)
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    // ───────────── Guardado ─────────────

    private fun updateProfile(change: (Profile) -> Unit) {
        val p = profile.copy(words = profile.words, memories = profile.memories, exams = profile.exams, history = profile.history)
        change(p)
        profile = p
        saveProfile()
    }

    fun saveProfile() {
        val mins = ((System.currentTimeMillis() - sessionStart) / 60_000).toInt()
        val p = profile
        viewModelScope.launch(Dispatchers.IO) { profileStore.save(p.copy(minutes = p.minutes + mins)) }
    }

    override fun onCleared() {
        cancelGen = true
        listener?.release(); speaker?.release(); llm?.close()
    }
}
