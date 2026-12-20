package com.keyline.ime

import android.graphics.Canvas
import android.graphics.PointF
import android.graphics.RectF
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * The clipboard: a bar over the symbols with the latest copy, and a panel in the
 * emoji panel's place listing its history.
 */
internal class ClipPanel(private val view: View, private val look: Look) {
    private val pen = look.pen
    private val paint = pen.paint
    private val stroke = pen.stroke
    private val colors get() = look.colors

    /** The bar over the symbols; the panel's own title, and its list. */
    val barArea = RectF()
    val titleArea = RectF()
    val listArea = RectF()
    val scroll = Scroll(view, vertical = true)

    var history: ClipHistory? = null

    /** Shows links as they will be pasted, without their tracking. */
    var cleanLinks = false

    /** What the list shows. */
    private var items: List<ClipHistory.Item> = emptyList()

    /** The copy whose choices were last opened. */
    private var chosen: ClipHistory.Item? = null
    private val rowHeight = pen.dp(56)

    private val maxScroll get() = max(0f, items.size * rowHeight - listArea.height())

    fun layoutBar(w: Int) = barArea.set(0f, 0f, w.toFloat(), look.sizes.bar)

    /** Places the title and, under it, a list [height] tall. */
    fun layout(w: Int, height: Float) {
        val top = look.sizes.bar
        titleArea.set(0f, 0f, w.toFloat(), top)
        listArea.set(0f, top, w.toFloat(), top + height)
    }

    /** The copy a tap on the bar pastes, or null if it opens the panel. */
    fun tapBar(x: Float): ClipHistory.Item? = if (x < barArea.left + pen.dp(56)) null else latest()

    private fun latest(): ClipHistory.Item? = history?.latest(System.currentTimeMillis())

    /** Lists the copies, from the top. */
    fun open() {
        scroll.reset()
        refresh()
    }

    private fun refresh() {
        items = history?.items(System.currentTimeMillis())?.toList().orEmpty()
        scroll.position = min(scroll.position, maxScroll)
        view.invalidate()
    }

    private fun indexAt(x: Float, y: Float): Int {
        if (!listArea.contains(x, y)) return -1
        return ((y - listArea.top + scroll.position) / rowHeight).toInt()
    }

    /** Held on a copy: pin (or unpin) it, or delete it. */
    fun openChoices(p: Pointer, popups: Popups) {
        if (p.cancelled || p.scrolling) return
        val i = indexAt(p.downX, p.downY)
        val item = items.getOrNull(i) ?: return
        val t = listArea.top + i * rowHeight - scroll.position
        val anchor = RectF(p.downX - pen.dp(1), max(listArea.top, t), p.downX + pen.dp(1), t + rowHeight)
        val choices = listOf(if (item.pinned) "Unpin" else "Pin", "Delete")
        chosen = item
        popups.open(Popups.Kind.CLIP, p, choices, 0, anchor, cell = pen.dp(84)) { choice ->
            history?.run {
                if (choice == 0) setPinned(item, !item.pinned) else remove(item)
                save()
            }
            refresh()
        }
    }

    fun drag(p: Pointer) = scroll.drag(p, maxScroll, look.sizes.touchSlop)

    /** The finger let go, at [speed]: carries on, or returns the copy tapped. */
    fun release(p: Pointer, speed: PointF?): ClipHistory.Item? {
        if (!p.scrolling) return items.getOrNull(indexAt(p.downX, p.downY))
        scroll.fling(speed, maxScroll)
        return null
    }

    /**
     * The symbols bar, in the suggestion bar's place, so switching from letters
     * moves nothing: the clipboard icon, then the latest copy, to paste.
     */
    fun drawBar(c: Canvas) {
        val b = barArea
        paint.color = colors.bar
        c.drawRect(b, paint)
        stroke.color = colors.textDim
        look.icons.clipboard(c, b.left + pen.dp(28), b.centerY(), pen.dp(9), colors.bar)
        stroke.color = colors.text
        val latest = latest() ?: return
        paint.textSize = pen.sp(16)
        paint.color = colors.text
        val x = b.left + pen.dp(56)
        pen.fromLeft(c, pen.ellipsize(oneLine(latest.text), b.right - x - pen.dp(16)), x, b.centerY())
    }

    /**
     * The panel: ← and its name on top, the copies listed, newest first. The one
     * under finger [held] is lit, or the one with its choices open, if [choosing].
     */
    fun draw(c: Canvas, held: Pointer?, choosing: Boolean) {
        val t = titleArea
        paint.color = colors.bar
        c.drawRect(t, paint)
        stroke.color = colors.text
        pen.roundLines(true)
        look.icons.back(c, t.left + pen.dp(24), t.centerY())
        pen.roundLines(false)
        paint.textSize = pen.sp(17)
        paint.color = colors.text
        pen.fromLeft(c, "Clipboard", t.left + pen.dp(48), t.centerY())
        paint.textSize = pen.sp(13)
        paint.color = colors.textDim
        pen.toRight(c, "Hold to pin or delete", t.right - pen.dp(16), t.centerY())

        val g = listArea
        paint.color = colors.bandLight
        c.drawRect(g, paint)
        if (items.isEmpty()) {
            pen.note(c, "Text you copy will show here", g.centerX(), g.centerY(), colors.textDim)
            return
        }
        c.save()
        c.clipRect(g)
        val pressed = if (held == null) -1 else indexAt(held.downX, held.downY)
        paint.textSize = pen.sp(16)
        for (i in (scroll.position / rowHeight).toInt() until items.size) {
            val top = g.top + i * rowHeight - scroll.position
            if (top > g.bottom) break
            drawItem(c, items[i], top, lit = i == pressed || choosing && items[i] === chosen)
        }
        c.restore()
    }

    private fun drawItem(c: Canvas, item: ClipHistory.Item, top: Float, lit: Boolean) {
        val g = listArea
        val bottom = top + rowHeight
        val y = top + rowHeight / 2f
        val left = g.left + pen.dp(16)
        val right = g.right - pen.dp(16)
        if (lit) {
            paint.color = colors.key
            c.drawRect(g.left, top, g.right, bottom, paint)
        }
        paint.color = blend(colors.bandLight, colors.text, 0.08f)
        c.drawRect(left, bottom - pen.dp(1), right, bottom, paint)
        paint.color = colors.text
        val room = right - left - if (item.pinned) pen.dp(28) else 0f
        pen.fromLeft(c, pen.ellipsize(oneLine(item.text), room), left, y)
        if (item.pinned) {
            paint.color = colors.accent
            look.icons.pin(c, g.right - pen.dp(28), y, pen.dp(7))
        }
    }

    private fun oneLine(s: String) = (if (cleanLinks) Links.clean(s) else s).trim().replace(Regex("\\s+"), " ")
}
