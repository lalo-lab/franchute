package com.franchute.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.franchute.app.AppViewModel
import com.franchute.app.PronDrill
import com.franchute.app.Mic
import com.franchute.app.Phase
import com.franchute.app.UiMessage
import com.franchute.app.models.ModelCatalog
import com.franchute.app.tutor.Curriculum

val Blue = Color(0xFF1F4E9E)
val Red = Color(0xFFD7263D)
val Green = Color(0xFF2E7D32)

@Composable
fun App(vm: AppViewModel) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Blue, secondary = Red)) {
        Surface(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            when (vm.phase) {
                Phase.SETUP -> SetupScreen(vm)
                Phase.DOWNLOADING, Phase.LOADING -> DownloadScreen(vm)
                Phase.ERROR -> ErrorScreen(vm)
                Phase.READY -> ChatScreen(vm)
            }
            if (vm.phase != Phase.READY) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) { ReportButton(vm, Color.Gray) }
        }
        UpdateDialogs(vm)
    }
}

// ─────────────────────────── Configuración ───────────────────────────

@Composable
fun SetupScreen(vm: AppViewModel) {
    var name by remember { mutableStateOf("") }
    var voice by remember { mutableStateOf("grave") }
    var smart by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Franchute", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Blue)
        Text("Tu profesor particular de francés. Funciona sin internet después de la primera descarga.")
        OutlinedTextField(name, { name = it }, label = { Text("¿Cómo te llamas?") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Elige la voz del profesor", fontWeight = FontWeight.Bold)
        ModelCatalog.voices.forEach { v ->
            Row(Modifier.fillMaxWidth().selectable(voice == v.id, onClick = { voice = v.id }).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(voice == v.id, { voice = v.id })
                Column { Text(v.name, fontWeight = FontWeight.SemiBold); Text(v.description, fontSize = 13.sp, color = Color.Gray) }
            }
        }
        Text("Cerebro del profesor", fontWeight = FontWeight.Bold)
        Row(Modifier.selectable(!smart, onClick = { smart = false }), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(!smart, { smart = false }); Text("Rápido (2,7 GB) — recomendado para empezar")
        }
        Row(Modifier.selectable(smart, onClick = { smart = true }), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(smart, { smart = true }); Text("Más listo (4,4 GB) — corrige mejor, responde más lento")
        }
        Text("La primera vez se bajan unos ${if (smart) "5,3" else "3,6"} GB. Usa Wi-Fi.", fontSize = 13.sp, color = Color.Gray)
        Button({ vm.finishSetup(name, voice, smart) }, enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Empezar", fontSize = 18.sp)
        }
    }
}

@Composable
fun DownloadScreen(vm: AppViewModel) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text(if (vm.phase == Phase.LOADING) "Despertando al profesor…" else "Preparando tu profesor", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(if (vm.phase == Phase.LOADING) "Cargando el cerebro en memoria (unos segundos)." else "Solo pasa la primera vez. No cierres la app.")
        Spacer(Modifier.height(20.dp))
        vm.progress.forEach { (title, p) ->
            Text(title, fontSize = 14.sp)
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
        if (vm.phase == Phase.LOADING) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
fun ErrorScreen(vm: AppViewModel) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Algo salió mal", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Red)
        Text(vm.error ?: "")
        Spacer(Modifier.height(16.dp))
        Button({ vm.retry() }) { Text("Reintentar") }
    }
}

// ─────────────────────────── Clase ───────────────────────────

@Composable
fun ChatScreen(vm: AppViewModel) {
    val sp = vm.speaker
    val speaking by (sp?.speaking ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsState()
    var menu by remember { mutableStateOf(false) }
    var showVoices by remember { mutableStateOf(false) }
    var showProgress by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        // Barra superior: lección y avance
        val p = vm.profile
        Row(Modifier.fillMaxWidth().background(Blue).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${p.unit.level} · ${p.unit.title}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                LinearProgressIndicator(progress = { p.unitMastery() }, color = Color.White, trackColor = Color.White.copy(alpha = 0.3f),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            ReportButton(vm)
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Menú", tint = Color.White) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Practicar vocabulario") }, { menu = false; vm.startPractice() })
                    DropdownMenuItem({ Text("Mi progreso") }, { menu = false; showProgress = true })
                    DropdownMenuItem({ Text("Cambiar voz") }, { menu = false; showVoices = true })
                    DropdownMenuItem({ Text("Buscar actualización") }, { menu = false; vm.checkUpdate(manual = true) })
                }
            }
        }

        // Avatar con imagen de lo que se explica
        Box(Modifier.fillMaxWidth().weight(0.42f)) {
            TeacherAvatar(sp, vm.listening, Modifier.fillMaxSize())
            vm.bigImage?.let { img ->
                Box(Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color.White).clickable { vm.clearImage() }.padding(10.dp)) {
                    Text(img, fontSize = 64.sp)
                }
            }
            if (speaking) {
                SmallFloatingActionButton({ vm.stopSpeaking() }, Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                    Icon(Icons.Default.Stop, "Callar")
                }
            }
        }

        when {
            vm.drill != null -> PronPanel(vm, Modifier.weight(0.58f))
            vm.practice != null -> PracticePanel(vm, Modifier.weight(0.58f))
            else -> ChatPanel(vm, Modifier.weight(0.58f))
        }
    }

    if (showVoices) VoiceDialog(vm) { showVoices = false }
    if (showProgress) ProgressDialog(vm) { showProgress = false }
}

