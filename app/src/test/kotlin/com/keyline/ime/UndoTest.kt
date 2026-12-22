package com.keyline.ime

import android.text.Selection
import com.keyline.ime.RunningKeyboard.Companion.PASSWORD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Deleting a word or more, and the bar's offer to put it back. */
@RunWith(RobolectricTestRunner::class)
class UndoTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val service get() = kb.service

    /** Whether the bar offers [words] back (null: offers nothing back). */
    private fun assertOffers(words: String?) {
        if (words == null) {
            assertFalse("offers ${kb.bar()}", kb.barIcon() == "UNDO")
        } else {
            assertEquals("UNDO", kb.barIcon())
            assertEquals(words, kb.bar()[0])
        }
    }

    @Test
    fun finishedWordsComeBack() {
        val field = kb.field()
        kb.keys("see the dog ")
        val learned = kb.engine.learned()
        service.onDeleteWord()
        kb.synced(field)
        assertEquals("see the ", field.toString())
        assertOffers("dog")
        assertTrue("predictions after it", kb.bar().size > 1)
        assertEquals(1, kb.bar().count { it == "dog" })

        service.onSuggestion(0)
        kb.synced(field)
        assertEquals("see the dog ", field.toString())
        assertOffers(null)
        assertEquals("nothing learned twice", learned, kb.engine.learned())
    }

    @Test
    fun severalWordsComeBackTogether() {
        val field = kb.field()
        kb.keys("see the dog ")
        repeat(2) {
            service.onDeleteWord()
            kb.synced(field)
        }
        assertEquals("see ", field.toString())
        assertOffers("the dog")
        repeat(3) { service.onDeleteWord() }
        assertEquals("past the start", "", field.toString())
        assertOffers("see the dog")
        service.onSuggestion(0)
        assertEquals("see the dog ", field.toString())
    }

    @Test
    fun aPredictionCanBeTakenInstead() {
        val field = kb.field()
        kb.keys("see the dog ")
        service.onDeleteWord()
        val prediction = kb.bar()[1]
        service.onSuggestion(1)
        assertEquals("see the $prediction ", field.toString())
        assertOffers(null)
    }

    @Test
    fun holdingTheOfferIsNotForget() {
        val field = kb.field()
        kb.keys("see the dog ")
        service.onDeleteWord()
        service.onSuggestionLongPress(0)
        assertTrue(kb.bar().none { "Forget" in it })
        service.onSuggestionLongPress(1)
        assertTrue("a prediction can be forgotten", "Forget" in kb.bar()[0])
        service.onSuggestion(1) // cancel
        assertEquals("see the ", field.toString())
    }

    @Test
    fun theWordBeingTypedComesBackAsTyped() {
        val field = kb.field()
        kb.keys("see leyboarf")
        val before = kb.bar()
        service.onDeleteWord()
        kb.synced(field)
        assertEquals("see ", field.toString())
        assertOffers("leyboarf")
        service.onSuggestion(0)
        kb.synced(field)
        assertEquals("see leyboarf", field.toString())
        assertEquals("the same readings", before, kb.bar())
        kb.keys(" ")
        assertEquals("still corrected", "see keyboard ", field.toString())
    }

    @Test
    fun partOfAWordAndAFinishedOne() {
        val field = kb.field()
        kb.keys("see the do")
        repeat(2) { service.onDeleteWord() }
        assertOffers("the do")
        service.onSuggestion(0)
        assertEquals("see the do", field.toString())
        kb.keys("g ")
        assertEquals("see the dog ", field.toString())
    }

    @Test
    fun capitalsAndApostrophesComeBack() {
        var field = kb.field()
        service.onShift()
        kb.keys("mcd")
        service.onDeleteWord()
        service.onSuggestion(0)
        assertEquals("Mcd", field.toString())
        service.onBackspace()
        assertEquals("Mc", field.toString())

        field = kb.field()
        kb.keys("don't")
        service.onDeleteWord()
        service.onSuggestion(0)
        assertEquals("don't", field.toString())
        kb.keys(" ")
        assertEquals("don't ", field.toString())
    }

    @Test
    fun stripWordsComeBackWithTheirReadings() {
        val field = kb.field(full = false)
        kb.strip("hello")
        service.onSpace()
        kb.strip("world", off = 0.4f)
        val written = field.toString()
        val readings = kb.bar()
        service.onDeleteWord()
        assertOffers(written.substringAfter(' '))
        service.onSuggestion(0)
        assertEquals(written, field.toString())
        assertEquals(readings, kb.bar())
        repeat(2) { service.onDeleteWord() }
        service.onSuggestion(0)
        assertEquals(written, field.toString())
    }

    @Test
    fun theOfferGoesOnceSomethingElseHappens() {
        val acts = mapOf<String, () -> Unit>(
            "letter" to { kb.keys("a") },
            "space" to { kb.keys(" ") },
            "backspace" to { service.onBackspace() },
            "mark" to { kb.keys("(") },
            "emoji" to { service.onEmoji("🍕") },
            "enter" to { service.onEnter() },
            "paste" to { service.onPaste("x") },
            "cursor" to {
                service.onCursor(-1)
                service.onCursorDone()
            },
        )
        for ((what, act) in acts) {
            kb.field()
            kb.keys("see the dog ")
            service.onDeleteWord()
            act()
            assertFalse(what, kb.barIcon() == "UNDO")
        }
    }

    @Test
    fun theOfferGoesWithTheCursorOrTheField() {
        var field = kb.field()
        kb.keys("see the dog ")
        service.onDeleteWord()
        assertOffers("dog")
        Selection.setSelection(field.text, 3)
        kb.synced(field)
        assertOffers(null)

        kb.keys("see the dog ")
        service.onDeleteWord()
        assertOffers("dog")
        kb.field()
        assertOffers(null)

        field = kb.field()
        kb.keys("see the dog ")
        service.onDeleteWord()
        field.text.clear() // the app changed it
        service.onSuggestion(0)
        assertEquals("", field.toString())
        assertOffers(null)
    }

    @Test
    fun deletingASelectionIsNotOffered() {
        val field = kb.field()
        kb.keys("see the dog ")
        Selection.setSelection(field.text, 8, 12)
        service.onDeleteWord()
        assertOffers(null)
    }

    @Test
    fun aWordReopenedFromTheTextComesBack() {
        val field = kb.field()
        field.text.append("ask GitHub")
        Selection.setSelection(field.text, 10)
        service.onUpdateSelection(0, 0, 10, 10, -1, -1)
        service.onDeleteWord()
        assertEquals("ask ", field.toString())
        assertOffers("GitHub")
        service.onSuggestion(0)
        assertEquals("ask GitHub", field.toString())
        kb.keys(" ")
        assertEquals("ask GitHub ", field.toString())
    }

    @Test
    fun passwordsAreOfferedAsDots() {
        val field = kb.open(PASSWORD)
        kb.keys("secret")
        service.onDeleteWord()
        assertEquals("", field.toString())
        assertOffers("••••••")
        service.onSuggestion(0)
        assertEquals("secret", field.toString())
    }

    @Test
    fun onlySpacesAreNotOffered() {
        kb.field()
        service.onSpace()
        service.onDeleteWord()
        assertOffers(null)
    }

    @Test
    fun longTextComesBackWhole() {
        val field = kb.field()
        val long = "word ".repeat(60)
        field.text.append(long)
        Selection.setSelection(field.text, long.length)
        repeat(60) {
            service.onDeleteWord()
            kb.synced(field)
        }
        assertEquals("", field.toString())
        service.onSuggestion(0)
        assertEquals(long, field.toString())
    }
}
