package com.keyline.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Letters picked by holding the strip stay as picked, beside any suggestions,
 * even when the word is partly tapped.
 */
@RunWith(RobolectricTestRunner::class)
class ExactLetterTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
        kb.forgetLearning()
    }

    private val service get() = kb.service

    @Test
    fun aPickedLetterJoinsTheShownWord() {
        val field = kb.field(full = false)
        kb.strip("drasb")
        assertEquals("crazy", field.toString())
        service.onExactLetter('b')
        assertEquals("crazyb", field.toString())
        assertEquals("crazyb", kb.bar()[kb.boxed()])
        assertFalse("drasbb" in kb.bar())
        service.onSpace()
        assertEquals("crazyb ", field.toString())
    }

    @Test
    fun pickedLettersNeverShiftForASuggestion() {
        val field = kb.field(full = false)
        for (c in "helo") service.onExactLetter(c)
        assertEquals("helo", field.toString())
        assertEquals("helo", kb.bar()[kb.boxed()])
        assertTrue(kb.bar().none { it == "hello" })
    }

    @Test
    fun suggestionsThatFitPickedLettersStillComeBesideThem() {
        val field = kb.field(full = false)
        for (c in "hell") service.onExactLetter(c)
        assertEquals("hell", field.toString())
        assertEquals("hell", kb.bar()[kb.boxed()])
        assertTrue("hello in ${kb.bar()}", "hello" in kb.bar())
    }

    @Test
    fun suggestionsStayBesideAPickedLetter() {
        val field = kb.field(full = false)
        kb.strip("wonder")
        assertEquals("wonder", field.toString())
        service.onExactLetter('m')
        assertEquals("wonderm", field.toString())
        assertEquals("wonderm", kb.bar()[kb.boxed()])
        assertTrue("more suggestions in ${kb.bar()}", kb.bar().size > 1)
        assertTrue("wonders in ${kb.bar()}", "wonders" in kb.bar())
    }

    @Test
    fun aTapAfterAPickedLetterDecodesAgain() {
        val field = kb.field(full = false)
        kb.strip("wonder")
        service.onExactLetter('m')
        assertEquals("wonderm", field.toString())
        val layout = kb.engine.language.layout
        service.onLetterTap(layout.x(layout.index('s')))
        assertFalse("wonderms", field.toString() == "wonderms")
        assertEquals(kb.bar()[kb.boxed()], field.toString())
    }

    @Test
    fun suggestionsUpdateAsPickedLettersAreAdded() {
        val field = kb.field(full = false)
        kb.strip("wonder")
        service.onExactLetter('m')
        val afterM = kb.bar()
        service.onExactLetter('e')
        assertEquals("wonderme", field.toString())
        val afterE = kb.bar()
        assertEquals("wonderme", afterE[kb.boxed()])
        assertNotEquals(afterM, afterE)
    }
}
