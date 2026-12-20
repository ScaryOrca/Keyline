package com.keyline.ime

import android.graphics.Canvas
import android.graphics.PointF
import android.graphics.RectF
import android.view.View
import kotlin.math.max

/**
 * Emoji search, opened from the magnifier on the emoji tabs: the query on top,
 * the emoji found in a row under it (recent ones before anything is typed), and
 * letter keys to type with. What's typed goes into the query, not the app.
 */
internal class EmojiSearch(private val view: View, private val look: Look, data: Lazy<EmojiData>) {
    private val pen = look.pen
    private val paint = pen.paint
    private val stroke = pen.stroke
    private val colors get() = look.colors
    private val data by data

    val barArea = RectF()
    val resultsArea = RectF()
    val scroll = Scroll(view)

    private val query = StringBuilder()
    private var results = emptyArray<String>()
    private val cell = pen.dp(46)

    val isBlank get() = query.isBlank()

    /** What to say when there is nothing to show. */
    val emptyNote get() = if (isBlank) RECENT_NOTE else NONE_NOTE

    private val maxScroll get() = max(0f, results.size * cell + pen.dp(8) - resultsArea.width())

    /** Places the query's bar, and the results under it. Returns their bottom. */
    fun layout(w: Int): Float {
        val h = look.sizes.bar
        barArea.set(0f, 0f, w.toFloat(), h)
        resultsArea.set(0f, h, w.toFloat(), 2 * h)
        return 2 * h
    }

    fun clear() = edit { setLength(0) }

    fun type(text: String) = edit { append(text) }

    /** One between words. */
    fun space() {
        if (query.isNotEmpty() && !query.endsWith(' ')) type(" ")
    }

    fun backspace() {
        if (query.isNotEmpty()) edit { setLength(length - 1) }
    }

    fun deleteWord() = edit { setLength(trimEnd(' ').dropLastWhile { it != ' ' }.length) }

    private inline fun edit(change: StringBuilder.() -> Unit) {
        query.change()
        update()
    }

    /** Finds what the query asks for; before one is typed, recent emoji. */
    fun update() {
        results = if (isBlank) data.items(view.context, 0) else find()
        scroll.reset()
        view.invalidate()
    }

    /** Every emoji the query finds. */
    fun find(): Array<String> = data.search(view.context, query.toString())

    /** A tap on the query's bar: × clears it. Returns true for ←, back. */
    fun tapBar(x: Float): Boolean {
        if (isOnBack(barArea, x)) return true
        if (query.isNotEmpty() && x > barArea.right - pen.dp(48)) {
            view.click()
            clear()
        }
        return false
    }

    /** Whether x is on a bar's ←. */
    fun isOnBack(bar: RectF, x: Float) = x < bar.left + pen.dp(48)

    fun drag(p: Pointer) = scroll.drag(p, maxScroll, look.sizes.touchSlop)

    /** The finger let go, at [speed]: carries on, or returns the emoji tapped. */
    fun release(p: Pointer, speed: PointF?): String? {
        if (!p.scrolling) return results.getOrNull(resultAt(p.downX))
        scroll.fling(speed, maxScroll)
        return null
    }

    private fun resultAt(x: Float): Int {
        val along = x - resultsArea.left - pen.dp(4) + scroll.position
        return if (along < 0) -1 else (along / cell).toInt()
    }

    /** The query and its results, the one under finger [held] lit. */
    fun draw(c: Canvas, held: Pointer?) {
        drawBar(c, barArea, typing = true)
        paint.color = colors.bandLight
        c.drawRect(resultsArea, paint)
        if (results.isEmpty()) {
            pen.note(c, emptyNote, resultsArea.centerX(), resultsArea.centerY(), colors.textDim)
        } else {
            drawResults(c, held)
        }
    }

    /**
     * The query bar: ← back to the tabs, the query (or a hint) with a caret while
     * typing, and × to clear it.
     */
    fun drawBar(c: Canvas, b: RectF, typing: Boolean) {
        val y = b.centerY()
        paint.color = colors.bar
        c.drawRect(b, paint)
        stroke.color = colors.text
        pen.roundLines(true)
        look.icons.back(c, b.left + pen.dp(24), y)
        paint.textSize = pen.sp(17)
        val x = b.left + pen.dp(48)
        paint.color = if (query.isEmpty()) colors.textDim else colors.text
        pen.fromLeft(c, if (query.isEmpty()) "Search emoji" else query.toString(), x, y)
        if (typing) {
            val caret = x + paint.measureText(query.toString()) + pen.dp(1.5f)
            paint.color = colors.accent
            c.drawRect(caret, y - pen.dp(10), caret + pen.dp(1.5f), y + pen.dp(10), paint)
            if (query.isNotEmpty()) {
                stroke.color = colors.textDim
                look.icons.clear(c, b.right - pen.dp(24), y)
            }
        }
        stroke.color = colors.text
        pen.roundLines(false)
    }

    /** The results in a row, scrolled sideways. */
    private fun drawResults(c: Canvas, held: Pointer?) {
        val a = resultsArea
        c.save()
        c.clipRect(a)
        val pressed = if (held == null) -1 else resultAt(held.downX)
        paint.textSize = pen.sp(26)
        val first = max(0, ((scroll.position - pen.dp(4)) / cell).toInt())
        for (i in first until results.size) {
            val l = a.left + pen.dp(4) + i * cell - scroll.position
            if (l > a.right) break
            if (i == pressed) {
                paint.color = colors.key
                c.drawRect(l, a.top, l + cell, a.bottom, paint)
            }
            paint.color = colors.text // color emoji ignore it
            pen.centered(c, results[i], l + cell / 2f, a.centerY())
        }
        c.restore()
    }

    companion object {
        const val RECENT_NOTE = "Emoji you use will show here"
        const val NONE_NOTE = "No emoji found"
    }
}
