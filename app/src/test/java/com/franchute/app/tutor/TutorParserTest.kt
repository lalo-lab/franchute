package com.franchute.app.tutor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorParserTest {

    /** Alimenta el texto de a pocos caracteres, como llega del modelo. */
    private fun run(text: String, lang: String = "es", step: Int = 3): List<TutorEvent> {
        val p = TutorParser(lang)
        val out = ArrayList<TutorEvent>()
        var i = 0
        while (i < text.length) { out += p.feed(text.substring(i, minOf(i + step, text.length))); i += step }
        out += p.finish()
        return out
    }

    @Test fun mezclaEspanolFrances() {
        val ev = run("¡Hola Juan! Para saludar se dice <fr>Bonjour</fr>, que significa buenos días. ¿Cómo estás?")
        val speak = ev.filterIsInstance<TutorEvent.Speak>()
        assertEquals("es", speak[0].lang); assertEquals("¡Hola Juan!", speak[0].text)
        assertTrue(speak.any { it.lang == "fr" && it.text == "Bonjour" })
        assertEquals("¿Cómo estás?", speak.last().text)
    }

    @Test fun etiquetasDeBloque() {
        val ev = run("Muy bien. <corr>je suis 43 ans → j'ai 43 ans: la edad va con avoir</corr> Mira: <nota>j'ai / tu as / il a</nota> Una manzana [img:🍎] se dice <fr>une pomme</fr>. <mem>tiene dos hijas</mem>")
        assertTrue(ev.any { it is TutorEvent.Correction && it.text.startsWith("je suis 43") })
        assertTrue(ev.any { it is TutorEvent.Note && it.text == "j'ai / tu as / il a" })
        assertTrue(ev.any { it is TutorEvent.Image && it.emoji == "🍎" })
        assertTrue(ev.any { it is TutorEvent.Memory && it.text == "tiene dos hijas" })
        assertTrue(ev.any { it is TutorEvent.Speak && it.lang == "fr" && it.text == "une pomme" })
        assertTrue(ev.none { it is TutorEvent.Speak && it.text.contains("<") })
    }

    @Test fun francesLargoPorOraciones() {
        val ev = run("<fr>Bonjour Juan ! Comment ça va aujourd'hui ? Qu'est-ce que tu as fait ?</fr>", lang = "fr")
        val fr = ev.filterIsInstance<TutorEvent.Speak>().filter { it.lang == "fr" }
        assertTrue("se dice por partes: $fr", fr.size >= 2)
        assertEquals("Bonjour Juan ! Comment ça va aujourd'hui ? Qu'est-ce que tu as fait ?", fr.joinToString(" ") { it.text })
    }

    @Test fun francesEntreComillasSinEtiqueta() {
        val ev = run("¿Y tu edad? Para decir tu edad, dices \"J'ai quarante-trois ans\". ¿Cómo te sientes hoy?")
        val sp = ev.filterIsInstance<TutorEvent.Speak>()
        assertTrue(sp.toString(), sp.any { it.lang == "fr" && it.text == "J'ai quarante-trois ans" })
        assertTrue(sp.toString(), sp.any { it.lang == "es" && it.text.startsWith("Para decir tu edad") })
    }

    @Test fun adivinaIdioma() {
        assertEquals("fr", LangGuess.guess("C'est un bon début."))
        assertEquals("fr", LangGuess.guess("Qu'est-ce que tu as mangé hier ?"))
        assertEquals("es", LangGuess.guess("¡Qué bien! Trabajar y llevar a los hijos es muy importante."))
    }

    @Test fun displayQuitaEtiquetasInternas() {
        val d = TutorParser.display("Hola <mem>x</mem>[img:🍎] <nota>n</nota>dice <fr>pomme</fr>")
        assertEquals("Hola  dice <fr>pomme</fr>", d)
    }
}
