package com.keyline.ime

import android.content.Context
import android.view.View
import android.view.ViewConfiguration

/** What the keyboard's parts share: what they are drawn with, and how big things are. */
internal class Look(context: Context) {
    val pen = Pen(context)

    /** Changes as the theme does: don't keep it. */
    var colors = KeylineColors.of(context)
    val icons = KeyIcons(pen)
    val sizes = Sizes(context, pen)
}

/** How tall the keys and the strip are, against the usual. Saved by name. */
internal enum class KeyHeight(val scale: Float) { SHORT(0.86f), NORMAL(1f), TALL(1.14f), TALLER(1.28f) }

internal class Sizes(context: Context, pen: Pen) {
    private val scale = Prefs.height(context).scale

    /** The suggestion bar, and the bars that take its place. */
    val bar = pen.dp(44)

    /** A key at the end of the compact layout's top bar. */
    val barKey = pen.dp(50)

    /** Rows of the full keyboard, and of symbols, so they are as tall as each other. */
    val row = pen.dp(55) * scale
    val bottomRow = pen.dp(54) * scale
    val numberRow = pen.dp(56) * scale

    /**
     * The strip. Compact's is shorter: the letters sit in one narrow band, and
     * with no bottom row the whole keyboard can be smaller.
     */
    val strip = pen.dp(76) * scale
    val compactStrip = pen.dp(68) * scale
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

/** [t] of [length] milliseconds as 0 to 1, asking for another frame until 1. */
internal fun View.progress(t: Long, length: Long): Float {
    if (t < length) postInvalidateOnAnimation()
    return (t / length.toFloat()).coerceIn(0f, 1f)
}
