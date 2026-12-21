package com.keyline.ime

import com.keyline.ime.RunningKeyboard.Companion.SENTENCES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The suggestion bar's order while typing a misspelling: what was typed first,
 * then the boxed correction that space takes, each once.
 */
@RunWith(RobolectricTestRunner::class)
class SuggestionOrderTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val service get() = kb.service
    private val misspellings = listOf("keuboard", "leyboarf", "yesterdsu", "jrllo", "tjabk")

    private fun typed(word: String, full: Boolean): RunningKeyboard.Field {
        kb.forgetLearning()
        val field = kb.field(full = full)
        if (full) kb.keys(word) else kb.strip(word)
        return field
    }

    @Test
    fun typedFirstThenTheBoxedCorrection() {
        for (full in listOf(false, true)) {
            for (word in misspellings) {
                val what = "${if (full) "keys" else "strip"} $word"
                val field = typed(word, full)
                val bar = kb.bar()
                val best = bar[kb.boxed()]
                assertEquals(what, word, bar[0])
                assertEquals(what, 1, kb.boxed())
                assertEquals(what, bar.distinct(), bar)
                // The keys show the letters typed, the strip its best reading.
                assertEquals(what, if (full) word else best, field.toString())

                service.onSpace()
                assertEquals(what, "$best ", field.toString())
                service.onBackspace()
                if (full) {
                    assertEquals(what, word, field.toString())
                    assertEquals(what, 0, kb.boxed())
                    assertEquals(what, best, kb.bar()[1])
                } else {
                    assertEquals(what, best, field.toString())
                    assertEquals(what, 1, kb.boxed())
                    assertEquals(what, word, kb.bar()[0])
                }
            }
        }
    }

    @Test
    fun tapsAndPunctuationTakeTheirChoice() {
        for (full in listOf(false, true)) {
            for (word in misspellings) {
                val what = "${if (full) "keys" else "strip"} $word"
                var field = typed(word, full)
                val best = kb.bar()[kb.boxed()]
                service.onSuggestion(0)
                assertEquals(what, "$word ", field.toString())
                field = typed(word, full)
                service.onSuggestion(1)
                assertEquals(what, "$best ", field.toString())
                field = typed(word, full)
                service.onText(".")
                assertEquals(what, "$best. ", field.toString())
                field = typed(word, full)
                service.onEnter()
                assertTrue(what, field.toString().startsWith(best))
            }
        }
    }

    @Test
    fun aWordIsBoxedOnce() {
        for (full in listOf(false, true)) {
            for (word in listOf("weather", "hello", "github", "i", "pizza")) {
                typed(word, full)
                val bar = kb.bar()
                assertTrue("$word: $bar", bar[kb.boxed()].equals(word, ignoreCase = true))
                assertEquals(word, bar.distinct(), bar)
            }
        }
    }

    @Test
    fun tapsBetweenLetters() {
        val field = typed("sxwgnxr", full = false)
        assertEquals(listOf("sxwgnxr", "weather"), kb.bar().take(2))
        assertEquals("weather", field.toString())
    }

    @Test
    fun emojiComesAfterTheBoxedWordAndTypesIt() {
        Engine::class.java.getDeclaredField("emojiKeywords").apply { isAccessible = true }.set(kb.engine, mapOf("pizza" to arrayOf("\uD83C\uDF55")))
        val field = typed("puzza", full = false)
        val at = kb.bar().indexOfFirst { it.any { c -> c.code > 0x2000 } }
        assertEquals("${kb.bar()}", 2, at)
        val word = kb.bar()[kb.boxed()]
        service.onSuggestion(at)
        assertTrue(field.toString().startsWith("$word "))
    }

    @Test
    fun theFirstLettersOfAWord() {
        kb.forgetLearning()
        val field = kb.field(full = false)
        for (c in "keyb") {
            kb.strip(c.toString())
            assertEquals(kb.bar().distinct(), kb.bar())
            assertEquals(kb.bar()[kb.boxed()], field.toString())
        }
    }

    @Test
    fun bothCapitalizedAtASentenceStart() {
        kb.forgetLearning()
        val field = kb.field(SENTENCES, full = false)
        kb.strip("keuboard")
        assertEquals("Keuboard", kb.bar()[0])
        assertEquals("Keyboard", field.toString())
    }

    @Test
    fun holdingAChoiceAsksToForgetThatOne() {
        typed("keuboard", full = false)
        service.onSuggestionLongPress(1)
        assertTrue(kb.bar()[0], "keyboard" in kb.bar()[0])
    }
}