@Composable
fun ChatPanel(vm: AppViewModel, modifier: Modifier) {
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    val lastText = vm.messages.lastOrNull()?.text
    LaunchedEffect(vm.messages.size, lastText) { if (vm.messages.isNotEmpty()) listState.animateScrollToItem(vm.messages.lastIndex) }
    Column(modifier) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp), state = listState) {
            items(vm.messages) { MessageBubble(it) }
            if (vm.thinking) item { Text("pensando…", color = Color.Gray, modifier = Modifier.padding(8.dp)) }
        }
        NoticeBar(vm)
        vm.pronOffer?.let { w ->
            Button({ vm.startDrill(w) }, Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                Text("🗣️ Practicar pronunciación: «$w»", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, placeholder = { Text("Escribe en español o francés") },
                modifier = Modifier.weight(1f), maxLines = 3)
            IconButton({ vm.send(input); input = "" }, enabled = input.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Enviar") }
            // Idioma en que vas a hablar: el oído solo intenta ese idioma
            val fr = vm.profile.micLang == "fr"
            FilledTonalButton({ vm.toggleMicLang() }, contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = if (fr) Color(0xFFDCE8FA) else Color(0xFFFFF3E0))) {
                Text(if (fr) "🇫🇷 FR" else "🇨🇴 ES", fontWeight = FontWeight.Bold)
            }
            MicButton(vm)
        }
    }
}

/**
 * Botón del micrófono con estados que no se confunden:
 * azul 🎤 = toca para hablar · ROJO con segundos = grabando, toca para terminar ·
 * gris con ruedita = entendiendo/preparando (espera).
 */
@Composable
fun MicButton(vm: AppViewModel, big: Boolean = false) {
    val level by vm.micLevel.collectAsState()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val state = vm.mic
    val base = if (big) 76.dp else 60.dp
    val size = base + (if (state == Mic.RECORDING) (level * 12).dp else 0.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(base + 14.dp), contentAlignment = Alignment.Center) {
            FloatingActionButton({
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                vm.micTap()
            }, Modifier.size(size), shape = CircleShape,
                containerColor = when (state) { Mic.RECORDING -> Red; Mic.IDLE -> Blue; else -> Color(0xFF9E9E9E) },
                contentColor = Color.White) {
                when (state) {
                    Mic.RECORDING -> Text("■ ${vm.recordSeconds}s", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Mic.IDLE -> Icon(Icons.Default.Mic, "Hablar", Modifier.size(if (big) 36.dp else 28.dp))
                    else -> CircularProgressIndicator(Modifier.size(26.dp), color = Color.White, strokeWidth = 3.dp)
                }
            }
        }
        Text(when (state) {
            Mic.IDLE -> "Toca para hablar"
            Mic.RECORDING -> "GRABANDO · toca para terminar"
            Mic.PROCESSING -> "Entendiendo…"
            Mic.PREPARING -> "Preparando…"
        }, fontSize = 11.sp, fontWeight = if (state == Mic.RECORDING) FontWeight.Bold else FontWeight.Normal,
            color = if (state == Mic.RECORDING) Red else Color.Gray)
    }
}

