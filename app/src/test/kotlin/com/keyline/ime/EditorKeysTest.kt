package com.keyline.ime

import android.text.InputType
import android.text.Selection
import android.view.inputmethod.EditorInfo
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What reaches the app as keys and actions: enter and its actions, the cursor, backspace. */
@RunWith(RobolectricTestRunner::class)
class EditorKeysTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val service get() = kb.service

    private fun cursor(field: RunningKeyboard.Field) = Selection.getSelectionStart(field.text) to Selection.getSelectionEnd(field.text)

    @Test
    fun enterStartsALineWhereThereIsNoAction() {
        val field = kb.field(TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        kb.keys("see you")
        service.onEnter()
        kb.keys("bye")
        assertEquals("see you\nbye", field.toString())
        assertEquals(emptyList<Int>(), field.actions)
    }

    @Test
    fun enterDoesTheFieldsAction() {
        val actions = mapOf(
            "send" to EditorInfo.IME_ACTION_SEND,
            "search" to EditorInfo.IME_ACTION_SEARCH,
            "go" to EditorInfo.IME_ACTION_GO,
            "next" to EditorInfo.IME_ACTION_NEXT,
            "previous" to EditorInfo.IME_ACTION_PREVIOUS,
            "done" to EditorInfo.IME_ACTION_DONE,
        )
        for ((name, action) in actions) {
            val field = kb.field(options = action)
            kb.keys("see you")
            service.onEnter()
            assertEquals(name, listOf(action), field.actions)
            assertEquals("$name: the word finished, no new line", "see you", field.toString())
        }
    }

    @Test
    fun anActionTheAppSaysNotToUseIsAPlainEnter() {
        val field = kb.field(TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, options = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        kb.keys("hi")
        service.onEnter()
        assertEquals("hi\n", field.toString())
        assertEquals(emptyList<Int>(), field.actions)
    }

    @Test
    fun theCursorMovesACharacterAtATime() {
        val field = kb.field()
        kb.keys("see you ")
        kb.synced(field)
        service.onCursor(-1)
        service.onCursor(-1)
        assertEquals(6 to 6, cursor(field))
        service.onCursor(1)
        assertEquals(7 to 7, cursor(field))
        service.onCursorDone()
        assertEquals("the text is left alone", "see you ", field.toString())
    }

    @Test
    fun theCursorFinishesTheWordBeingTypedFirst() {
        val field = kb.field()
        kb.keys("see yo")
        service.onCursor(-1)
        assertEquals("see yo", field.toString())
        assertEquals(5 to 5, cursor(field))
        kb.keys("u")
        assertEquals("typed where the cursor went", "see yuo", field.toString())
    }

    @Test
    fun theCursorStepsOverAnEmojiWhole() {
        val field = kb.field()
        service.onEmoji("👍🏽")
        kb.synced(field)
        service.onCursor(-1)
        assertEquals(0 to 0, cursor(field))
        service.onCursor(1)
        assertEquals("👍🏽".length to "👍🏽".length, cursor(field))
    }

    @Test
    fun aSelectionMadeBackwardsActsAsOneMadeForwards() {
        fun selectedBackwards(): RunningKeyboard.Field {
            val field = kb.field(TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            field.text.append("see you soon")
            Selection.setSelection(field.text, 7, 4) // "you", from its end
            kb.synced(field)
            return field
        }
        var field = selectedBackwards()
        service.onBackspace()
        assertEquals("see  soon", field.toString())
        assertEquals(4 to 4, cursor(field))

        field = selectedBackwards()
        service.onEnter()
        assertEquals("see \n soon", field.toString())

        field = selectedBackwards()
        service.onCursor(-1)
        assertEquals("left: to its start", 4 to 4, cursor(field))

        field = selectedBackwards()
        service.onCursor(1)
        assertEquals("right: to its end", 7 to 7, cursor(field))
    }

    @Test
    fun backspaceDeletesAnEmojiWhole() {
        val field = kb.field()
        kb.keys("hi ")
        service.onEmoji("👍🏽")
        kb.synced(field)
        service.onBackspace()
        assertEquals("hi ", field.toString())
    }
}
