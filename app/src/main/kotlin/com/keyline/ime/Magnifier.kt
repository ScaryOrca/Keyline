package com.keyline.ime

import android.graphics.Canvas
import android.view.View
import com.keyline.engine.LanguageModel
import com.keyline.engine.Layout
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The strip held by [owner]: two rows over the top bar, to slide along and pick
 * from. Letters, and up in the see-through band the marks above them, nine of
 * each around the pick.
 *
 * The finger's movement steps through them: sideways along the row, and up
 * about a row's height to the marks (back down for letters). Sideways, the pick
 * isn't tied to the spot under the finger: reaching the screen's edge always
 * reaches the last option on that side, however near the edge the hold began
 * (see [steps]). It scrolls to keep the pick in view.
 */
internal class Magnifier(
    private val view: View,
    private val look: Look,
    val owner: Pointer,
    /** The letter held. */
    held: Int,
    /** A letter of the language's own, after its plain one, and the mark above it. */
    extra: Pair<Char, String>?,
) {
    /** The letters to pick from, in strip order, and the marks above them. */
    private val letters: String
    private val marks: List<String>

    init {
        val letters = StringBuilder()
        val marks = ArrayList<String>()
        for (rank in 0 until Layout.LETTERS) {
            val letter = Layout.atRank(rank)
            letters.append('a' + letter)
            marks += KeySets.MARKS[rank]
            if (extra != null && LanguageModel.letterOf(extra.first) == letter) {
                letters.append(extra.first)
                marks += extra.second
            }
        }
        this.letters = letters.toString()
        this.marks = marks
    }

    /** The place in the row of the letter held. */
    private val start = letters.indexOf('a' + held)
    private val last = letters.length - 1

    private val pen = look.pen
    private val paint = pen.paint
    private val colors get() = look.colors
    private val height = look.sizes.bar

    /** The pick's place along the strip. */
    private var rank = start

    /** Which row the finger is on: the marks, or the letters. */
    private var onMarks = false

    /** The mark picked, if the finger is on the marks; and the letter. */
    val mark: String? get() = if (onMarks) marks[rank] else null
    val letter: Char get() = letters[rank]

    /** Follows the finger. */
    fun update() {
        val margin = pen.dp(12)
        val rank = if (owner.dx >= 0) {
            start + steps(owner.dx, max(1f, view.width - margin - owner.downX), last - start)
        } else {
            start - steps(-owner.dx, max(1f, owner.downX - margin), start)
        }.coerceIn(0, last)
        val onMarks = owner.dy < -height * 0.6f
        if (rank == this.rank && onMarks == this.onMarks) return
        this.rank = rank
        this.onMarks = onMarks
        view.invalidate()
    }

    /**
     * How many options a move of [d] goes past, when [room] is the space to the
     * screen's edge and [remaining] the options left that way.
     *
     * Steady steps near the finger. If they wouldn't reach the last option by the
     * edge, they cover only the first 60% of the room, and the options left are
     * spread evenly over the rest, so the edge still reaches the end. A step
     * needs 60% of its distance before it counts.
     */
    private fun steps(d: Float, room: Float, remaining: Int): Int {
        if (remaining <= 0) return 0
        val step = pen.dp(38)
        if (room >= remaining * step) return min(remaining, floor(d / step + 0.4f).toInt())
        val near = min(remaining - 1, floor(room * 0.6f / step).toInt())
        val nearRoom = near * step
        if (d <= nearRoom) return floor(d / step + 0.4f).toInt()
        val far = (room - nearRoom) / (remaining - near)
        return min(remaining, near + floor((d - nearRoom) / far + 0.4f).toInt())
    }

    /** The row the finger is on is bright, with its pick in the accent color; the other is dimmed. */
    fun draw(c: Canvas, upper: Boolean) {
        val width = view.width.toFloat()
        paint.color = blend(colors.bar, 0xFF000000.toInt(), 0.25f)
        c.drawRect(0f, -height, width, 0f, paint)
        paint.color = colors.bar
        c.drawRect(0f, 0f, width, height, paint)
        drawRow(c, -height, onMarks) { marks[it] }
        drawRow(c, 0f, !onMarks) { if (upper) letters[it].uppercase() else letters[it].toString() }
    }

    private fun drawRow(c: Canvas, top: Float, active: Boolean, label: (Int) -> String) {
        val slot = view.width / SLOTS.toFloat()
        val first = rank.coerceIn(SLOTS / 2, last - SLOTS / 2) - SLOTS / 2
        paint.textSize = pen.sp(if (active) 20 else 16)
        for (s in 0 until SLOTS) {
            val x = slot * s + slot / 2f
            if (active && first + s == rank) {
                paint.color = colors.accent
                c.drawRect(x - slot / 2f, top, x + slot / 2f, top + height, paint)
                paint.color = colors.accentText
            } else {
                paint.color = if (active) colors.text else colors.textDim
                paint.alpha = if (active) 255 else 170
            }
            pen.centered(c, label(first + s), x, top + height / 2f)
            paint.alpha = 255
        }
    }

    private companion object {
        /** How many options show at once. */
        const val SLOTS = 9
    }
}
