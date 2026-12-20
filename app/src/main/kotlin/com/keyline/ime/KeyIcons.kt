package com.keyline.ime

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** The keyboard's icons, each drawn centered on a point in the [pen]'s current colors. */
internal class KeyIcons(private val pen: Pen) {
    private val paint = pen.paint
    private val stroke = pen.stroke
    private val path = Path()
    private val cut = Path()
    private val cutOutline = Path()
    private val rect = RectF()

    private fun dp(v: Float) = pen.dp(v)

    /** Draws lines through points, given as x, y, x, y… */
    private fun line(c: Canvas, vararg points: Float) {
        path.reset()
        path.polyline(points)
        c.drawPath(path, stroke)
    }

    private fun Path.polyline(points: FloatArray) {
        moveTo(points[0], points[1])
        for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
    }

    /** Shift: an outlined arrow, filled when on, with a bar under it when locked. */
    fun shift(c: Canvas, x: Float, y: Float, on: Boolean, locked: Boolean) {
        val s = dp(7f)
        val cy = y - dp(1f)
        path.reset()
        path.moveTo(x, cy - s)
        path.lineTo(x + s, cy + s * 0.05f)
        path.lineTo(x + s * 0.42f, cy + s * 0.05f)
        path.lineTo(x + s * 0.42f, cy + s * 0.8f)
        path.lineTo(x - s * 0.42f, cy + s * 0.8f)
        path.lineTo(x - s * 0.42f, cy + s * 0.05f)
        path.lineTo(x - s, cy + s * 0.05f)
        path.close()
        if (on) c.drawPath(path, paint)
        c.drawPath(path, stroke)
        if (locked) c.drawLine(x - s * 0.6f, cy + s * 1.3f, x + s * 0.6f, cy + s * 1.3f, stroke)
    }

    /** Backspace: a solid key cap pointing left, with a cross cut out of it. */
    fun backspace(c: Canvas, x: Float, y: Float) {
        // About 16 dp wide: solid, with the cross cut out, it reads smaller than
        // an outline would, so it is drawn a little larger.
        val s = dp(7.4f)
        path.reset()
        path.moveTo(x - s * 1.15f, y)
        path.lineTo(x - s * 0.45f, y - s * 0.75f)
        path.lineTo(x + s * 1.05f, y - s * 0.75f)
        path.lineTo(x + s * 1.05f, y + s * 0.75f)
        path.lineTo(x - s * 0.45f, y + s * 0.75f)
        path.close()
        val cx = x + s * 0.3f
        val d = s * 0.34f
        cut.reset()
        cut.moveTo(cx - d, y - d)
        cut.lineTo(cx + d, y + d)
        cut.moveTo(cx - d, y + d)
        cut.lineTo(cx + d, y - d)
        cutOutline.reset()
        stroke.getFillPath(cut, cutOutline) // the cross as an area, stroke-wide
        path.op(cutOutline, Path.Op.DIFFERENCE)
        c.drawPath(path, paint)
    }

    /** Space: an open bracket lying on its back. */
    fun space(c: Canvas, x: Float, y: Float) {
        val s = dp(8f)
        line(c, x - s, y - s * 0.35f, x - s, y + s * 0.35f, x + s, y + s * 0.35f, x + s, y - s * 0.35f)
    }

    /** ◂ ▸ : the cursor goes either way. */
    fun cursorArrows(c: Canvas, x: Float, y: Float) {
        val a = dp(5f)
        val out = dp(14f)
        path.reset()
        for (side in intArrayOf(-1, 1)) {
            path.moveTo(x + side * out, y)
            path.lineTo(x + side * out - side * a, y - a)
            path.lineTo(x + side * out - side * a, y + a)
            path.close()
        }
        c.drawPath(path, paint)
    }