/** Aviso corto arriba del teclado (se cierra tocándolo). */
@Composable
fun NoticeBar(vm: AppViewModel) {
    val n = vm.notice ?: return
    LaunchedEffect(n) { kotlinx.coroutines.delay(6000); if (vm.notice == n) vm.notice = null }
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp))
        .background(Color(0xFF37474F)).clickable { vm.notice = null }.padding(10.dp)) {
        Text(n, color = Color.White, fontSize = 14.sp)
    }
}

/** Botón 🐞: arma el reporte (registro + por qué se cerró antes) y abre Compartir. */
@Composable
fun ReportButton(vm: AppViewModel, tint: Color = Color.White) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    IconButton({ vm.shareReport(ctx) }) { Text("🐞", fontSize = 20.sp, color = tint) }
}

@Composable
fun MessageBubble(m: UiMessage) {
    val mine = m.role == "user"
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        if (m.text.isNotBlank()) {
            Box(Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp))
                .background(if (mine) Color(0xFFDCE8FA) else Color(0xFFF1F1F1)).padding(10.dp)) {
                Text(styled(m.text), fontSize = 16.sp)
            }
        }
        m.corrections.forEach { c ->
            Card(Modifier.widthIn(max = 320.dp).padding(top = 4.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0))) {
                Text("✏️ $c", Modifier.padding(10.dp), fontSize = 15.sp)
            }
        }
        m.notes.forEach { n ->
            Card(Modifier.widthIn(max = 320.dp).padding(top = 4.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9))) {
                Text("📘 $n", Modifier.padding(10.dp), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
        }
        if (m.images.isNotEmpty()) Text(m.images.joinToString("  "), fontSize = 40.sp)
    }
}

/** Pinta el francés en azul y negrita. */
fun styled(raw: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    val re = Regex("<(fr|es)>(.*?)(</\\1>|$)", RegexOption.DOT_MATCHES_ALL)
    for (m in re.findAll(raw)) {
        append(raw.substring(i, m.range.first))
        if (m.groupValues[1] == "fr") withStyle(SpanStyle(color = Blue, fontWeight = FontWeight.Bold)) { append(m.groupValues[2]) }
        else append(m.groupValues[2])
        i = m.range.last + 1
    }
    if (i < raw.length) append(raw.substring(i))
}

// ─────────────────────────── Actualizaciones ───────────────────────────

@Composable
fun UpdateDialogs(vm: AppViewModel) {
    vm.update?.let { u ->
        val p = vm.updateProgress
        AlertDialog(
            onDismissRequest = { if (p == null) vm.dismissUpdate() },
            title = { Text("Versión nueva: ${u.version}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (u.notes.isNotBlank()) Text(u.notes, fontSize = 14.sp)
                    Text("Descarga: ${u.sizeMb} MB. Tu progreso y los modelos se conservan.", fontSize = 13.sp, color = Color.Gray)
                    if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { Button({ vm.installUpdate() }, enabled = p == null) { Text(if (p == null) "Actualizar" else "Bajando…") } },
            dismissButton = { if (p == null) TextButton({ vm.dismissUpdate() }) { Text("Después") } },
        )
    }
    vm.updateMsg?.let { m ->
        AlertDialog(onDismissRequest = { vm.updateMsg = null }, text = { Text(m) },
            confirmButton = { TextButton({ vm.updateMsg = null }) { Text("OK") } })
    }
}

// ─────────────────────────── Pronunciación ───────────────────────────

@Composable
fun PronPanel(vm: AppViewModel, modifier: Modifier) {
    val d = vm.drill ?: return
    Column(modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Pronunciación", color = Color.Gray)
        Text(d.target, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Blue, textAlign = TextAlign.Center)
        TextButton({ vm.drillHear() }) { Text("🔊 Escuchar al profe", fontSize = 16.sp) }
        // Los 3 intentos
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(PronDrill.PRON_TRIES) { i ->
                val a = d.attempts.getOrNull(i)
                val isBest = d.best == i
                Column(Modifier.clip(RoundedCornerShape(12.dp))
                    .background(if (isBest) Color(0xFFE8F5E9) else Color(0xFFF1F1F1)).padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Intento ${i + 1}", fontSize = 13.sp, color = Color.Gray)
                    Text(a?.let { "${it.score}" } ?: "–", fontSize = 26.sp, fontWeight = FontWeight.Bold,
                        color = when { a == null -> Color.Gray; a.score >= 80 -> Green; a.score >= 50 -> Color(0xFFF57C00); else -> Red })
                    if (isBest) Text("⭐ la mejor", fontSize = 12.sp, color = Green)
                }
            }
        }
        d.tip?.let { Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0))) { Text("💡 $it", Modifier.padding(12.dp), fontSize = 15.sp) } }
        NoticeBar(vm)
        if (!d.finished) {
            Text("Intento ${d.attempts.size + 1} de 3: toca el micrófono, di la frase y toca otra vez para terminar",
                color = Color.Gray, fontSize = 14.sp, textAlign = TextAlign.Center)
            MicButton(vm, big = true)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ vm.drillAgain() }) { Text("Otra vez") }
                Button({ vm.drillDone() }) { Text("Seguir la clase") }
            }
        }
        if (!d.finished) TextButton({ vm.drillDone() }) { Text("Salir", color = Color.Gray) }
    }
}

