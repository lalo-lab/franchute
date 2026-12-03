package com.franchute.app.ui

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.franchute.app.speech.Visemes
import kotlinx.coroutines.delay
import kotlin.random.Random

/** Cuadros de la cara: [boca][0 = ojos abiertos, 1 = parpadeo]. Viven en assets/avatar/. */
class AvatarFrames(val frames: Array<Array<ImageBitmap>>) {
    companion object {
        fun load(ctx: Context): AvatarFrames? = runCatching {
            AvatarFrames(Array(Visemes.COUNT) { v ->
                Array(2) { b ->
                    ctx.assets.open("avatar/boca_${v}${if (b == 1) "_b" else ""}.jpg").use {
                        BitmapFactory.decodeStream(it).asImageBitmap()
                    }
                }
            })
        }.getOrNull()
    }
}

/**
 * Avatar fotorrealista: cambia entre fotos de la misma cara con distintas posiciones de boca
 * según lo que está diciendo, y parpadea cada pocos segundos.
 * Si no hay fotos en la app, usa el avatar dibujado.
 */
@Composable
fun PhotoAvatar(viseme: Int, mouth: Float, listening: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val frames = remember { AvatarFrames.load(ctx) }
    if (frames == null) { Avatar(mouth, listening, modifier); return }
    var blink by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2500L + Random.nextLong(3000))
            blink = true; delay(130); blink = false
        }
    }
    Box(modifier.background(Color(0xFF2B3A4A))) {
        Image(frames.frames[viseme.coerceIn(0, Visemes.COUNT - 1)][if (blink) 1 else 0], "Profesor",
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        if (listening) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(16.dp).clip(CircleShape).background(Color(0xFF4CAF50)))
    }
}
