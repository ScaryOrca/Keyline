package com.keyline.ime

import android.graphics.Canvas
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The emoji: tabs on top, the first for search, and a grid that scrolls up and
 * down, and sideways to the next tab. The grid shows a search's results too.
 */
internal class EmojiPanel(private val view: View, private val look: Look, data: Lazy<EmojiData>) {
    private val pen = look.pen
    private val paint = pen.paint
    private val stroke = pen.stroke
    private val colors get() = look.colors
    private val data by data
    private val context = view.context

    val tabsArea = RectF()
    val gridArea = RectF()
    val scroll = Scroll(view, vertical = true)

    /** An incognito field: emoji used here aren't added to recent, nor a tone picked saved. */
    var incognito = false

    /** The open tab: recent, then the groups. */
    private var tab = -1

    /** The open tab's emoji, fixed while it's open so recent doesn't reorder under the finger. */
    private var items = emptyArray<String>()
    private var columns = 8

    /** A little under the cell width, so a part of the next row shows: there's more below. */
    private val rowHeight = pen.dp(48)

    /**
     * The grid dragged sideways toward a neighbouring tab, by this much; and, let
     * go, settling from [pageFrom] to [pageTo] since [pageAt] (-1 when not), with
     * the neighbours' emoji ready.
     */
    private var pageOffset = 0f
    private var pageFrom = 0f
    private var pageTo = 0f
    private var pageAt = -1L
    private var pagePrev: Array<String>? = null
    private var pageNext: Array<String>? = null

    /** The emoji just tapped, shrinking back to size, and since when. */
    private var popIndex = -1
    private var popAt = 0L

    private val maxScroll get() = max(0f, (items.size + columns - 1) / columns * rowHeight - gridArea.height())

    /** Places the tabs and, under them, a grid [height] tall. */
    fun layout(w: Int, height: Float) {
        val top = look.sizes.bar
        tabsArea.set(0f, 0f, w.toFloat(), top)
        gridArea.set(0f, top, w.toFloat(), top + height)
        columns = max(6, (w / pen.dp(50)).toInt())
    }

    /** Opens on recent, or smileys if none yet. */
    fun open() = select(if (data.items(context, 0).isNotEmpty()) 0 else 1)

    private fun select(tab: Int) {
        this.tab = tab.coerceIn(0, data.tabs() - 1)
        show(data.items(context, this.tab))
    }

    /** Back to the tab that was open, from its start. */
    fun reopen() = select(tab)

    /** Fills the grid with [items]: a search's results. */
    fun show(items: Array<String>) {
        stopPaging()
        this.items = items
        scroll.reset()
        view.invalidate()
    }

    /** A tap on the tabs: opens one, or returns true for the magnifier before them. */
    fun tapTabs(x: Float): Boolean {
        val i = ((x - tabsArea.left) / (tabsArea.width() / (data.tabs() + 1))).toInt() - 1
        if (i == tab) return false
        view.click()
        if (i >= 0) select(i)
        return i < 0
    }

    /** Notes [emoji] as used, for recent. */
    fun use(emoji: String) {
        if (!incognito) data.use(context, emoji)
    }

    /** The emoji at a point in the grid, or -1. */
    private fun indexAt(x: Float, y: Float): Int {
        val g = gridArea
        if (!g.contains(x, y)) return -1
        val col = ((x - g.left) / (g.width() / columns)).toInt()
        val row = ((y - g.top + scroll.position) / rowHeight).toInt()
        val i = row * columns + min(col, columns - 1)
        return if (i < items.size) i else -1
    }

    /**
     * Holding an emoji that takes a skin tone: a row of its six tones, for
     * [onPick]. [results] is asked for a search's results again, in the new
     * tone, if the grid is showing them.
     */
    fun openTones(p: Pointer, popups: Popups, results: () -> Array<String>?, onPick: (String) -> Unit) {
        if (p.cancelled || p.scrolling) return
        val i = indexAt(p.downX, p.downY)
        if (i < 0) return
        val tones = EmojiTones.get(context)
        val forms = tones.forms(items[i]) ?: return // no tones: an ordinary tap when it lifts
        val g = gridArea
        val cw = g.width() / columns
        val l = g.left + i % columns * cw
        val t = g.top + i / columns * rowHeight - scroll.position
        val anchor = RectF(l, max(g.top, t), l + cw, t + rowHeight)
        popups.open(
            Popups.Kind.EMOJI, p, forms.asList(), tones.toneOf(items[i]), anchor, cell = max(pen.dp(44), cw),
        ) { tone ->
            // A tone picked is the tone from now on, for every emoji that takes one.
            if (!incognito) Prefs.setSkinTone(context, tone)
            use(forms[tone])
            items = results() ?: if (tab != 0) data.items(context, tab) else items
            onPick(forms[tone])
        }
    }

    /** A finger down on the grid: it stops where it is, or on the tab it was settling on. */
    fun hold() {
        finishPaging()
        scroll.stop()
    }

    /**
     * Follows a finger: up and down, or if [canPage], sideways to the tabs either
     * side. Returns whether it has just started to, so isn't holding an emoji.
     */
    fun drag(p: Pointer, canPage: Boolean): Boolean {
        val slop = look.sizes.touchSlop
        val pages = canPage && !p.scrolling && !p.paging && abs(p.dx) > slop && abs(p.dx) > abs(p.dy)
        if (pages) {
            // Sideways: the tabs' pages, with their neighbours ready.
            p.paging = true
            pageAt = -1
            pagePrev = if (tab > 0) data.items(context, tab - 1) else null
            pageNext = if (tab < data.tabs() - 1) data.items(context, tab + 1) else null
        }
        if (!p.paging) return scroll.drag(p, maxScroll, slop)
        // Past the first or last tab it gives a little, and no more.
        val edge = if (p.dx > 0) pagePrev == null else pageNext == null
        pageOffset = if (edge) p.dx * 0.25f else p.dx
        view.invalidate()
        return pages
    }

