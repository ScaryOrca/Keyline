package com.keyline.ime

import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * What rises out of the keyboard under a finger: the key it pressed, larger, or
 * a row of choices it holds open.
 */
internal class Popups(private val view: View, private val look: Look) {
    private val pen = look.pen
    private val paint = pen.paint
    private val colors get() = look.colors
    private val band = look.sizes.band.toFloat()
    private val path = Path()

    /** Softens the corners a little. */
    private val corners = CornerPathEffect(pen.dp(3))

    /** The key pressed, the finger that pressed it, and when it went down and up (0: held). */
    private class Preview(val key: Key, val owner: Pointer, val down: Long) {
        var up = 0L
    }

    private var preview: Preview? = null

    /** What a row of choices is for. */
    enum class Kind(val textSize: Int) { KEY(24), EMOJI(26), CLIP(16) }

    /**
     * A row of choices a finger holds open: a key's accents, an emoji's skin
     * tones, or a copy's pin and delete. The finger slides along it and lets go
     * on one.
     */
    class Choices(
        val kind: Kind,
        val owner: Pointer,
        val items: List<String>,
        /** What was held, which the row opens above. */
        val anchor: RectF,
        val left: Float,
        val cell: Float,
        var selected: Int,
        /** Does what the choice at an index is for. */
        val onPick: (Int) -> Unit,
    )

    var choices: Choices? = null
        private set

    /** Closes whatever is open. */
    fun clear() {
        preview = null
        choices = null
    }

    // ------------------------------------------------------- the key pressed

    fun showPreview(p: Pointer, key: Key) {
        preview = Preview(key, p, SystemClock.uptimeMillis())
    }

    fun hidePreview() {
        preview = null
    }

    /** The finger that brought it up lifted: it lingers, then fades. */
    fun releasePreview(p: Pointer) {
        val preview = preview ?: return
        if (p !== preview.owner || preview.up != 0L) return
        preview.up = SystemClock.uptimeMillis()
        view.invalidate()
    }

    fun draw(c: Canvas, upper: Boolean) {
        preview?.let { drawPreview(c, it, upper) }
        choices?.let { drawChoices(c, it) }
    }

    /**
     * The pressed key rising out of the keyboard: one shape, the key itself and a
     * wider box above it joined by sloping sides, corners slightly softened, in a
     * lighter key colour with the letter large in the text colour, over a soft
     * shadow. It grows in, and stays a moment after the finger lifts so fast
     * typing still shows each key, then fades. The top row's reaches into the
     * see-through band above the keyboard.
     */
    private fun drawPreview(c: Canvas, shown: Preview, upper: Boolean) {
        val now = SystemClock.uptimeMillis()
        val grown = view.progress(now - shown.down, GROW_MS)
        var alpha = 1f
        if (shown.up != 0L) {
            val since = now - shown.up
            if (since >= LINGER_MS + FADE_MS) {
                preview = null
                return
            }
            if (since > LINGER_MS) alpha = 1f - (since - LINGER_MS) / FADE_MS.toFloat()
            view.postInvalidateOnAnimation()
        }
        val grow = 1f - (1f - grown) * (1f - grown) // ease out
        alpha *= min(1f, 0.6f + grow)

        val r = shown.key.rect
        val w = max(r.width() + pen.dp(16), pen.dp(52))
        val l = max(0f, min(view.width - w, r.centerX() - w / 2f))
        val t = top(r)
        val b = r.top - neck(r, t) // the box's bottom, where the neck starts
        path.reset()
        path.moveTo(l, t)
        path.lineTo(l + w, t)
        path.lineTo(l + w, b)
        path.lineTo(r.right, r.top)
        path.lineTo(r.right, r.bottom)
        path.lineTo(r.left, r.bottom)
        path.lineTo(r.left, r.top)
        path.lineTo(l, b)
        path.close()

        c.save()
        val scale = 0.9f + 0.1f * grow
        c.scale(scale, scale, r.centerX(), r.bottom)
        drawShape(c, alpha)
        paint.color = colors.text
        paint.alpha = (255 * alpha).toInt()
        paint.typeface = pen.medium
        paint.textSize = pen.sp(32)
        pen.centred(c, shown.key.shown(upper), l + w / 2f, (t + b) / 2f)
        paint.typeface = pen.regular
        paint.alpha = 255
        c.restore()
    }

