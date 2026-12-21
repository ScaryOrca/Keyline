package com.keyline.ime

import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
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
 * remembered, and what the bar offers back is shown as dots.
 */
@RunWith(RobolectricTestRunner::class)
class PrivateFieldTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    /** Opens a text field that asks for nothing to be remembered, as an incognito tab does. */
    private fun incognitoField(): RunningKeyboard.Field {
        kb.field() // the keyboard as for any field first
        val field = RunningKeyboard.Field(View(kb.app))
        val info = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            packageName = "x"
        }
        for ((name, value) in listOf("mInputConnection" to field, "mInputEditorInfo" to info)) {
            InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(kb.service, value)
        }
        kb.service.onStartInput(info, false)
        kb.service.onStartInputView(info, false)
        kb.idle()
        return field
    }

    private fun typeDigits(digits: String) {
        for (d in digits) kb.service.onText(d.toString())
    }

    private val emojiPanel get() = KeylineView::class.java.getDeclaredField("emoji").apply { isAccessible = true }.get(kb.view) as EmojiPanel

    @Test
    fun aCopyInAPinFieldIsNotKept() {
        kb.field(PIN, full = false)
        kb.copy("secret-pin-copy")
        assertTrue(kb.clips().none { it.text == "secret-pin-copy" })
    }

    @Test
    fun aPinDeletedIsOfferedBackAsDots() {
        val field = kb.field(PIN, full = false)
        typeDigits("4821")
        assertEquals("4821", field.toString())
        kb.service.onDeleteWord()
        assertEquals("••••••", kb.bar().firstOrNull())
    }

    @Test
    fun aPlainNumberFieldIsNotPrivate() {
        kb.field(InputType.TYPE_CLASS_NUMBER, full = false)
        kb.copy("plain-number-copy")
        assertTrue(kb.clips().any { it.text == "plain-number-copy" })
        typeDigits("4821")
        kb.service.onDeleteWord()
        assertEquals("4821", kb.bar().firstOrNull())
    }

    @Test
    fun aCopyInAPasswordFieldIsNotKept() {
        kb.field(PASSWORD)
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
        kb.field()
        kb.keys("zorblaxian zorblaxian zorblaxian ")
        assertTrue(words.knows("zorblaxian"))
    }

    @Test
    fun aCopyIncognitoIsNotKept() {
        incognitoField()
        kb.copy("incognito-copy")
        assertTrue(kb.clips().none { it.text == "incognito-copy" })
        kb.field()
        kb.copy("ordinary-copy")
        assertTrue(kb.clips().any { it.text == "ordinary-copy" })
    }

    @Test
    fun emojiUsedIncognitoAreNotRecent() {
        incognitoField()
        emojiPanel.use("🍕")
        assertEquals("", Prefs.recentEmoji(kb.app))
        kb.field()
        emojiPanel.use("🍕")
        assertEquals("🍕", Prefs.recentEmoji(kb.app))
    }

    companion object {
        const val PIN = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    }
}
