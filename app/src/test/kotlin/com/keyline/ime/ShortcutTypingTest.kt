package com.keyline.ime

import android.text.InputType
import com.keyline.engine.Layout
import com.keyline.ime.RunningKeyboard.Companion.PASSWORD
import com.keyline.ime.RunningKeyboard.Companion.SENTENCES
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Shortcuts: offered when their name is typed, written out when picked, and taken back. */
@RunWith(RobolectricTestRunner::class)
class ShortcutTypingTest {
    private lateinit var kb: RunningKeyboard
    private lateinit var shortcuts: Shortcuts

    @Before
    fun start() {
        // The app's one list of shortcuts belongs to an earlier test's app.
        Shortcuts::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        kb = RunningKeyboard()
        kb.forgetLearning()
        shortcuts = Shortcuts.get(kb.app)
        val list = listOf(
            "omw" to "on my way",
            "@@" to "me@x.org",
            "addr2" to "1 Main St\nTown",
            "w/o" to "without",
            "eta" to "estimated time",
        )
        for ((name, text) in list) shortcuts.put(Shortcuts.Item(name, text))
    }

    private val service get() = kb.service

    /** Takes [text] from the bar. */
    private fun pick(text: String) {
        val at = kb.bar().indexOf(text)
        assertTrue("$text in ${kb.bar()}", at >= 0)
        service.onSuggestion(at)
    }

    private fun nothingLearned() = kb.engine.decoder!!.languageModel.addedWords().isEmpty()

    @Test
    fun theNameIsBoxedWithTheShortcutNextToIt() {
        val field = kb.field()
        kb.keys("omw")
        assertEquals("omw", field.toString())
        assertEquals("omw", kb.bar()[kb.boxed()])
        assertEquals("on my way", kb.bar()[kb.boxed() + 1])
        pick("on my way")
        assertEquals("on my way ", field.toString())
        assertTrue("nothing learned from it", nothingLearned())
        service.onText(".")
        assertEquals("on my way. ", field.toString())
    }

    @Test
    fun backspaceTakesItBack() {
        val field = kb.field()
        kb.keys("omw")
        pick("on my way")
        service.onBackspace()
        assertEquals("omw", field.toString())
        assertTrue("offered again", "on my way" in kb.bar())
        kb.keys(" ")
        assertEquals("space keeps the name", "omw ", field.toString())
    }

    @Test
    fun inASentence() {
        val field = kb.field()
        kb.keys("see omw")
        pick("on my way")
        kb.keys("now ")
        assertEquals("see on my way now ", field.toString())
    }

    @Test
    fun aCapitalCarriesOver() {
        val field = kb.field(SENTENCES)
        kb.keys("omw")
        assertEquals("Omw", field.toString())
        pick("On my way")
        assertEquals("On my way ", field.toString())
    }

    @Test
    fun aNameOfMarks() {
        var field = kb.field(SENTENCES)
        kb.keys("@@")
        pick("me@x.org")
        assertEquals("me@x.org ", field.toString())
        service.onBackspace()
        assertEquals("@@", field.toString())
        assertEquals(listOf("me@x.org"), kb.bar())

        field = kb.field(TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        kb.keys("@@")
        pick("me@x.org")
        assertEquals("no space in an email field", "me@x.org", field.toString())

        field = kb.field()
        kb.keys("hi @@")
        pick("me@x.org")
        assertEquals("hi me@x.org ", field.toString())
    }

    @Test
    fun aNameWithDigitsAndTwoLines() {
        val field = kb.field()
        kb.keys("addr2")
        assertEquals("addr2", field.toString())
        pick("1 Main St Town") // shown on one line
        assertEquals("1 Main St\nTown ", field.toString())
        service.onBackspace()
        assertEquals("addr2", field.toString())
    }

    @Test
    fun aNameWithASlash() {
        val field = kb.field()
        kb.keys("w/o")
        assertEquals("w/o", field.toString())
        assertTrue("nothing learned", nothingLearned())
        pick("without")
        assertEquals("without ", field.toString())
        service.onBackspace()
        assertEquals("w/o", field.toString())
    }

    @Test
    fun otherWordsAreTypedAsBefore() {
        var field = kb.field()
        kb.keys("word/other ")
        assertEquals("word/other ", field.toString())
        field = kb.field()
        kb.keys("eta ")
        assertEquals("a name that is a word stays", "eta ", field.toString())
    }

    @Test
    fun notOfferedInPasswords() {
        kb.field(PASSWORD)
        kb.keys("omw")
        assertFalse("on my way" in kb.bar())
        kb.keys("@@")
        assertTrue(kb.bar().none { '@' in it })
    }

    @Test
    fun notOfferedForPartOrMoreOfAName() {
        kb.field()
        kb.keys("omwa")
        assertFalse("longer", "on my way" in kb.bar())
        kb.field()
        kb.keys("@")
        assertFalse("shorter", "me@x.org" in kb.bar())
        kb.field()
        kb.keys("@@ ")
        assertFalse("after a space", "me@x.org" in kb.bar())
    }

    @Test
    fun onTheStrip() {
        val field = kb.field(full = false)
        for (c in "omw") service.onLetterTap(Layout.x(c - 'a') + 0.6f)
        val tapped = field.toString()
        assertEquals("on my way", kb.bar()[kb.boxed() + 1])
        pick("on my way")
        assertEquals("on my way ", field.toString())
        service.onBackspace()
        assertEquals(tapped, field.toString())
        service.onSpace()
        assertEquals("$tapped ", field.toString())

        kb.field(full = false)
        kb.strip("the")
        assertFalse("on my way" in kb.bar())
    }

    @Test
    fun holdingItDoesNotAskToForget() {
        kb.field()
        kb.keys("omw")
        service.onSuggestionLongPress(kb.bar().indexOf("on my way"))
        assertTrue(kb.bar().none { "Forget" in it })
    }

    @Test
    fun aRemovedShortcutIsNotOffered() {
        shortcuts.items.toList().forEach(shortcuts::remove)
        kb.field()
        kb.keys("omw")
        assertFalse("on my way" in kb.bar())
    }
}