    /** The finger let go, at [speed]: carries on, or returns the emoji tapped. */
    fun release(p: Pointer, speed: PointF?): String? {
        if (p.paging) {
            // On to the neighbouring tab if dragged a third of the way, or flicked.
            val flick = speed?.x ?: 0f
            val w = gridArea.width()
            val dir = when {
                pageNext != null && pageOffset < 0 && (pageOffset < -w / 3 || flick < -pen.dp(600)) -> 1
                pagePrev != null && pageOffset > 0 && (pageOffset > w / 3 || flick > pen.dp(600)) -> -1
                else -> 0
            }
            pageFrom = pageOffset
            pageTo = -dir * w
            pageAt = SystemClock.uptimeMillis()
            view.invalidate()
            return null
        }
        if (p.scrolling) {
            scroll.fling(speed, maxScroll)
            return null
        }
        val i = indexAt(p.downX, p.downY)
        if (i < 0) return null
        popIndex = i
        popAt = SystemClock.uptimeMillis()
        return items[i]
    }

    /** Ends a sideways settle at once: on the tab it was heading for. */
    private fun finishPaging() {
        if (pageAt < 0) return
        val dir = if (pageTo < 0) 1 else if (pageTo > 0) -1 else 0
        stopPaging()
        if (dir != 0) select(tab + dir)
    }

    /** Drops a sideways drag or settle where it is: something else is to be shown. */
    private fun stopPaging() {
        pageAt = -1
        pageOffset = 0f
        pagePrev = null
        pageNext = null
    }

    /** The tabs: the magnifier for search first, then a cell per tab, the open one in the accent colour. */
    fun drawTabs(c: Canvas) {
        val t = tabsArea
        paint.color = colors.bar
        c.drawRect(t, paint)
        val n = data.tabs()
        val tw = t.width() / (n + 1)
        val dim = blend(colors.bar, colors.textDim, 0.75f)
        pen.roundLines(true)
        stroke.color = dim
        look.icons.search(c, t.left + tw / 2f, t.centerY())
        for (i in 0 until n) {
            val color = if (i == tab) colors.accent else dim
            stroke.color = color
            paint.color = color
            look.icons.tab(c, i, t.left + (i + 1.5f) * tw, t.centerY(), pen.dp(9))
        }
        pen.roundLines(false)
        stroke.color = colors.text
    }

    /** The grid, the emoji under finger [held] larger, or [empty] if there are none. */
    fun drawGrid(c: Canvas, held: Pointer?, empty: String) {
        val g = gridArea
        // On the lighter band, so the flat bottom row stands apart.
        paint.color = colors.bandLight
        c.drawRect(g, paint)
        val now = SystemClock.uptimeMillis()
        if (pageAt >= 0) {
            // Settling after a sideways drag: on to the next tab, or back.
            val t = view.progress(now - pageAt, PAGE_MS)
            val eased = 1f - (1f - t) * (1f - t) * (1f - t)
            pageOffset = pageFrom + (pageTo - pageFrom) * eased
            if (t >= 1f) finishPaging()
        }
        c.save()
        c.clipRect(g)
        if (items.isEmpty()) {
            pen.note(c, empty, g.centerX() + pageOffset, g.centerY(), colors.textDim)
        } else {
            drawOpenPage(c, held, now)
        }
        val offset = pageOffset
        pageNext?.let { if (offset < 0) drawNeighbour(c, it, offset + g.width(), empty) }
        pagePrev?.let { if (offset > 0) drawNeighbour(c, it, offset - g.width(), empty) }
        c.restore()
    }

    /** The emoji held grows a little; one just tapped shrinks back from it. */
    private fun drawOpenPage(c: Canvas, held: Pointer?, now: Long) {
        val pressed = if (held == null) -1 else indexAt(held.downX, held.downY)
        val grow = if (held == null) 0f else view.progress(now - held.downAt, 70)
        val pop = if (popIndex < 0) 0f else 1f - view.progress(now - popAt, 140)
        if (pop <= 0f) popIndex = -1
        drawPage(c, items, scroll.position, pageOffset) { i ->
            1f + 0.25f * if (i == pressed) grow else if (i == popIndex) pop else 0f
        }
    }

    private fun drawNeighbour(c: Canvas, items: Array<String>, dx: Float, empty: String) {
        if (items.isEmpty()) {
            pen.note(c, empty, gridArea.centerX() + dx, gridArea.centerY(), colors.textDim)
        } else {
            drawPage(c, items, 0f, dx) { 1f }
        }
    }

    /** One tab's emoji (or a search's), scrolled, shifted sideways by [dx], each at its [scale]. */
    private fun drawPage(c: Canvas, items: Array<String>, scroll: Float, dx: Float, scale: (Int) -> Float) {
        val g = gridArea
        val cw = g.width() / columns
        val rh = rowHeight
        paint.textSize = pen.sp(30)
        paint.color = colors.text // colour emoji ignore it
        val first = (scroll / rh).toInt() * columns
        val end = min(items.size, (((scroll + g.height()) / rh).toInt() + 1) * columns)
        for (i in first until end) {
            val x = g.left + dx + (i % columns + 0.5f) * cw
            val y = g.top + i / columns * rh - scroll + rh / 2f
            if (x < g.left - cw || x > g.right + cw) continue
            val s = scale(i)
            c.save()
            c.scale(s, s, x, y)
            pen.centred(c, items[i], x, y)
            c.restore()
        }
    }

    private companion object {
        /** Settling on a tab after a sideways drag. */
        const val PAGE_MS = 220L
    }
}
