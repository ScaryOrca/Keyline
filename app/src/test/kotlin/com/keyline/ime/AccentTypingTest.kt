package com.keyline.ime

import android.text.Selection
import android.view.inputmethod.BaseInputConnection
import com.keyline.ime.RunningKeyboard.Companion.PASSWORD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Accented letters: offered for plain ones, learned once picked, kept when
 * typed by holding a key, and added where the plain letters are no word.
 */
@RunWith(RobolectricTestRunner::class)
class AccentTypingTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
        kb.forgetLearning()
    }

    private val service get() = kb.service
    private val words get() = kb.engine.decoder!!.languageModel

    /**
     * Types [text] on the full keyboard: a to z on their keys, accented letters
     * as holding a key gives them, ^ shift, < backspace, anything else as itself.
     */
    private fun typed(text: String) {
        for (c in text) {
            when (c) {
                in 'a'..'z' -> service.onKeyLetter(c)
                ' ' -> service.onSpace()
                '^' -> service.onShift()
                '<' -> service.onBackspace()
                else -> service.onText(c.toString())
            }
        }
    }

    /** Takes [word] from the bar. */
    private fun pick(word: String) {
        val at = kb.bar().indexOf(word)
        assertTrue("$word in ${kb.bar()}", at >= 0)
        service.onSuggestion(at)
    }

    private fun learnedWords() = words.addedWords().map { it.first }.sorted()

    private fun composingEnd(field: RunningKeyboard.Field) = BaseInputConnection.getComposingSpanEnd(field.text)

    @Test
    fun plainLettersOfferTheAccentedWord() {
        val field = kb.field()
        typed("cafe")
        assertEquals("cafe", field.toString())
        assertTrue("café near the top of ${kb.bar()}", kb.bar().indexOf("café") in 1..2)
        typed(" ")
        assertEquals("cafe ", field.toString())
    }

    @Test
    fun aPickedAccentCanBeTakenBack() {
        val field = kb.field()
        typed("the cafe")
        pick("café")
        assertEquals("the café ", field.toString())
        service.onBackspace()
        assertEquals("the cafe", field.toString())
        typed(" ")
        assertEquals("the cafe ", field.toString())
    }

    @Test
    fun pickedTwiceTheAccentIsWhatSpaceTakes() {
        repeat(2) {
            kb.field()
            typed("cafe")
            pick("café")
        }
        val field = kb.field()
        typed("cafe")
        assertEquals(listOf("cafe", "café"), kb.bar().take(2))
        assertEquals(1, kb.boxed())
        typed(" ")
        assertEquals("café ", field.toString())
        service.onBackspace()
        assertEquals("taken back", "cafe", field.toString())
        typed(" ")
        assertEquals("cafe ", field.toString())
    }

    @Test
    fun aWordWithAMeaningOfItsOwnKeepsItsLetters() {
        repeat(3) {
            kb.field()
            typed("resume")
            pick("résumé")
        }
        val field = kb.field()
        typed("resume ")
        assertEquals("resume ", field.toString())
    }

    @Test
    fun aLearnedAccentCarriesIntoThePossessive() {
        repeat(2) {
            kb.field()
            typed("jose")
            pick("José")
        }
        val field = kb.field()
        typed("jose's ")
        assertEquals("José's ", field.toString())
    }

    @Test
    fun accentsAreAddedWhereThePlainLettersAreNoWord() {
        var field = kb.field()
        typed("nestle ")
        assertEquals("Nestlé ", field.toString())
        field = kb.field()
        typed("see ^jose ")
        assertEquals("a capital alone adds no accent", "see Jose ", field.toString())
        field = kb.field()
        typed("pokemon ")
        assertEquals("Pokémon ", field.toString())
        service.onBackspace()
        assertEquals("pokemon", field.toString())
        typed(" ")
        assertEquals("taken back, kept", "pokemon ", field.toString())
    }

    @Test
    fun addedAccentsInPossessivesAndOnTheStrip() {
        var field = kb.field()
        typed("beyonce's ")
        assertEquals("Beyoncé's ", field.toString())
        field = kb.field(full = false)
        kb.strip("pokemon")
        service.onSpace()
        assertEquals("Pokémon ", field.toString())
    }

    @Test
    fun anAccentTypedByHoldingIsKept() {
        val field = kb.field()
        typed("café")
        assertEquals("café", field.toString())
        assertEquals("still composing", 4, composingEnd(field))
        assertEquals(0, kb.boxed())
        typed(" ")
        assertEquals("café ", field.toString())
        service.onBackspace()
        assertEquals("café", field.toString())
        typed("s ")
        assertEquals("cafés ", field.toString())
    }

    @Test
    fun aNewWordWithAnAccentIsLearned() {
        var field = kb.field()
        typed("zbyněk ")
        assertEquals("zbyněk ", field.toString())
        assertEquals(listOf("zbyněk"), learnedWords())
        field = kb.field()
        typed("zbynek ")
        assertEquals("zbyněk ", field.toString())
        kb.field()
        typed("zbyn")
        assertTrue("completes: ${kb.bar()}", "zbyněk" in kb.bar())
    }

    @Test
    fun aNameWithAnAccentIsLearnedWithItsCapital() {
        var field = kb.field()
        typed("ask ^zbyněk ")
        assertEquals("ask Zbyněk ", field.toString())
        assertEquals(listOf("Zbyněk"), learnedWords())
        field = kb.field()
        typed("zbynek ")
        assertEquals("Zbyněk ", field.toString())
    }

    @Test
    fun backspaceTakesAnAccentedLetterWhole() {
        var field = kb.field()
        typed("^él")
        assertEquals("Él", field.toString())
        typed("<")
        assertEquals("É", field.toString())
        typed("<")
        assertEquals("", field.toString())
        field = kb.field()
        typed("caféx<<é ")
        assertEquals("café ", field.toString())
    }

    @Test
    fun heldAccentsInNamesPossessivesAndOtherLetters() {
        var field = kb.field()
        typed("renée")
        assertEquals("renée", field.toString())
        typed(" ")
        assertEquals("a name keeps its capital", "Renée ", field.toString())
        field = kb.field()
        typed("señora's ")
        assertEquals("señora's ", field.toString())
        field = kb.field()
        typed("straße ")
        assertEquals("straße ", field.toString())
    }

    @Test
    fun aSlipElsewhereInTheWordIsStillCorrected() {
        val field = kb.field()
        typed("jalspeño ")
        assertEquals("jalapeño ", field.toString())
    }

    @Test
    fun passwordsAreTypedAsIs() {
        val field = kb.field(PASSWORD)
        typed("café")
        assertEquals("café", field.toString())
        assertTrue("not composing", composingEnd(field) < 0)
    }

    @Test
    fun withAutocorrectOffAccentsAreNotAdded() {
        Prefs.setAutocorrect(kb.app, false)
        repeat(2) {
            kb.field()
            typed("cafe")
            pick("café")
        }
        val field = kb.field()
        typed("cafe ")
        assertEquals("cafe ", field.toString())
    }

    @Test
    fun aHeldAccentComesBackFromUndo() {
        val field = kb.field()
        typed("café")
        service.onDeleteWord()
        assertEquals("UNDO", kb.barIcon())
        assertEquals("café", kb.bar()[0])
        service.onSuggestion(0)
        assertEquals("café", field.toString())
        typed("s ")
        assertEquals("cafés ", field.toString())
    }

    @Test
    fun aReopenedWordKeepsItsAccent() {
        val field = kb.field()
        field.text.append("my fiancé")
        Selection.setSelection(field.text, 9)
        kb.idle(1000) // past the keyboard's own last edit: the user moved the cursor
        service.onUpdateSelection(0, 0, 9, 9, -1, -1)
        assertEquals(0, kb.boxed())
        assertEquals("fiancé", kb.bar()[0])
        assertTrue("fiance" in kb.bar())
        typed("e ")
        assertEquals("my fiancée ", field.toString())
    }

    @Test
    fun aReopenedWordCanTakeAnAccent() {
        val field = kb.field()
        field.text.append("my cafe")
        Selection.setSelection(field.text, 7)
        kb.idle(1000) // past the keyboard's own last edit: the user moved the cursor
        service.onUpdateSelection(0, 0, 7, 7, -1, -1)
        pick("café")
        assertEquals("my café ", field.toString())
    }

    @Test
    fun theStripOffersAccents() {
        val field = kb.field(full = false)
        kb.strip("cafe")
        assertTrue("café" in kb.bar())
        pick("café")
        assertEquals("café ", field.toString())
    }

    @Test
    fun theStripLearnsAPickedAccent() {
        var field = kb.field(full = false)
        kb.strip("fiance")
        assertEquals("fiance", field.toString())
        assertTrue("fiancé near the top of ${kb.bar()}", kb.bar().indexOf("fiancé") in 1..3)
        repeat(2) {
            field = kb.field(full = false)
            kb.strip("fiance")
            if (field.toString() == "fiance") pick("fiancé")
        }
        field = kb.field(full = false)
        kb.strip("fiance")
        service.onSpace()
        assertEquals("fiancé ", field.toString())
    }
}
