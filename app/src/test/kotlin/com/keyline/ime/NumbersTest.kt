package com.keyline.ime

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The strip's numbers: a swipe down on the strip swaps its letters for a line
 * of numbers, a second swipe down goes back to letters, and up opens the full
 * keyboard from either. Numbers also go back on space, a new field or the
 * symbols. Each test runs on the strip both as normal and compact.
 */
@RunWith(RobolectricTestRunner::class)
class NumbersTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val strip get() = KeylineView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(kb.view) as Strip
    private val numbers get() = strip.numbers
    private val density get() = kb.app.resources.displayMetrics.density

    /** The strip's middle, in the keyboard view. */
    private fun stripY() = kb.view.barHeight + strip.area.centerY()

    /** A field on the strip, laid out for touches. */
    private fun stripField(): RunningKeyboard.Field {
        val field = kb.field(full = false)
        kb.layOut()
        kb.idle(600)
        return field
    }

    /** A swipe on the strip by [dx], [dy] dp from [x]; with [back], slid back to where it began. */
    private fun swipe(dx: Int, dy: Int, x: Float = 588f, back: Boolean = false) {
        val y = stripY()
        kb.touch(MotionEvent.ACTION_DOWN, x, y)
        for (k in 1..6) kb.touch(MotionEvent.ACTION_MOVE, x + dx * density * k / 6, y + dy * density * k / 6)
        if (back) {
            kb.touch(MotionEvent.ACTION_MOVE, x, y)
            kb.touch(MotionEvent.ACTION_UP, x, y)
        } else {
            kb.touch(MotionEvent.ACTION_UP, x + dx * density, y + dy * density)
        }
        kb.idle(600)
        kb.layOut()
    }

    /** Taps [digits] on the strip's numbers. */
    private fun tapNumbers(digits: String) {
        val margin = 10 * density
        for (c in digits) {
            val i = KeySets.STRIP_NUMBERS.indexOf(c)
            val x = margin + (i + 0.5f) * (1176 - 2 * margin) / KeySets.STRIP_NUMBERS.length
            kb.touch(MotionEvent.ACTION_DOWN, x, stripY())
            kb.touch(MotionEvent.ACTION_UP, x, stripY())
            kb.idle(30)
        }
    }

    /** Runs [test] on the strip as normal, then compact. */
    private fun bothSizes(test: () -> Unit) {
        for (compact in listOf(false, true)) {
            kb.view.compact = compact
            test()
        }
    }

    @Test
    fun aSwipeDownMidSentenceOpensThem() = bothSizes {
        val field = stripField()
        kb.strip("meet")
        kb.service.onSpace()
        kb.strip("at")
        swipe(0, 50)
        assertTrue(numbers)
        swipe(60, 0) // space, before any number
        assertTrue("a space before any number keeps them", numbers)
        assertEquals("meet at ", field.toString())
    }

    @Test
    fun theyStayForTheNumberAndGoOnSpace() = bothSizes {
        val field = stripField()
        swipe(0, 50)
        tapNumbers("5:30")
        assertEquals("5:30", field.toString())
        assertTrue(numbers)
        swipe(60, 0)
        assertFalse("space goes back to letters", numbers)
        assertEquals("5:30 ", field.toString())
    }

    @Test
    fun aSwipeLeftDeletesAndKeepsThem() = bothSizes {
        val field = stripField()
        swipe(0, 50)
        tapNumbers("12/25")
        assertEquals("12/25", field.toString())
        swipe(-60, 0)
        assertTrue(numbers)
        assertEquals("the number as one word", "", field.toString())
    }

    @Test
    fun aSecondSwipeDownGoesBackToLetters() = bothSizes {
        stripField()
        swipe(0, 50)
        assertTrue(numbers)
        swipe(0, 50)
        assertFalse("down", numbers)
        swipe(0, 50)
        assertTrue("down again", numbers)
    }

    @Test
    fun aSwipeSlidBackDoesNothing() = bothSizes {
        val field = stripField()
        kb.strip("meet")
        assertEquals("meet", field.toString())
        val bar = kb.bar()
        for ((dx, dy) in listOf(0 to 50, 0 to -50, 60 to 0)) {
            swipe(dx, dy, back = true)
            assertFalse(numbers)
            assertFalse(kb.view.isFull)
            assertEquals("slid back ($dx, $dy)", "meet", field.toString())
            assertEquals("slid back ($dx, $dy)", bar, kb.bar())
        }
        // A swipe left deletes as soon as it is one, so sliding back is too
        // late: the word is offered back instead.
        swipe(-60, 0, back = true)
        assertEquals("", field.toString())
        assertEquals("UNDO", kb.barIcon())
        assertEquals("meet", kb.bar()[0])
    }

    @Test
    fun aNewFieldStartsWithLetters() = bothSizes {
        stripField()
        swipe(0, 50)
        val field = stripField()
        assertFalse(numbers)
        swipe(0, 50)
        tapNumbers("0:")
        assertEquals("0:", field.toString())
    }

    @Test
    fun holdingANumberTypesIt() = bothSizes {
        val field = stripField()
        swipe(0, 50)
        kb.touch(MotionEvent.ACTION_DOWN, 588f, stripY())
        kb.idle(500)
        assertNull("no magnifier over numbers", KeylineView::class.java.getDeclaredField("magnifier").apply { isAccessible = true }.get(kb.view))
        kb.touch(MotionEvent.ACTION_UP, 588f, stripY())
        assertEquals("8", field.toString())
    }

    @Test
    fun theSymbolsAndBackShowLetters() = bothSizes {
        stripField()
        swipe(0, 50)
        kb.view.setSymbols(true)
        kb.view.setSymbols(false)
        kb.layOut()
        assertFalse(numbers)
    }

    @Test
    fun aSecondThumbSettlesTheFirstAsANumber() = bothSizes {
        val field = stripField()
        swipe(0, 50)
        val y = stripY()
        kb.touch(MotionEvent.ACTION_DOWN, 300f, y)
        val ids = arrayOf(MotionEvent.PointerProperties().apply { id = 0 }, MotionEvent.PointerProperties().apply { id = 1 })
        val at = arrayOf(
            MotionEvent.PointerCoords().apply { x = 300f; this.y = y },
            MotionEvent.PointerCoords().apply { x = 900f; this.y = y },
        )
        val second = MotionEvent.obtain(0, 1, MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 2, ids, at, 0, 0, 1f, 1f, 0, 0, 0, 0)
        kb.view.dispatchTouchEvent(second)
        second.recycle()
        kb.touch(MotionEvent.ACTION_CANCEL, 0f, 0f)
        assertEquals("'$field'", 1, field.toString().length)
        assertTrue(field.toString().last().isDigit())
    }

    @Test
    fun aSwipeUpFromLettersOpensTheFullKeyboard() = bothSizes {
        stripField()
        swipe(0, -50)
        kb.idle(1500)
        assertTrue(kb.view.isFull)
    }

    /** Swipes down from a key of the full keyboard to go back to the strip. */
    private fun swipeDownFromFull() {
        kb.layOut()
        val layout = KeylineView::class.java.getDeclaredField("layout").apply { isAccessible = true }.get(kb.view) as KeyLayout
        val key = layout.keys.first { it.rect.centerX() < 588f }
        val x = key.rect.centerX()
        val y = kb.view.barHeight + key.rect.centerY()
        kb.touch(MotionEvent.ACTION_DOWN, x, y)
        for (k in 1..6) kb.touch(MotionEvent.ACTION_MOVE, x, y + 80 * density * k / 6)
        kb.touch(MotionEvent.ACTION_UP, x, y + 80 * density)
        kb.idle(1500)
        kb.layOut()
    }

    @Test
    fun aSwipeUpFromNumbersOpensFullAndDownReturnsToLetters() = bothSizes {
        stripField()
        swipe(0, 50)
        assertTrue(numbers)
        swipe(0, -50)
        kb.idle(1500)
        assertTrue("up from numbers opens the full keyboard", kb.view.isFull)
        assertFalse("numbers are put away", numbers)
        swipeDownFromFull()
        assertFalse("full goes back to the strip", kb.view.isFull)
        assertFalse("and lands on letters", numbers)
    }
}