    /** A keyboard: an outline with two rows of keys and a space bar. */
    fun keyboard(c: Canvas, x: Float, y: Float) {
        val w = dp(9.5f)
        val h = dp(6.5f)
        c.drawRect(x - w, y - h, x + w, y + h, stroke)
        val k = dp(1.6f)
        for (row in 0 until 2) {
            val ky = y - h + dp(3.2f) + row * dp(3.4f)
            for (i in 0 until 4) {
                val kx = x - w + dp(4f) + i * dp(3.8f)
                c.drawRect(kx - k / 2f, ky - k / 2f, kx + k / 2f, ky + k / 2f, paint)
            }
        }
        c.drawLine(x - dp(4.5f), y + h - dp(2.6f), x + dp(4.5f), y + h - dp(2.6f), stroke)
    }

    /** Enter's icon for the field's action: search, go, send, next, previous, done or return. */
    fun enter(c: Canvas, x: Float, y: Float, label: String) = when (label) {
        KeylineView.SEARCH -> search(c, x, y)
        KeylineView.GO -> go(c, x, y)
        KeylineView.SEND -> send(c, x, y)
        KeylineView.NEXT -> next(c, x, y, 1)
        KeylineView.PREVIOUS -> next(c, x, y, -1)
        KeylineView.DONE -> done(c, x, y)
        else -> returnArrow(c, x, y)
    }

    /** Search: a magnifying glass, the same size as the other icons. */
    fun search(c: Canvas, x: Float, y: Float) {
        val s = dp(7.5f)
        val r = s * 0.62f
        val ox = x - s * 0.22f
        val oy = y - s * 0.22f
        c.drawCircle(ox, oy, r, stroke)
        val d = r * 0.7071f
        c.drawLine(ox + d, oy + d, x + s * 0.85f, y + s * 0.85f, stroke)
    }

    /** Go: an arrow pointing right. */
    private fun go(c: Canvas, x: Float, y: Float) {
        val s = dp(7.5f)
        c.drawLine(x - s, y, x + s, y, stroke)
        line(c, x + s * 0.35f, y - s * 0.65f, x + s, y, x + s * 0.35f, y + s * 0.65f)
    }

    /** Back: an arrow pointing left. */
    fun back(c: Canvas, x: Float, y: Float) {
        val s = dp(7.5f)
        c.drawLine(x - s, y, x + s, y, stroke)
        line(c, x - s * 0.35f, y - s * 0.65f, x - s, y, x - s * 0.35f, y + s * 0.65f)
    }

    /** Send: a filled paper plane pointing right, notched at the back. */
    private fun send(c: Canvas, x: Float, y: Float) {
        val s = dp(7.5f)
        path.reset()
        path.moveTo(x - s, y - s * 0.85f)
        path.lineTo(x + s, y)
        path.lineTo(x - s, y + s * 0.85f)
        path.lineTo(x - s * 0.6f, y)
        path.close()
        paint.color = stroke.color
        c.drawPath(path, paint)
    }

    /** Next (or, with [dir] -1, previous): an arrow up to a bar. */
    private fun next(c: Canvas, x: Float, y: Float, dir: Int) {
        val s = dp(7.5f)
        c.drawLine(x - s * dir, y, x + s * 0.55f * dir, y, stroke)
        line(c, x - s * 0.05f * dir, y - s * 0.6f, x + s * 0.55f * dir, y, x - s * 0.05f * dir, y + s * 0.6f)
        c.drawLine(x + s * dir, y - s * 0.7f, x + s * dir, y + s * 0.7f, stroke)
    }

    /** Done: a check mark. */
    private fun done(c: Canvas, x: Float, y: Float) {
        val s = dp(7.5f)
        line(c, x - s * 0.9f, y + s * 0.05f, x - s * 0.25f, y + s * 0.65f, x + s * 0.95f, y - s * 0.6f)
    }

    /** Enter: a return arrow. */
    private fun returnArrow(c: Canvas, x: Float, y: Float) {
        val s = dp(7.5f)
        line(c, x + s, y - s * 0.8f, x + s, y + s * 0.25f, x - s, y + s * 0.25f)
        line(c, x - s * 0.5f, y - s * 0.3f, x - s, y + s * 0.25f, x - s * 0.5f, y + s * 0.8f)
    }

    /** × to clear. */
    fun clear(c: Canvas, x: Float, y: Float) {
        val r = dp(5.5f)
        c.drawLine(x - r, y - r, x + r, y + r, stroke)
        c.drawLine(x + r, y - r, x - r, y + r, stroke)
    }

