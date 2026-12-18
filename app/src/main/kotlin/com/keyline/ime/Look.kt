package com.keyline.ime

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewConfiguration

/** What the keyboard's parts share: what they are drawn with, and how big things are. */
internal class Look(context: Context) {
    val pen = Pen(context)
    val colors = KeylineColors(context)
    val icons = KeyIcons(pen)
    val sizes = Sizes(context, pen)
}

internal class Sizes(context: Context, pen: Pen) {
    /** The suggestion bar, and the bars that take its place. */
    val bar = pen.dp(44)

    /** A key at the end of the compact layout's top bar. */
    val barKey = pen.dp(50)

    /** Rows of the full keyboard, and of symbols, so they are as tall as each other. */
    val row = pen.dp(55)
    val bottomRow = pen.dp(54)
    val numberRow = pen.dp(56)
    val gap = pen.dp(5)

    /**
     * A see-through band on top of the view, above the keyboard itself, where the
     * magnifier's marks row is drawn and popups reach. The service keeps the app
     * laid out as if it weren't there, and lets touches through it. Everything
     * else is drawn and measured from the keyboard's top, below it.
     */
    val band = bar.toInt()

    /** How far a finger goes before it is a drag, and before it is a swipe. */
    val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    val swipe = pen.dp(36)
}

/** The tick of a key pressed. */
internal fun View.click() {
    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
}

/** The bump of something held long enough. */
internal fun View.bump() {
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}

/** [t] of [length] milliseconds as 0 to 1, asking for another frame until 1. */
internal fun View.progress(t: Long, length: Long): Float {
    if (t < length) postInvalidateOnAnimation()
    return (t / length.toFloat()).coerceIn(0f, 1f)
}
