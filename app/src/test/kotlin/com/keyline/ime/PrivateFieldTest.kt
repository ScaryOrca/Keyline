package com.keyline.ime

import android.text.InputType
import com.keyline.ime.RunningKeyboard.Companion.PASSWORD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Password, PIN and incognito fields: nothing typed or copied in them is
 * remembered. (A password offered back as dots is in UndoTest.)
 */
@RunWith(RobolectricTestRunner::class)
class PrivateFieldTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private fun incognitoField() = kb.open(options = RunningKeyboard.INCOGNITO)

    private fun typeDigits(digits: String) {
        for (d in digits) kb.service.onText(d.toString())
    }

    private val emojiPanel get() = KeylineView::class.java.getDeclaredField("emoji").apply { isAccessible = true }.get(kb.view) as EmojiPanel

    @Test
    fun aCopyInAPinFieldIsNotKept() {
        kb.open(PIN)
        kb.copy("secret-pin-copy")
        assertTrue(kb.clips().none { it.text == "secret-pin-copy" })
    }

    @Test
    fun aPinIsTypedOnTheNumberPadWithNoBar() {
        val field = kb.open(PIN)
        assertEquals(Base.NUMBER, kb.layout())
        typeDigits("4821")
        assertEquals("4821", field.toString())
        kb.service.onDeleteWord()
        // Nowhere to offer it back: no bar to show it in.
        assertFalse(kb.hasBar())
    }

    @Test
    fun aPlainNumberFieldIsNotPrivate() {
        kb.open(InputType.TYPE_CLASS_NUMBER)
        kb.copy("plain-number-copy")
        assertTrue(kb.clips().any { it.text == "plain-number-copy" })
    }

    @Test
    fun aCopyInAPasswordFieldIsNotKept() {
        kb.open(PASSWORD)
        kb.copy("copied-in-a-password-field")
        assertTrue(kb.clips().none { it.text == "copied-in-a-password-field" })
    }

    @Test
    fun nothingIsLearnedIncognito() {
        val words = kb.engine.decoder!!.languageModel
        incognitoField()
        kb.keys("zorblaxian zorblaxian zorblaxian ")
        assertFalse(words.knows("zorblaxian"))
        // The same in an ordinary field is learned.
        kb.open()
        kb.keys("zorblaxian zorblaxian zorblaxian ")
        assertTrue(words.knows("zorblaxian"))
    }

    @Test
    fun aCopyIncognitoIsNotKept() {
        incognitoField()
        kb.copy("incognito-copy")
        assertTrue(kb.clips().none { it.text == "incognito-copy" })
        kb.open()
        kb.copy("ordinary-copy")
        assertTrue(kb.clips().any { it.text == "ordinary-copy" })
    }

    @Test
    fun emojiUsedIncognitoAreNotRecent() {
        incognitoField()
        emojiPanel.use("🍕")
        assertEquals("", Prefs.recentEmoji(kb.app))
        kb.open()
        emojiPanel.use("🍕")
        assertEquals("🍕", Prefs.recentEmoji(kb.app))
    }

    companion object {
        const val PIN = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    }
}
