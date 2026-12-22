package com.keyline.ime

import android.animation.ValueAnimator
import android.view.MotionEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The slide between the strip's letters and numbers: numbers slide in from
 * above on a swipe down and letters from below on a swipe up, the new line
 * works at once, and with animations off in the phone's settings it just
 * swaps.
 */
@RunWith(RobolectricTestRunner::class)
class NumberSlideTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    @After
    fun animationsBackOn() = setAnimatorScale(1f)

    private val strip get() = KeylineView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(kb.view) as Strip
    private val density get() = kb.app.resources.displayMetrics.density

    /** The slide under way, or null: (when it began, whether it moves down). */
    private fun slide(): Pair<Long, Boolean>? {
        val change = Strip::class.java.getDeclaredField("change").apply { isAccessible = true }.get(strip) ?: return null
        fun field(name: String) = change.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(change)
        return field("at") as Long to field("down") as Boolean
    }

    private fun stripY() = kb.view.barHeight + strip.area.centerY()

    /** A swipe on the strip by [dy] dp, without waiting after it. */
    private fun swipe(dy: Int) {
        val y = stripY()
        kb.touch(MotionEvent.ACTION_DOWN, 588f, y)
        for (k in 1..6) kb.touch(MotionEvent.ACTION_MOVE, 588f, y + dy * density * k / 6)
        kb.touch(MotionEvent.ACTION_UP, 588f, y + dy * density)
    }

    private fun setAnimatorScale(scale: Float) {
        ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.java).apply { isAccessible = true }.invoke(null, scale)
    }

    private fun stripField(): RunningKeyboard.Field {
        val field = kb.field(full = false)
        kb.layOut()
        kb.idle(600)
        return field
    }

    @Test
    fun numbersSlideDownAndLettersSlideUp() {
        stripField()
        swipe(50)
        assertTrue(strip.numbers)
        assertEquals("down", true, slide()?.second)
        kb.idle(400) // past the slide
        swipe(-50)
        assertFalse(strip.numbers)
        assertEquals("up", false, slide()?.second)
    }

    @Test
    fun theNewLineWorksMidSlide() {
        val field = stripField()
        swipe(50)
        kb.idle(40)
        assertNotNull("still sliding", slide())
        val margin = 10 * density
        val i = KeySets.STRIP_NUMBERS.indexOf('5')
        val x = margin + (i + 0.5f) * (1176 - 2 * margin) / KeySets.STRIP_NUMBERS.length
        kb.touch(MotionEvent.ACTION_DOWN, x, stripY())
        kb.touch(MotionEvent.ACTION_UP, x, stripY())
        assertEquals("5", field.toString())
    }

    @Test
    fun withAnimationsOffItJustSwaps() {
        stripField()
        setAnimatorScale(0f)
        swipe(50)
        assertTrue(strip.numbers)
        assertNull(slide())
    }
}