    /** A clipboard, [s] its half size: a board with its clip on top, the clip over [background]. */
    fun clipboard(c: Canvas, x: Float, y: Float, s: Float, background: Int) {
        stroke.strokeJoin = Paint.Join.ROUND
        c.drawRect(x - 0.7f * s, y - 0.75f * s, x + 0.7f * s, y + s, stroke)
        val was = paint.color
        paint.color = background
        c.drawRect(x - 0.35f * s, y - s, x + 0.35f * s, y - 0.5f * s, paint)
        paint.color = was
        c.drawRect(x - 0.35f * s, y - s, x + 0.35f * s, y - 0.5f * s, stroke)
        stroke.strokeJoin = Paint.Join.MITER
    }

    /** An arrow turning back, [s] its half size. */
    fun undo(c: Canvas, x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x - 0.45f * s, y - 0.9f * s)
        path.lineTo(x - s, y - 0.35f * s)
        path.lineTo(x - 0.45f * s, y + 0.2f * s)
        path.moveTo(x - s, y - 0.35f * s)
        path.lineTo(x + 0.4f * s, y - 0.35f * s)
        path.arcTo(x - 0.2f * s, y - 0.35f * s, x + s, y + 0.85f * s, -90f, 180f, false)
        path.lineTo(x - 0.4f * s, y + 0.85f * s)
        c.drawPath(path, stroke)
    }

    /** A pencil, [s] its half size. */
    fun pencil(c: Canvas, x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x - s, y + s)
        path.lineTo(x - 0.8f * s, y + 0.2f * s)
        path.lineTo(x + 0.4f * s, y - s)
        path.lineTo(x + s, y - 0.4f * s)
        path.lineTo(x - 0.2f * s, y + 0.8f * s)
        path.close()
        c.drawPath(path, stroke)
    }

    /** A pushpin, [s] its half size: a head, a collar and the point. */
    fun pin(c: Canvas, x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x - 0.45f * s, y - s)
        path.lineTo(x + 0.45f * s, y - s)
        path.lineTo(x + 0.35f * s, y - 0.1f * s)
        path.lineTo(x + 0.8f * s, y + 0.35f * s)
        path.lineTo(x - 0.8f * s, y + 0.35f * s)
        path.lineTo(x - 0.35f * s, y - 0.1f * s)
        path.close()
        c.drawPath(path, paint)
        c.drawRect(x - dp(0.75f), y + 0.35f * s, x + dp(0.75f), y + 1.1f * s, paint)
    }

    /**
     * Emoji tab [i]'s icon, [s] its half size: recent (a clock), smileys,
     * people, nature (a leaf), food (a cup), travel (a car), activities (a ball),
     * objects (a bulb), symbols (a heart), flags.
     */
    fun tab(c: Canvas, i: Int, x: Float, y: Float, s: Float) {
        val p = path
        p.reset()
        when (i) {
            0 -> {
                c.drawCircle(x, y, s, stroke)
                p.moveTo(x, y - 0.55f * s)
                p.lineTo(x, y)
                p.lineTo(x + 0.4f * s, y + 0.25f * s)
            }
            1 -> {
                c.drawCircle(x, y, s, stroke)
                c.drawCircle(x - 0.35f * s, y - 0.22f * s, 0.12f * s, paint)
                c.drawCircle(x + 0.35f * s, y - 0.22f * s, 0.12f * s, paint)
                rect.set(x - 0.5f * s, y - 0.3f * s, x + 0.5f * s, y + 0.54f * s)
                p.arcTo(rect, 14f, 152f)
            }
            2 -> {
                c.drawCircle(x, y - 0.45f * s, 0.4f * s, stroke)
                rect.set(x - 0.85f * s, y + 0.2f * s, x + 0.85f * s, y + 1.76f * s)
                p.arcTo(rect, 180f, 180f)
            }
            3 -> {
                p.moveTo(x - 0.8f * s, y + 0.8f * s)
                p.quadTo(x - 0.95f * s, y - 0.85f * s, x + 0.85f * s, y - 0.85f * s)
                p.quadTo(x + 0.85f * s, y + 0.95f * s, x - 0.8f * s, y + 0.8f * s)
                p.close()
                p.moveTo(x - 0.8f * s, y + 0.8f * s)
                p.lineTo(x + 0.25f * s, y - 0.25f * s)
            }
            4 -> {
                p.moveTo(x - 0.8f * s, y - 0.25f * s)
                p.lineTo(x + 0.5f * s, y - 0.25f * s)
                p.lineTo(x + 0.4f * s, y + 0.8f * s)
                p.lineTo(x - 0.7f * s, y + 0.8f * s)
                p.close()
                rect.set(x + 0.23f * s, y - 0.08f * s, x + 0.87f * s, y + 0.48f * s)
                p.arcTo(rect, -90f, 180f, true)
                p.moveTo(x - 0.4f * s, y - 0.95f * s)
                p.lineTo(x - 0.4f * s, y - 0.55f * s)
                p.moveTo(x + 0.05f * s, y - 0.95f * s)
                p.lineTo(x + 0.05f * s, y - 0.55f * s)
            }
            5 -> {
                p.polyline(FloatArray(CAR.size) { k -> (if (k % 2 == 0) x else y) + CAR[k] * s })
                p.moveTo(x - 0.25f * s, y + 0.4f * s)
                p.lineTo(x + 0.25f * s, y + 0.4f * s)
                c.drawCircle(x - 0.5f * s, y + 0.45f * s, 0.25f * s, stroke)
                c.drawCircle(x + 0.5f * s, y + 0.45f * s, 0.25f * s, stroke)
            }
            6 -> {
                c.drawCircle(x, y, s, stroke)
                c.save()
                cut.reset()
                cut.addCircle(x, y, s, Path.Direction.CW)
                c.clipPath(cut)
                c.drawCircle(x - 1.45f * s, y, s, stroke)
                c.drawCircle(x + 1.45f * s, y, s, stroke)
                c.restore()
            }
            7 -> {
                rect.set(x - 0.68f * s, y - 0.93f * s, x + 0.68f * s, y + 0.43f * s)
                p.arcTo(rect, 135f, 270f, true)
                p.lineTo(x + 0.3f * s, y + 0.5f * s)
                p.lineTo(x - 0.3f * s, y + 0.5f * s)
                p.close()
                p.moveTo(x - 0.25f * s, y + 0.85f * s)
                p.lineTo(x + 0.25f * s, y + 0.85f * s)
            }
            8 -> {
                p.moveTo(x, y + 0.85f * s)
                p.cubicTo(x - 1.35f * s, y - 0.05f * s, x - 0.55f * s, y - 1.1f * s, x, y - 0.4f * s)
                p.cubicTo(x + 0.55f * s, y - 1.1f * s, x + 1.35f * s, y - 0.05f * s, x, y + 0.85f * s)
                p.close()
            }
            else -> {
                p.moveTo(x - 0.7f * s, y + 0.95f * s)
                p.lineTo(x - 0.7f * s, y - 0.9f * s)
                p.moveTo(x - 0.7f * s, y - 0.85f * s)
                p.cubicTo(x - 0.25f * s, y - 1.1f * s, x + 0.3f * s, y - 0.6f * s, x + 0.85f * s, y - 0.85f * s)
                p.lineTo(x + 0.85f * s, y + 0.1f * s)
                p.cubicTo(x + 0.3f * s, y + 0.35f * s, x - 0.25f * s, y - 0.15f * s, x - 0.7f * s, y + 0.1f * s)
            }
        }
        c.drawPath(p, stroke)
    }

    private companion object {
        /** The travel tab's car body, in half sizes from its center. */
        val CAR = floatArrayOf(
            -0.75f, 0.4f, -0.95f, 0.4f, -0.95f, -0.05f, -0.6f, -0.15f, -0.35f, -0.6f,
            0.35f, -0.6f, 0.6f, -0.15f, 0.95f, -0.05f, 0.95f, 0.4f, 0.75f, 0.4f,
        )
    }
}
