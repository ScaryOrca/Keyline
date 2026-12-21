package com.keyline.ime

import com.keyline.ime.RunningKeyboard.Companion.PASSWORD
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import java.io.StringWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Apostrophes inside words (don't, John's, o'clock), the ones autocorrect adds
 * (dont: don't), and what is learned from them. Keys as in [RunningKeyboard.type],
 * with ' , . typed as themselves.
 */
@RunWith(RobolectricTestRunner::class)
class ApostropheTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private fun press(keys: String) {
        if (keys.startsWith("^^")) kb.type("^^")
        for (c in keys.removePrefix("^^")) {
            if (c in "',.") kb.service.onText(c.toString()) else kb.type(c.toString())
        }
    }

    private fun assertTypes(keys: String, want: String, type: Int = TEXT) {
        val field = kb.field(type)
        press(keys)
        assertEquals(keys, want, field.toString())
    }

    @Test
    fun typedApostrophesAreKept() {
        val table = listOf(
            "don't_" to "don't ", "don't" to "don't", "don'" to "don'", "don'_" to "don' ", "wouldn't_" to "wouldn't ",
            "didn't_" to "didn't ", "i'm_" to "I'm ", "^i'm_" to "I'm ", "i'll_" to "I'll ", "^don't_" to "Don't ",
            "^^don't_" to "DON'T ", "y'all_" to "y'all ", "o'clock_" to "o'clock ", "rock'n'roll_" to "rock'n'roll ",
            "^o'^brien_" to "O'Brien ", "dog's_" to "dog's ", "dogs'_" to "dogs' ", "a'_" to "a' ", "'hello'_" to "'hello' ",
            "don't_you_" to "don't you ", "dog's_dogs_" to "dog's dogs ", "he^l'^lo_" to "heL'Lo ",
        )
        for ((keys, want) in table) assertTypes(keys, want)
    }

    @Test
    fun autocorrectAddsThemWhereTheyBelong() {
        val table = listOf(
            "dont_" to "don't ", "didnt_" to "didn't ", "isnt_" to "isn't ", "cant_" to "can't ", "wont_" to "won't ",
            "im_" to "I'm ", "ive_" to "I've ", "youre_" to "you're ",
            // words of their own without one
            "its_" to "its ", "were_" to "were ", "ill_" to "ill ", "lets_" to "lets ",
        )
        for ((keys, want) in table) assertTypes(keys, want)
    }

    @Test
    fun misspellingsAroundOneAreCorrected() {
        val table = listOf(
            "wuoldn't_" to "wouldn't ", "thta's_" to "that's ", "teh's_" to "the's ", "john's_" to "John's ",
            "jonh's_" to "John's ", "github's_" to "GitHub's ",
        )
        for ((keys, want) in table) assertTypes(keys, want)
    }

    @Test
    fun backspaceAndPunctuation() {
        val table = listOf(
            "don't<" to "don'", "don't<<" to "don", "don't<<t_" to "don't ", "don't_<" to "don't", "don't_<<<e_" to "done ",
            "wuoldn't_<" to "wuoldn't", "wuoldn't_<_" to "wuoldn't ", "don'<'t_" to "don't ", "d'<<o_" to "o ",
            "don't," to "don't, ", "it's." to "it's. ",
        )
        for ((keys, want) in table) assertTypes(keys, want)
    }

    @Test
    fun inPasswordsAndWithAutocorrectOff() {
        assertTypes("don't", "don't", PASSWORD)
        Prefs.setAutocorrect(kb.app, false)
        assertTypes("don't_", "don't ")
        assertTypes("wuoldn't_", "wuoldn't ")
        assertTypes("dont_", "dont ")
    }

    private fun learnedWords(): Set<String> {
        val lm = kb.engine.decoder!!.languageModel
        return StringWriter().also(lm::writeUserData).toString().lines().filter { it.startsWith("u") }.toSet()
    }

    @Test
    fun learnedWithoutThePossessiveAndTakenBack() {
        kb.engine.decoder!!.languageModel.clearUserData()
        assertTypes("dog's_", "dog's ")
        assertEquals(setOf("u\tdog\t1"), learnedWords())
        kb.service.onBackspace()
        assertEquals(emptySet<String>(), learnedWords())

        assertTypes("don't_", "don't ")
        assertEquals(setOf("u\tdon't\t1"), learnedWords())
        kb.service.onBackspace()
        assertEquals(emptySet<String>(), learnedWords())
    }

    @Test
    fun reopenedCorrectionOffersEachReadingOnce() {
        val field = kb.field()
        press("wuoldn't_<")
        assertEquals(kb.bar().distinct(), kb.bar())
        assertFalse("wuoldnt" in kb.bar())
        assertEquals("wuoldn't", field.toString())
    }
}
