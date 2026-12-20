package com.keyline.ime

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.max

/** The suggestions over the strip and the full keyboard, scrolled sideways. */
internal class SuggestionBar(private val view: View, private val look: Look) {
    private val pen = look.pen
    private val paint = pen.paint
    private val stroke = pen.stroke
    private val colors get() = look.colors
    private val icons = look.icons
    private val fade = Paint()

    /** Where it is; empty when another bar is in its place. */
    val area = RectF()
    val scroll = Scroll(view)

    private var items = emptyArray<String>()

    /** The item boxed and bold, or -1. */
    private var highlighted = -1

    /** Narrowest an item may be: the bar's width over this. */
    private var slots = 3

    /** What the first item is, if not a word to type: a copy to paste, or text deleted to put back. */
    enum class Icon { CLIPBOARD, UNDO, PENCIL }

    private var icon: Icon? = null

    /** Each item's span along the bar, from its start, and their whole width. */
    private var starts = FloatArray(0)
    private var ends = FloatArray(0)
    private var width = 0f

    val maxScroll get() = max(0f, width - area.width())

    /** See [KeylineView.setSuggestions]. */
    fun show(items: Array<String>, highlight: Int, slots: Int, icon: Icon?) {
        this.items = items.clone()
        this.highlighted = highlight
        this.slots = max(1, slots)
        this.icon = icon
        scroll.reset()
        layout()
        view.invalidate()
    }

    /** Places the items along the bar. */
    fun layout() {
        val n = items.size
        starts = FloatArray(n)
        ends = FloatArray(n)
        val room = area.width()
        if (room <= 0) return
        paint.textSize = pen.sp(17)
        val widths = FloatArray(n) { i ->
            if (items[i].isEmpty()) return@FloatArray 0f
            paint.typeface = if (i == highlighted) pen.medium else pen.regular
            max(room / slots, paint.measureText(items[i]) + pen.dp(28) + if (i == 0 && icon != null) pen.dp(26) else 0f)
        }
        paint.typeface = pen.regular
        // Share out any room left, so a short list still fills the bar.
        val total = widths.fold(0f, Float::plus)
        val count = widths.count { it > 0 }
        val extra = if (total < room && count > 0) (room - total) / count else 0f
        var x = 0f
        for (i in 0 until n) {
            starts[i] = x
            if (widths[i] > 0) x += widths[i] + extra
            ends[i] = x
        }
        width = x
    }

    /** The item under screen x, or -1. */
    fun at(screenX: Float): Int {
        val x = screenX - area.left + scroll.position
        return items.indices.indexOfFirst { x >= starts[it] && x < ends[it] && items[it].isNotEmpty() }
    }

    fun draw(c: Canvas) {
        paint.color = colors.bar
        c.drawRect(area, paint)
        if (items.isEmpty()) return
        c.save()
        c.clipRect(area)
        paint.textSize = pen.sp(17)
        for (i in items.indices) {
            val left = area.left + starts[i] - scroll.position
            val right = area.left + ends[i] - scroll.position
            if (items[i].isEmpty() || right < area.left || left > area.right) continue
            drawItem(c, i, left, right)
        }
        paint.typeface = pen.regular

        // Fade the edges where there is more to scroll to.
        val clear = colors.bar and 0x00FFFFFF
        if (scroll.position < maxScroll - 1) fadeEdge(c, area.right - pen.dp(28), clear, colors.bar)
        if (scroll.position > 1) fadeEdge(c, area.left, colors.bar, clear)
        c.restore()
    }

    private fun drawItem(c: Canvas, i: Int, left: Float, right: Float) {
        val x = (left + right) / 2f
        val y = area.centerY()
        val best = i == highlighted
        paint.typeface = if (best) pen.medium else pen.regular
        if (best) {
            // What space will type sits in a box.
            paint.color = colors.tonal
            c.drawRect(left, area.top, right, area.bottom, paint)
            paint.color = colors.tonalText
        } else {
            paint.color = if (slots > 3) colors.text else colors.textDim
        }
        val icon = icon.takeIf { i == 0 }
        if (icon != null) {
            // The icon, then the text.
            val shown = pen.ellipsize(items[i], area.width() - pen.dp(60))
            val cx = x + pen.dp(13)
            paint.color = colors.text
            pen.centered(c, shown, cx, y + pen.dp(0.5f))
            stroke.color = colors.textDim
            val iconX = cx - paint.measureText(shown) / 2f - pen.dp(16)
            when (icon) {
                Icon.CLIPBOARD -> icons.clipboard(c, iconX, y, pen.dp(8), colors.bar)
                Icon.UNDO -> icons.undo(c, iconX, y, pen.dp(7))
                Icon.PENCIL -> icons.pencil(c, iconX, y, pen.dp(6.5f))
            }
            stroke.color = colors.text
        } else {
            pen.centered(c, pen.ellipsize(items[i], area.width() - pen.dp(28)), x, y + pen.dp(0.5f))
        }
    }

    private fun fadeEdge(c: Canvas, left: Float, from: Int, to: Int) {
        val right = left + pen.dp(28)
        fade.shader = LinearGradient(left, 0f, right, 0f, from, to, Shader.TileMode.CLAMP)
        c.drawRect(left, area.top, right, area.bottom, fade)
    }
}
