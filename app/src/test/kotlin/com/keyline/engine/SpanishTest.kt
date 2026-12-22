package com.keyline.engine

import com.keyline.engine.Decoder.Tap
import java.io.File
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Spanish words, and the accents chosen by what follows a word. */
class SpanishTest {
    private fun asset(name: String): File =
        listOf("src/main/assets/es", "app/src/main/assets/es").map { File(it, name) }.first { it.exists() }

    private val lm = LanguageModel(Layout.SPANISH).apply {
        asset("words.txt").reader().use(::loadBase)
        asset("bigrams.txt").reader().use(::loadBigrams)
        asset("ends.txt").reader().use(::loadEnds)
    }
    private val decoder = Decoder(lm, TouchModel())

    private fun taps(word: String): List<Tap> =
        LanguageModel.keyOf(word, Layout.SPANISH)!!.map { Tap.at(Layout.SPANISH.x(it.toInt())) }

    private fun best(word: String, prev: String? = null) = decoder.decode(taps(word), prev, 3, 2).best()?.word

    @Test
    fun typesSpanish() {
        assertEquals("hola", best("hola"))
        assertEquals("gracias", best("gracias"))
        // Accents are on their plain keys; ñ has its own.
        assertEquals("también", best("tambien"))
        assertEquals("mañana", best("mañana"))
        assertEquals("está", best("esta", "no"))
    }

    @Test
    fun ñIsALetterOfItsOwn() {
        assertEquals(26, LanguageModel.letterOf('ñ', Layout.SPANISH))
        assertEquals("año", LanguageModel.plain("año", Layout.SPANISH))
        assertEquals(Layout.SPANISH.size - 1, Layout.SPANISH.rankOf(26)) // right of l: the far end
        assertTrue(!LanguageModel.keyOf("año", Layout.SPANISH).contentEquals(LanguageModel.keyOf("ano", Layout.SPANISH)))
        // Tapped on its own key, as the words that have it are.
        assertEquals("año", best("año"))
        assertEquals("pena", best("pena"))
    }

    @Test
    fun wordsThatDifferByÑLookAlike() {
        // Offered in the bar together, as accents are, however the decoder reads the taps.
        assertTrue(lm.lookalikes("una").toString(), "uña" in lm.lookalikes("una"))
        assertTrue("una" in lm.lookalikes("uña"))
        assertTrue("está" in lm.lookalikes("esta"))
        // But choosing accents by what follows never swaps them.
        assertEquals("una", lm.withAccentsFor("una", "con", null))
    }

    @Test
    fun nCanStandInForÑ() {
        // As typed on a keyboard without it.
        assertEquals("sueño", best("sueno"))
        decoder.plainPenalty = Double.NEGATIVE_INFINITY
        assertEquals("only its own key", "bueno", best("sueno"))
    }

    @Test
    fun leavesOutMisspelledAccents() {
        for (word in listOf("tambien", "aqui", "nó", "qúe")) assertTrue(word, !lm.knows(word))
        assertTrue(lm.knows("también") && lm.knows("aquí"))
    }

    @Test
    fun choosesAccentsByWhatFollows() {
        // A sentence ends with the pronoun, not the article.
        assertEquals("él", lm.withAccentsFor("el", "con", null))
        assertEquals("el", lm.withAccentsFor("el", "con", "coche"))
        assertEquals("él", lm.withAccentsFor("el", null, "es"))
        assertEquals("sí", lm.withAccentsFor("si", "que", null)) // "creo que sí."
        // Before "?", the word that asks.
        val asks = setOf("qué", "cómo")
        assertEquals("qué", lm.withAccentsFor("que", "por", null, asks))
        assertEquals("cómo", lm.withAccentsFor("como", null, "estás"))
    }

    @Test
    fun leavesWordsWithoutOtherAccentsAlone() {
        assertEquals("casa", lm.withAccentsFor("casa", "la", null))
        assertEquals("zorblax", lm.withAccentsFor("zorblax", null, null))
    }

    @Test
    fun choosesNothingWithoutEnds() {
        val english = LanguageModel().apply { loadBase(StringReader("cafe\t10\ncafé\t5\n")) }
        assertEquals("cafe", english.withAccentsFor("cafe", null, null))
    }
}
