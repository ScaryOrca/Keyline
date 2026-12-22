package com.keyline.ime

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import com.keyline.engine.Layout

/** The one line of letters, or of numbers in their place. */
internal class Strip(private val view: View, private val look: Look, private val lean: Lean) {
    private val pen = look.pen
    private val paint = pen.paint
    private val colors get() = look.colors

    /** The language typed: its letters, and the marks above them. */
    var language = Language.ENGLISH

    /** Where it is; empty when another keyboard is showing. */
    val area = RectF()

    /** Numbers show, not letters. */
    var numbers = false
        private set

    /** A change between letters and numbers, sliding: when it began, and whether the line moves down. */
    private class Change(val at: Long, val down: Boolean)

    private var change: Change? = null

    /**
     * Shows numbers or letters. With [down] given, the new line slides in that way
     * (down: from above) as the old one leaves, unless the phone has animations off.
     */
    fun showNumbers(on: Boolean, down: Boolean? = null) {
        if (on == numbers) return
        numbers = on
        numbersUsed = false
        change = if (down != null && ValueAnimator.areAnimatorsEnabled()) Change(SystemClock.uptimeMillis(), down) else null
        view.invalidate()
    }

    /** One of the numbers has been typed since they opened: a space then goes back to letters. */
    var numbersUsed = false

    /** Positions of the current word's taps, in key widths. */
    var tapMarks: List<Float> = emptyList()

    /**
     * Room kept at each end, so the first and last letters aren't against the
     * edge. Taps out there still count, as the nearest end.
     */
    private val margin = pen.dp(10)

    /** Pixel x to key widths, and back. */
    fun toKeys(px: Float): Float =
        ((px - margin) / (view.width - 2 * margin) * Layout.WIDTH).coerceIn(0f, Layout.WIDTH)

    /** The place in [KeySets.STRIP_NUMBERS] at pixel x: each is as wide as the next. */
    private fun numberAt(px: Float): Int =
        ((px - margin) / numberWidth).toInt().coerceIn(KeySets.STRIP_NUMBERS.indices)

    private val numberWidth get() = (view.width - 2 * margin) / KeySets.STRIP_NUMBERS.length

    /** The number or mark at pixel x. */
    fun number(px: Float): String = KeySets.STRIP_NUMBERS[numberAt(px)].toString()

    private fun toPx(keys: Float): Float = margin + keys / Layout.WIDTH * (view.width - 2 * margin)

    /** Draws it, letters in capitals if [upper], with the one under finger [tapping] lit. */
    fun draw(c: Canvas, upper: Boolean, tapping: Pointer?) {
        val s = area
        paint.color = colors.strip
        c.drawRect(s, paint)
        val change = change
        val t = if (change == null) 1f else view.progress(SystemClock.uptimeMillis() - change.at, SLIDE_MS)
        if (change == null || t >= 1f) {
            this.change = null
            drawLine(c, numbers, upper, tapping)
            return
        }
        // Quick at first, settling at the end.
        val e = 1f - (1f - t) * (1f - t) * (1f - t)
        val d = pen.dp(SLIDE_DP) * if (change.down) 1 else -1
        c.save()
        c.clipRect(s)
        faded(c, 1f - e, e * d) { drawLine(c, !numbers, upper, null) }
        faded(c, e, (e - 1f) * d) { drawLine(c, numbers, upper, tapping) }
        c.restore()
    }

    private fun drawLine(c: Canvas, numbers: Boolean, upper: Boolean, tapping: Pointer?) {
        if (numbers) drawNumbers(c, tapping) else drawLetters(c, upper, tapping)
    }

    /** Draws with [draw] at [alpha], moved down by [dy]. */
    private inline fun faded(c: Canvas, alpha: Float, dy: Float, draw: () -> Unit) {
        c.saveLayerAlpha(area, (255 * alpha).toInt())
        c.translate(0f, dy)
        draw()
        c.restore()
    }

    /** One line, spread evenly: the digits bright, the marks as the lower letters are. */
    private fun drawNumbers(c: Canvas, tapping: Pointer?) {
        val pressed = if (tapping == null) -1 else numberAt(tapping.downX)
        val y = area.centerY()
        paint.textSize = pen.sp(22)
        KeySets.STRIP_NUMBERS.forEachIndexed { i, number ->
            paint.color = if (i == pressed) colors.accent else if (number.isDigit()) colors.text else colors.rows[2]
            paint.typeface = if (i == pressed) pen.medium else pen.regular
            val x = margin + (i + 0.5f) * numberWidth
            pen.centered(c, number.toString(), x + lean.at(x, y), y)
        }
        paint.typeface = pen.regular
    }

    private fun drawLetters(c: Canvas, upper: Boolean, tapping: Pointer?) {
        val s = area
        // Small marks along the top, each above the letter whose magnifier slot holds it,
        // to show where to hold for them. Only a guide: a tap there types a letter.
        paint.textSize = pen.sp(11)
        paint.color = blend(colors.strip, colors.textDim, 0.6f)
        // As much room above them as the strip keeps at its sides.
        val marksY = s.top + margin + pen.dp(4)
        val layout = language.layout
        language.marks.forEachIndexed { rank, mark ->
            pen.centered(c, mark, toPx(layout.x(layout.atRank(rank))), marksY)
        }

        // One line of letters. Each keeps its QWERTY row as a small stagger, about a
        // third of a letter, and a color (light at the top, toward the accent at
        // the bottom), to help find it without reading as three rows.
        // Centered between the marks above and the tap dots below.
        val middle = (marksY + pen.dp(5) + s.bottom - pen.dp(10.5f)) / 2f
        val pressed = if (tapping == null) -1 else layout.nearest(toKeys(tapping.downX))
        paint.textSize = pen.sp(19)
        for (letter in 0 until layout.size) {
            val row = layout.row(letter)
            if (letter == pressed) {
                paint.color = colors.accent
                paint.typeface = pen.medium
            } else {
                paint.color = colors.rows[row]
            }
            val x = toPx(layout.x(letter))
            val y = middle + (row - 1) * pen.dp(6.5f)
            val text = layout.char(letter).toString()
            pen.centered(c, if (upper) text.uppercase() else text, x + lean.at(x, y), y)
            paint.typeface = pen.regular
        }

        // Where this word's taps landed, as dots along the bottom.
        paint.color = colors.accent
        tapMarks.forEachIndexed { i, x ->
            paint.alpha = 90 + 165 * (i + 1) / tapMarks.size
            c.drawCircle(toPx(x), s.bottom - pen.dp(7), pen.dp(3.5f), paint)
        }
        paint.alpha = 255
    }

    private companion object {
        /** How long letters and numbers take to swap, and how far they move. */
        const val SLIDE_MS = 160L
        const val SLIDE_DP = 28f
    }
}
