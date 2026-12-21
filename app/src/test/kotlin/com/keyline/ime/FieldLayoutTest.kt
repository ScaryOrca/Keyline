package com.keyline.ime

import android.text.InputType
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

/** The layout the keyboard opens for each kind of field, and whether it has a bar. */
@RunWith(RobolectricTestRunner::class)
class FieldLayoutTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    @Test
    fun eachKindOfFieldGetsItsLayout() {
        val kinds = listOf(
            "text" to TEXT to Base.STRIP,
            "sentences" to SENTENCES to Base.STRIP,
            "password" to PASSWORD to Base.FULL,
            "email" to (TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS) to Base.FULL,
            "web address" to (TEXT or InputType.TYPE_TEXT_VARIATION_URI) to Base.FULL,
            "number" to InputType.TYPE_CLASS_NUMBER to Base.NUMBER,
            "PIN" to (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) to Base.NUMBER,
            "phone" to InputType.TYPE_CLASS_PHONE to Base.NUMBER,
            "date" to InputType.TYPE_CLASS_DATETIME to Base.NUMBER,
        )
        for ((field, layout) in kinds) {
            val (name, type) = field
            kb.open(type)
            assertEquals(name, layout, kb.layout())
            assertEquals("$name: a bar", layout != Base.NUMBER, kb.hasBar())
        }
    }

    @Test
    fun theNumberPadStaysForItsField() {
        kb.open(InputType.TYPE_CLASS_NUMBER)
        // What a swipe up does: opens the full keyboard, anywhere else.
        KeylineView::class.java.getDeclaredMethod("slideTo", Boolean::class.java).apply { isAccessible = true }.invoke(kb.view, true)
        kb.idle(1000)
        assertEquals(Base.NUMBER, kb.layout())
        assertFalse(kb.hasBar())
        kb.open()
        assertEquals("the next text field: the strip again", Base.STRIP, kb.layout())
        assertTrue(kb.hasBar())
    }
}
