package com.keyline.ime

import android.text.Selection
import android.view.MotionEvent
import android.view.View
import com.keyline.ime.RunningKeyboard.Companion.SENTENCES
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Shift with text selected: Capitalized, then UPPER, then lower, the selection kept. */
@RunWith(RobolectricTestRunner::class)
class SelectionCaseTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private fun select(field: RunningKeyboard.Field, start: Int, end: Int) {
        Selection.setSelection(field.text, start, end)
        kb.synced(field)
    }

    private fun selection(field: RunningKeyboard.Field) = Selection.getSelectionStart(field.text) to Selection.getSelectionEnd(field.text)

    private fun shift(field: RunningKeyboard.Field) {
        kb.service.onShift()
        kb.synced(field)
    }

    @Test
    fun shiftCyclesTheCase() {
        for (full in listOf(false, true)) {
            val field = kb.field(SENTENCES, full)
            field.text.append("well, hello there friend. ")
            select(field, 6, 17)
            val shiftWas = kb.view.shift
            shift(field)
            assertEquals("well, Hello There friend. ", field.toString())
            assertEquals(6 to 17, selection(field))
            shift(field)
            assertEquals("well, HELLO THERE friend. ", field.toString())
            assertEquals(6 to 17, selection(field))
            shift(field)
            assertEquals("well, hello there friend. ", field.toString())
            assertEquals("shift itself unchanged", shiftWas, kb.view.shift)

            select(field, 26, 26)
            kb.service.onShift()
            assertNotEquals("no selection: shift as usual", shiftWas, kb.view.shift)
            assertEquals("well, hello there friend. ", field.toString())
        }
    }

    @Test
    fun capitalsCanBeLonger() {
        for (full in listOf(false, true)) {
            val field = kb.field(TEXT, full)
            field.text.append("straße")
            select(field, 0, 6)
            shift(field)
            shift(field)
            assertEquals("STRASSE", field.toString())
            assertEquals("all still selected", 0 to 7, selection(field))
            shift(field)
            assertEquals("strasse", field.toString())
        }
    }

    @Test
    fun aRealTapOnTheShiftKey() {
        val field = kb.field(SENTENCES, true)
        field.text.append("one two")
        select(field, 0, 7)
        val view = kb.view
        view.measure(View.MeasureSpec.makeMeasureSpec(1176, View.MeasureSpec.EXACTLY), 0)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        // The shift key: left end of the bottom row.
        val y = view.barHeight * 2 + 165f * 2 + 60f
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 80f, y, 0)
        view.dispatchTouchEvent(down)
        val up = MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, 80f, y, 0)
        view.dispatchTouchEvent(up)
        kb.synced(field)
        assertEquals("One Two", field.toString())
    }
}
