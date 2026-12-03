package com.franchute.app

import com.franchute.app.speech.Listener
import com.franchute.app.speech.Pron
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PronTest {
    @Test fun dedupeRepeticiones() {
        assertEquals("Je suis Carlos.", Listener.dedupe("Je suis Carlos. Je suis Carlos."))
        assertEquals("Hoy trabajé mucho", Listener.dedupe("Hoy trabajé mucho hoy trabajé mucho"))
        assertEquals("Bonjour, ça va?", Listener.dedupe("Bonjour, ça va?"))
    }

    @Test fun puntajeYConsejo() {
        val ref = listOf("b", "ɑ̃", "ʒ", "u", "ʁ")
        assertEquals(100, Pron.compare(ref, ref).score)
        val bad = Pron.compare(ref, listOf("b", "ɔ", "n", "x", "oː", "r"))
        assertTrue(bad.score < 40)
        val tip = Pron.tip(bad)!!
        assertTrue(tip, tip.contains("nariz") || tip.contains("«j»") || tip.contains("garganta"))
        // r vibrada en vez de r francesa: medio error, no cero
        assertTrue(Pron.compare(ref, listOf("b", "ɑ̃", "ʒ", "u", "r")).score in 80..95)
    }
}
