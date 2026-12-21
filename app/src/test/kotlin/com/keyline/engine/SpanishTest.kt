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

    private val lm = LanguageModel().apply {
        asset("words.txt").reader().use(::loadBase)
        asset("bigrams.txt").reader().use(::loadBigrams)
        asset("ends.txt").reader().use(::loadEnds)
    }
    private val decoder = Decoder(lm, TouchModel())

    private fun taps(word: String): List<Tap> = LanguageModel.keyOf(word)!!.map { Tap.at(Layout.x(it.toInt())) }

    private fun best(word: String, prev: String? = null) = decoder.decode(taps(word), prev, 3, 2).best()?.word

    @Test
    fun typesSpanish() {
        assertEquals("hola", best("hola"))
        assertEquals("gracias", best("gracias"))
        // Accents and ñ are on their plain keys.
        assertEquals("también", best("tambien"))
        assertEquals("mañana", best("manana"))
        assertEquals("está", best("esta", "no"))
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
