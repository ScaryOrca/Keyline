package com.keyline.ime

import android.text.Selection
import com.keyline.ime.RunningKeyboard.Companion.PASSWORD
import com.keyline.ime.RunningKeyboard.Companion.SENTENCES
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

/**
 * Shift, caps lock and backspace around them, typed key by key: ^ shift, ^^
 * caps lock, < backspace, _ space (see [RunningKeyboard.type]).
 */
@RunWith(RobolectricTestRunner::class)
class ShiftKeysTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private fun assertTypes(keys: String, want: String, type: Int = TEXT, full: Boolean = true) {
        val field = kb.field(type, full)
        kb.type(keys)
        assertEquals("${if (full) "keys" else "strip"} $keys", want, field.toString())
    }

    @Test
    fun onTheKeys() {
        val table = listOf(
            "he^llo_" to "heLlo ", "he^llo" to "heLlo", "^mc^donald" to "McDonald", "^mc^donald_" to "McDonald ",
            "^mc^donald_<" to "McDonald", "^mc^donald_<s_" to "McDonalds ", "i^phone_" to "iPhone ",
            "he^^llo" to "heLLO", "he^^ll^o_" to "heLLo ", "^^he^llo_" to "HEllo ", "^^hello_" to "HELLO ",
            "^^hello_world" to "HELLO WORLD", "^hello_" to "Hello ", "hello_" to "hello ", "he^^^llo_" to "hello ",
            "he^^l^lo" to "heLlo", "^o^k_" to "OK ", "^n^a^s^a_" to "NASA ", "^mc^d<^s" to "McS", "^mc^d<s" to "Mcs",
            "^mc^d<<<" to "", "^h<h" to "H", "he^_w" to "he w", "hel^<<lp" to "hLp", "teh_" to "the ",
            "t^eh_" to "tEh ", "github_" to "GitHub ", "^git^hub_" to "GitHub ",
        )
        for ((keys, want) in table) assertTypes(keys, want)
    }

    @Test
    fun atASentenceStart() {
        assertTypes("^hello_", "hello ", SENTENCES)
        assertTypes("hello_", "Hello ", SENTENCES)
        assertTypes("hel^lo", "HelLo", SENTENCES)
    }

    @Test
    fun inAPassword() = assertTypes("hel^lo", "helLo", PASSWORD)

    @Test
    fun onTheStripShiftChangesTheWholeWord() {
        assertTypes("hello^", "Hello", full = false)
        assertTypes("hello^^", "HELLO", full = false)
        assertTypes("hello^^^", "hello", full = false)
        assertTypes("^hello_", "Hello ", full = false)
    }

    @Test
    fun switchingBetweenStripAndKeysMidWord() {
        var field = kb.field(full = false)
        kb.type("hel")
        val was = field.toString()
        kb.view.setBase(Base.FULL)
        kb.type("^l")
        assertEquals(was + "L", field.toString())

        field = kb.field()
        kb.type("hel")
        kb.view.setBase(Base.STRIP)
        kb.type("^")
        kb.view.setBase(Base.FULL)
        kb.type("lo")
        assertEquals("Hello", field.toString())
    }

    /** The cursor put back at the end of [word], with or without the keyboard having typed it. */
    private fun resume(word: String, typedHere: Boolean): RunningKeyboard.Field {
        if (!typedHere) {
            (KeylineService::class.java.getDeclaredField("tapHistory").apply { isAccessible = true }.get(kb.service) as MutableMap<*, *>).clear()
        }
        val field = kb.field()
        if (typedHere) {
            kb.type(word.filter { it.isLetter() }.map { if (it.isUpperCase()) "^" + it.lowercase() else "$it" }.joinToString("") + "_")
            field.text.clear()
        }
        field.text.append(word)
        Selection.setSelection(field.text, word.length)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        kb.service.onUpdateSelection(0, 0, word.length, word.length, -1, -1)
        return field
    }

    @Test
    fun aWordTheCursorIsPutBackOnKeepsItsCapitals() {
        val table = listOf(
            Triple("GitHub", "_", "GitHub "), Triple("GitHub", "s", "GitHubs"), Triple("NASA", "s", "NASAs"),
            Triple("NASA", "^s", "NASAS"), Triple("hello", "^w", "helloW"), Triple("Hello", "_", "Hello "),
            Triple("McD", "o", "McDo"), Triple("McD", "<", "Mc"), Triple("Hello", "<", "Hell"),
            Triple("zzGq", "a", "zzGqa"), Triple("xqzt", "a", "xqzta"), Triple("don't", "s", "don'ts"),
            Triple("don't", "<", "don'"), Triple("don't", "<<", "don"), Triple("don't", "<<<", "do"),
            Triple("dogs'", "<", "dogs"), Triple("dogs'", "<<", "dog"), Triple("don't", "_", "don't "),
            Triple("run", "s_", "runs "), Triple("McD", "<^g", "McG"), Triple("I", "s", "Is"),
        )
        for ((word, keys, want) in table) {
            for (typedHere in listOf(false, true)) {
                val field = resume(word, typedHere)
                kb.type(keys)
                assertEquals("'$word' + $keys (typed here: $typedHere)", want, field.toString())
            }
        }
    }

    @Test
    fun aStripWordReopenedCanBeAddedToOnTheKeys() {
        val field = kb.field(full = false)
        kb.type("people_")
        val word = field.toString().trim()
        field.text.delete(word.length, word.length + 1)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        kb.service.onUpdateSelection(0, 0, word.length, word.length, -1, -1)
        kb.view.setBase(Base.FULL)
        kb.type("s")
        assertEquals(word + "s", field.toString())
    }
}