// ─────────────────────────── Práctica ───────────────────────────

@Composable
fun PracticePanel(vm: AppViewModel, modifier: Modifier) {
    val list = vm.practice ?: return
    val item = list[vm.practiceIndex]
    var typed by remember(vm.practiceIndex) { mutableStateOf("") }
    Column(modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Práctica ${vm.practiceIndex + 1} de ${list.size}", color = Color.Gray)
        Text("¿Cómo se dice…?", fontSize = 18.sp)
        Text(item.word.es, fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        val r = vm.practiceResult
        if (r == null) {
            Text("Toca el micrófono y dilo en francés, o escríbelo.", color = Color.Gray, fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(typed, { typed = it }, modifier = Modifier.weight(1f), singleLine = true)
                IconButton({ vm.checkPractice(typed) }, enabled = typed.isNotBlank()) { Icon(Icons.Default.Check, "Revisar") }
                MicButton(vm)
            }
        } else {
            Text(if (r.correct) "¡Correcto! ✅" else "Casi… 🔁", fontSize = 22.sp, color = if (r.correct) Green else Red, fontWeight = FontWeight.Bold)
            Text("Se dice:", color = Color.Gray)
            // Cada palabra en verde si la dijo bien, en rojo si no
            Text(buildAnnotatedString {
                r.wordMarks.forEach { (w, ok) -> withStyle(SpanStyle(color = if (ok) Green else Red, fontWeight = FontWeight.Bold)) { append("$w ") } }
            }, fontSize = 26.sp)
            Text("Entendí: «${r.heard}»", color = Color.Gray, fontSize = 14.sp)
            Button({ vm.nextPractice() }) { Text("Siguiente") }
        }
        TextButton({ vm.cancelPractice() }) { Text("Volver a la conversación") }
    }
}

// ─────────────────────────── Diálogos ───────────────────────────

@Composable
fun VoiceDialog(vm: AppViewModel, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClose) { Text("Cerrar") } },
        title = { Text("Voz del profesor") },
        text = {
            Column {
                ModelCatalog.voices.forEach { v ->
                    Row(Modifier.fillMaxWidth().selectable(vm.profile.voiceId == v.id, onClick = { vm.changeVoice(v.id); onClose() }).padding(6.dp)) {
                        RadioButton(vm.profile.voiceId == v.id, { vm.changeVoice(v.id); onClose() })
                        Column { Text(v.name, fontWeight = FontWeight.SemiBold); Text(v.description, fontSize = 13.sp, color = Color.Gray) }
                    }
                }
                Text("Una voz nueva se baja una sola vez (~130 MB).", fontSize = 12.sp, color = Color.Gray)
            }
        })
}

@Composable
fun ProgressDialog(vm: AppViewModel, onClose: () -> Unit) {
    val p = vm.profile
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClose) { Text("Cerrar") } },
        title = { Text("Progreso de ${p.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Clases: ${p.sessions} · Palabras practicadas: ${p.words.count { it.value.seen > 0 }}")
                Text("Francés que usa el profesor: ${(p.frenchRatio * 100).toInt()} %")
                Spacer(Modifier.height(8.dp))
                Curriculum.levels.forEach { lvl ->
                    val units = Curriculum.unitsOf(lvl)
                    val done = units.count { Curriculum.indexOf(it.id) < p.unitIndex }
                    Text("$lvl: $done de ${units.size} unidades", fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(progress = { done.toFloat() / units.size }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text("Meta: NCLC 7 (≈ B2) en el TEF/TCF Canada.", fontSize = 13.sp, color = Color.Gray)
            }
        })
}
