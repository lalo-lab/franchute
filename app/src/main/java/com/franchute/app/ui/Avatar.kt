package com.franchute.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * Avatar provisional (etapa 1): un profesor dibujado, canoso, con barba y gafas,
 * que mueve la boca con el volumen de la voz y parpadea.
 * En la etapa 2 se reemplaza por la cara fotorrealista con posiciones de boca.
 */
@Composable
fun Avatar(mouth: Float, listening: Boolean, modifier: Modifier = Modifier) {
    val open by animateFloatAsState(mouth, tween(60), label = "boca")
    var blink by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2500L + Random.nextLong(2500))
            blink = 0.1f; delay(120); blink = 1f
        }
    }
    val skin = Color(0xFFC99A76)
    val hair = Color(0xFFD9D9D9)
    val beard = Color(0xFFBDBDBD)
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val cx = w / 2; val faceW = minOf(w * 0.55f, h * 0.62f); val faceH = faceW * 1.25f
        val top = h / 2 - faceH / 2
        // Fondo y hombros (camisa)
        drawRect(Color(0xFF20334F))
        drawOval(Color(0xFFF2F2EE), Offset(cx - faceW * 0.95f, top + faceH * 0.88f), Size(faceW * 1.9f, faceH * 0.9f))
        // Cuello
        drawRect(skin, Offset(cx - faceW * 0.18f, top + faceH * 0.75f), Size(faceW * 0.36f, faceH * 0.25f))
        // Orejas
        drawOval(skin, Offset(cx - faceW * 0.56f, top + faceH * 0.38f), Size(faceW * 0.16f, faceH * 0.2f))
        drawOval(skin, Offset(cx + faceW * 0.40f, top + faceH * 0.38f), Size(faceW * 0.16f, faceH * 0.2f))
        // Cara
        drawOval(skin, Offset(cx - faceW / 2, top), Size(faceW, faceH))
        // Pelo canoso (arriba y lados)
        drawArc(hair, 180f, 180f, true, Offset(cx - faceW * 0.52f, top - faceH * 0.06f), Size(faceW * 1.04f, faceH * 0.5f))
        // Barba
        val beardPath = Path().apply {
            moveTo(cx - faceW * 0.47f, top + faceH * 0.55f)
            quadraticTo(cx - faceW * 0.42f, top + faceH * 1.02f, cx, top + faceH * 1.04f)
            quadraticTo(cx + faceW * 0.42f, top + faceH * 1.02f, cx + faceW * 0.47f, top + faceH * 0.55f)
            quadraticTo(cx, top + faceH * 0.72f, cx - faceW * 0.47f, top + faceH * 0.55f)
            close()
        }
        drawPath(beardPath, beard)
        // Bigote
        drawOval(beard, Offset(cx - faceW * 0.2f, top + faceH * 0.66f), Size(faceW * 0.4f, faceH * 0.07f))
        // Boca (se abre con la voz)
        val mouthH = faceH * (0.02f + 0.09f * open)
        drawOval(Color(0xFF5A2020), Offset(cx - faceW * 0.12f, top + faceH * 0.74f), Size(faceW * 0.24f, mouthH))
        // Ojos
        val eyeY = top + faceH * 0.42f
        for (dx in listOf(-0.19f, 0.19f)) {
            val ex = cx + faceW * dx
            drawOval(Color.White, Offset(ex - faceW * 0.07f, eyeY - faceH * 0.03f * blink), Size(faceW * 0.14f, faceH * 0.06f * blink))
            if (blink > 0.5f) drawCircle(Color(0xFF3B2A1E), faceW * 0.03f, Offset(ex, eyeY))
            // Gafas
            drawRoundRect(Color(0xFF2B2B2B), Offset(ex - faceW * 0.12f, eyeY - faceH * 0.065f),
                Size(faceW * 0.24f, faceH * 0.13f), CornerRadius(faceW * 0.04f), style = Stroke(faceW * 0.018f))
        }
        drawLine(Color(0xFF2B2B2B), Offset(cx - faceW * 0.07f, eyeY - faceH * 0.02f), Offset(cx + faceW * 0.07f, eyeY - faceH * 0.02f), faceW * 0.018f)
        // Cejas
        drawLine(hair, Offset(cx - faceW * 0.29f, eyeY - faceH * 0.09f), Offset(cx - faceW * 0.1f, eyeY - faceH * 0.1f), faceW * 0.035f)
        drawLine(hair, Offset(cx + faceW * 0.1f, eyeY - faceH * 0.1f), Offset(cx + faceW * 0.29f, eyeY - faceH * 0.09f), faceW * 0.035f)
        // Nariz
        drawLine(Color(0xFFA87A58), Offset(cx, eyeY + faceH * 0.03f), Offset(cx - faceW * 0.03f, top + faceH * 0.6f), faceW * 0.02f)
        // Indicador de "te estoy escuchando"
        if (listening) drawCircle(Color(0xFF4CAF50), w * 0.03f, Offset(w * 0.92f, h * 0.1f))
    }
}
