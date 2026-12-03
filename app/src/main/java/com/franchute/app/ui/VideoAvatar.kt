package com.franchute.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.franchute.app.speech.Speaker
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Clips de video del profe (generados en el PC con Wan 2.2) guardados como JPG en assets/avatar/<clip>/.
 * "idle" = escuchando; "talk*" = hablando. Cada clip se reproduce de ida y vuelta para que el bucle no salte.
 */
class AvatarClips(val idle: List<String>, val talk: List<List<String>>) {
    companion object {
        fun load(ctx: Context): AvatarClips? = runCatching {
            val dirs = ctx.assets.list("avatar")!!.filter { ctx.assets.list("avatar/$it")!!.isNotEmpty() }
            fun frames(d: String) = ctx.assets.list("avatar/$d")!!.filter { it.endsWith(".jpg") }.sorted().map { "avatar/$d/$it" }
            val idle = frames("idle")
            val talk = dirs.filter { it.startsWith("talk") }.sorted().map(::frames).filter { it.size > 1 }
            if (idle.size > 1 && talk.isNotEmpty()) AvatarClips(idle, talk) else null
        }.getOrNull()
    }
}

/** Recorre un clip en bucle hacia adelante (los clips ya vienen con el final fundido con el inicio). */
private class PingPong(var frames: List<String>) {
    var i = 0
    fun next(): String { val f = frames[i]; i = (i + 1) % frames.size; return f }
    fun restart(f: List<String>) { frames = f; i = 0 }
}

/** Decodifica reutilizando 3 bitmaps por flujo (sin basura a 24 cuadros/s y sin pisar el que se dibuja). */
private class Decoder(private val ctx: Context) {
    private val pool = arrayOfNulls<Bitmap>(3); private var k = 0
    fun decode(path: String): ImageBitmap {
        val opts = BitmapFactory.Options().apply { inMutable = true; inBitmap = pool[k] }
        val b = runCatching { ctx.assets.open(path).use { BitmapFactory.decodeStream(it, null, opts) } }.getOrNull()
            ?: ctx.assets.open(path).use { BitmapFactory.decodeStream(it) }
        pool[k] = b; k = (k + 1) % pool.size
        return b!!.asImageBitmap()
    }
}

private class Frame(val idle: ImageBitmap?, val talk: ImageBitmap?, val talkAlpha: Float)

/**
 * Avatar en video: escucha en bucle y, mientras suena su voz, pasa (con fundido) a un clip hablando.
 * Si no hay clips, usa las fotos con bocas (y si tampoco, el dibujo).
 */
@Composable
fun TeacherAvatar(sp: Speaker?, listening: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val clips = remember { AvatarClips.load(ctx) }
    if (clips == null) {
        val mouth by (sp?.mouth ?: remember { MutableStateFlow(0f) }).collectAsState()
        val viseme by (sp?.viseme ?: remember { MutableStateFlow(0) }).collectAsState()
        PhotoAvatar(viseme, mouth, listening, modifier); return
    }
    val talking by (sp?.playing ?: remember { MutableStateFlow(false) }).collectAsState()
    val isTalking by rememberUpdatedState(talking)
    var frame by remember { mutableStateOf(Frame(null, null, 0f)) }
    LaunchedEffect(clips) {
        withContext(Dispatchers.Default) {
            val idleDec = Decoder(ctx); val talkDec = Decoder(ctx)
            val idle = PingPong(clips.idle); val talk = PingPong(clips.talk.random())
            var alpha = 0f
            val step = 1f / 6f   // fundido de ~250 ms
            var lastTalk = 0L
            while (isActive) {
                val t0 = System.nanoTime()
                if (isTalking) lastTalk = t0
                // Entre frase y frase hay pausas cortas: no volver a "escuchando" por menos de 0,7 s.
                val want = t0 - lastTalk < 700_000_000L && lastTalk != 0L
                if (want && alpha == 0f) talk.restart(clips.talk.random())   // cada intervención empieza un clip nuevo
                alpha = if (want) minOf(1f, alpha + step) else max(0f, alpha - step)
                val i = if (alpha < 1f) idleDec.decode(idle.next()) else null
                val t = if (alpha > 0f) talkDec.decode(talk.next()) else null
                frame = Frame(i, t, alpha)
                delay(max(1L, 1000L / 24 - (System.nanoTime() - t0) / 1_000_000))
            }
        }
    }
    Box(modifier.background(Color(0xFF2B3A4A))) {
        Canvas(Modifier.fillMaxSize()) {
            val f = frame
            fun draw(img: ImageBitmap, a: Float) {
                // Recorte tipo "crop" centrado arriba
                val s = max(size.width / img.width, size.height / img.height)
                val w = (img.width * s).roundToInt(); val h = (img.height * s).roundToInt()
                drawImage(img, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), 0),
                    dstSize = IntSize(w, h), alpha = a)
            }
            f.idle?.let { draw(it, 1f) }
            f.talk?.let { draw(it, f.talkAlpha) }
        }
        if (listening) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(16.dp).clip(CircleShape).background(Color(0xFF4CAF50)))
    }
}