    /**
     * A popup's box reaches up to here from key [r], then a neck slopes in to the
     * key's top. Short of room (the symbols' top row), the neck gives way first.
     */
    private fun top(r: RectF): Float = max(-band, r.top - pen.dp(68))

    private fun neck(r: RectF, top: Float): Float = (r.top - top - pen.dp(40)).coerceIn(pen.dp(8), pen.dp(22))

    /** The shape in [path], over its shadow. */
    private fun drawShape(c: Canvas, alpha: Float) {
        paint.color = colors.preview
        paint.alpha = (255 * alpha).toInt()
        paint.setShadowLayer(pen.dp(8), 0f, pen.dp(3), (0x80 * alpha).toInt() shl 24)
        paint.pathEffect = corners
        c.drawPath(path, paint)
        paint.pathEffect = null
        paint.clearShadowLayer()
    }

    // ---------------------------------------------------- choices, held open

    /** Opens a row of [items] above [anchor], each [cell] wide. */
    fun open(
        kind: Kind, p: Pointer, items: List<String>, selected: Int, anchor: RectF, cell: Float,
        onPick: (Int) -> Unit,
    ) {
        preview = null
        // The first choice over the anchor, the rest to its right, kept on screen.
        val total = items.size * cell + 2 * pen.dp(4)
        val left = max(
            pen.dp(2),
            min(view.width - total - pen.dp(2), anchor.centerX() - cell / 2f - pen.dp(4)),
        )
        choices = Choices(kind, p, items, RectF(anchor), left, cell, selected, onPick)
        follow(p)
        view.bump()
        view.invalidate()
    }

    /** If [p] holds a row open, moves to the choice under it (past either end, that end). */
    fun follow(p: Pointer): Boolean {
        val row = choices?.takeIf { it.owner === p } ?: return false
        val i = floor((p.x - row.left - pen.dp(4)) / row.cell).toInt().coerceIn(row.items.indices)
        if (i != row.selected) {
            row.selected = i
            view.invalidate()
        }
        return true
    }

    /**
     * For a key, the preview grown wide, still joined to the key by its sloping
     * neck; for an emoji or a copy, a box just above it. The choice under the
     * finger is lit in the accent.
     */
    private fun drawChoices(c: Canvas, row: Choices) {
        val r = row.anchor
        val pad = pen.dp(4)
        val l = row.left
        val right = l + row.items.size * row.cell + 2 * pad
        val t: Float
        val b: Float
        path.reset()
        if (row.kind == Kind.KEY) {
            t = top(r)
            b = r.top - neck(r, t)
            path.moveTo(l, t)
            path.lineTo(right, t)
            path.lineTo(right, b)
            path.lineTo(min(right, r.right + pen.dp(8)), b)
            path.lineTo(r.right, r.top)
            path.lineTo(r.right, r.bottom)
            path.lineTo(r.left, r.bottom)
            path.lineTo(r.left, r.top)
            path.lineTo(max(l, r.left - pen.dp(8)), b)
            path.lineTo(l, b)
            path.close()
        } else {
            t = max(-band, r.top - pen.dp(4) - pen.dp(54))
            b = t + pen.dp(54)
            path.addRect(l, t, right, b, Path.Direction.CW)
        }
        drawShape(c, 1f)

        paint.textSize = pen.sp(row.kind.textSize)
        paint.typeface = pen.medium
        row.items.forEachIndexed { i, item ->
            val left = l + pad + i * row.cell
            val on = i == row.selected
            if (on) {
                paint.color = colors.accent
                c.drawRect(left + pen.dp(2), t + pen.dp(4), left + row.cell - pen.dp(2), b - pen.dp(4), paint)
            }
            paint.color = if (on) colors.accentText else colors.text // colour emoji ignore it
            pen.centred(c, item, left + row.cell / 2f, (t + b) / 2f)
        }
        paint.typeface = pen.regular
    }

    private companion object {
        const val GROW_MS = 30L
        const val LINGER_MS = 25L
        const val FADE_MS = 45L
    }
}
