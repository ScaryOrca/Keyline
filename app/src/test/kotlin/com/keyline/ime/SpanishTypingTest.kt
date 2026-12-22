package com.keyline.ime

import android.view.MotionEvent
import com.keyline.engine.Layout
import com.keyline.engine.LanguageModel
import com.keyline.ime.RunningKeyboard.Companion.SENTENCES
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import com.keyline.ime.RunningKeyboard.Companion.waitFor
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Typing in Spanish: accents settled by the word after, ¿ and ¡, the ñ key and
 * the strip's picker, and learned words kept apart from English ones.
 */
@RunWith(RobolectricTestRunner::class)
class SpanishTypingTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        Prefs.setLanguage(RuntimeEnvironment.getApplication(), Language.SPANISH)
        kb = RunningKeyboard()
        loaded()
        assertEquals(Language.SPANISH, kb.engine.language)
        kb.forgetLearning()
    }

    private val service get() = kb.service
    private val words get() = kb.engine.decoder!!.languageModel

    /** Switches to [language] and waits for its words. */
    private fun switchTo(language: Language) {
        Prefs.setLanguage(kb.app, language)
        loaded()
    }

    /** Waits until the language chosen has its own words loaded. */
    private fun loaded() = waitFor {
        val decoder = kb.engine.decoder
        decoder != null && decoder.languageModel.knows("también") == (kb.engine.language == Language.SPANISH)
    }

    /** Taps [word]'s letters on the strip, ñ and accents on their plain keys. */
    private fun strip(word: String) {
        for (c in word) service.onLetterTap(Layout.x(LanguageModel.letterOf(c)))
    }

    /** Says [text] on the strip: words tapped, _ for space, marks typed as themselves. */
    private fun say(text: String) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '_' -> service.onSpace()
                c.isLetter() -> {
                    val word = text.substring(i).takeWhile { it.isLetter() }
                    strip(word)
                    i += word.length
                    continue
                }
                else -> service.onText(c.toString())
            }
            i++
        }
    }

    @Test
    fun theWordAfterSettlesTheAccents() {
        val sentences = listOf(
            "con_el." to "Con él. ",
            "el_coche_" to "El coche ",
            "el_es_" to "Él es ",
            "creo_que_si." to "Creo que sí. ",
            "¿que_hora_es?" to "¿Qué hora es? ",
            "¿por_que?" to "¿Por qué? ",
            "no_se_" to "No se ",
            "no_se." to "No sé. ",
            "¡hola!" to "¡Hola! ",
            "esta_bien." to "Está bien. ",
        )
        for ((tapped, want) in sentences) {
            words.clearUserData()
            val field = kb.field(SENTENCES, full = false)
            say(tapped)
            assertEquals(tapped, want, field.toString())
        }
    }

    @Test
    fun theBarOffersOpeningMarksAtTheStartOfASentence() {
        val field = kb.field(SENTENCES, full = false)
        assertEquals(listOf("¿", "¡"), kb.bar())
        service.onSuggestion(0)
        assertFalse("¿" in kb.bar())
        strip("como")
        service.onSpace()
        strip("estas")
        service.onText("?")
        assertEquals("¿Cómo estás? ", field.toString())
    }

    @Test
    fun noOpeningMarksWithoutSentenceCapitals() {
        kb.field(TEXT, full = false)
        assertFalse("¿" in kb.bar())
    }

    @Test
    fun aDoubleSpaceSettlesTheAccents() {
        val field = kb.field(SENTENCES, full = false)
        say("con_el")
        service.onSpace()
        service.onSpace()
        assertEquals("Con él. ", field.toString())
    }

    @Test
    fun enterSettlesTheAccents() {
        val field = kb.field(TEXT, full = false)
        say("con_el")
        service.onEnter()
        assertEquals("con él\n", field.toString())
    }

    @Test
    fun aWordPickedFromTheBarIsKeptAsPicked() {
        val field = kb.field(TEXT, full = false)
        say("con_")
        strip("el")
        val at = kb.bar().indexOf("el")
        assertTrue("el in ${kb.bar()}", at >= 0)
        service.onSuggestion(at)
        service.onText(".")
        assertEquals("con el. ", field.toString())
    }

    @Test
    fun anAccentTypedOnTheFullKeyboardIsKept() {
        val field = kb.field(TEXT)
        kb.keys("con ")
        service.onText("é")
        service.onKeyLetter('l')
        service.onSpace()
        kb.keys("coche ")
        assertEquals("con él coche ", field.toString())
    }

    @Test
    fun theFullKeyboardHasAnEnyeKey() {
        val field = kb.field(TEXT)
        kb.layOut()
        val layout = KeylineView::class.java.getDeclaredField("layout").apply { isAccessible = true }.get(kb.view)
        val keys = layout.javaClass.getDeclaredField("keys").apply { isAccessible = true }.get(layout) as List<*>
        val letters = keys.joinToString("") { (it as Key).text?.takeIf { t -> t.length == 1 }.orEmpty() }
        assertTrue(letters, 'ñ' in letters)
        kb.keys("año ")
        assertEquals("año ", field.toString())
    }

    @Test
    fun theStripTypesEnyeOnN() {
        val field = kb.field(TEXT, full = false)
        strip("manana")
        service.onSpace()
        assertEquals("mañana ", field.toString())
    }

    /**
     * Holds the strip on [letter], slides [steps] letters right (and up into
     * the marks row if [up]), and lets go.
     */
    private fun slide(letter: Char, steps: Int, up: Boolean = false) {
        val strip = KeylineView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(kb.view) as Strip
        val toPx = Strip::class.java.getDeclaredMethod("toPx", Float::class.java).apply { isAccessible = true }
        val x = toPx.invoke(strip, Layout.x(letter - 'a')) as Float
        val y = kb.view.barHeight + strip.area.centerY()
        val dx = steps * 38 * kb.app.resources.displayMetrics.density
        val dy = if (up) -kb.view.barHeight.toFloat() else 0f
        kb.touch(MotionEvent.ACTION_DOWN, x, y)
        kb.idle(600) // held
        for (k in 1..8) kb.touch(MotionEvent.ACTION_MOVE, x + dx * k / 8, y + dy * k / 8)
        kb.touch(MotionEvent.ACTION_UP, x + dx, y + dy)
        kb.idle()
    }

    @Test
    fun thePickerHasEnyeAfterN() {
        val field = kb.field(TEXT, full = false)
        kb.layOut()
        slide('n', 1)
        assertEquals("ñ", field.toString())
        service.onBackspace()
        slide('n', 0)
        slide('u', 0)
        assertEquals("the other letters as before", "nu", field.toString())
    }

    @Test
    fun thePickerHasAnOpeningQuestionMarkAboveEnye() {
        val field = kb.field(TEXT, full = false)
        kb.layOut()
        slide('n', 1, up = true)
        assertEquals("¿", field.toString())
    }

    @Test
    fun thePickerSpellsANewWordWithEnye() {
        val field = kb.field(TEXT, full = false)
        kb.layOut()
        for (c in "bego") slide(c, 0)
        slide('n', 1)
        slide('a', 0)
        service.onSpace()
        assertEquals("begoña ", field.toString())
    }

    @Test
    fun englishHasNoEnyeInThePicker() {
        switchTo(Language.ENGLISH)
        val field = kb.field(TEXT, full = false)
        kb.layOut()
        slide('n', 1)
        assertEquals("u", field.toString())
    }

    @Test
    fun englishLeavesAccentsAlone() {
        switchTo(Language.ENGLISH)
        val field = kb.field(TEXT)
        kb.keys("con el.")
        assertFalse(field.toString(), 'é' in field.toString())
    }

    /** Types [word] on the full keyboard's keys in a new field, as a word of its own. */
    private fun typeWord(word: String) {
        val field = kb.field(TEXT)
        kb.keys("$word ")
        assertEquals("$word ", field.toString())
    }

    @Test
    fun eachLanguageKeepsItsOwnLearnedWords() {
        typeWord("zorblax")
        assertTrue(words.knows("zorblax"))
        switchTo(Language.ENGLISH) // saves what Spanish learned
        val english = kb.engine.decoder!!.languageModel
        assertTrue(english.knows("the"))
        assertFalse(english.knows("zorblax"))
        typeWord("blorptic")

        val (learned, _) = kb.engine.learnedEverywhere()!!
        assertTrue("zorblax" in learned[Language.SPANISH].orEmpty())
        assertTrue("blorptic" in learned[Language.ENGLISH].orEmpty())
        val back = Backup.read(Backup(emptyMap(), "", learned, emptyList(), emptyList()).write())!!
        assertEquals("a backup keeps both", learned.mapValues { it.value.trim() }, back.words.mapValues { it.value.trim() })

        switchTo(Language.SPANISH)
        val spanish = kb.engine.decoder!!.languageModel
        assertTrue("switching back restores them", spanish.knows("zorblax"))
        assertFalse(spanish.knows("blorptic"))
    }

    @Test
    fun resettingLearningClearsEveryLanguage() {
        typeWord("zorblax")
        switchTo(Language.ENGLISH)
        typeWord("blorptic")
        service.onFinishInputView(true) // closing the keyboard saves
        waitFor { File(kb.app.filesDir, "user_words_es.tsv").exists() && File(kb.app.filesDir, "user_words.tsv").exists() }
        kb.engine.resetLearning()
        waitFor { !File(kb.app.filesDir, "user_words_es.tsv").exists() && !File(kb.app.filesDir, "user_words.tsv").exists() }
    }
}
