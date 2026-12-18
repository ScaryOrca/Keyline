package com.keyline.ime

import android.graphics.Canvas
import android.graphics.Path
import kotlin.math.min

/** Draws the keys. */
internal class KeyPainter(private val look: Look, private val lean: Lean) {
    private val pen = look.pen
    private val paint = pen.paint
    private val stroke = pen.stroke
    private val colors get() = look.colors
    private val icons = look.icons
    private val path = Path()

    /** How the keyboard is just now, for what the keys show of it. */
    class State(
        val shift: Int,
        /** Letters show as capitals. */
        val upper: Boolean,
        val enterLabel: String,
        /** Space is held and sliding moves the cursor: the keys dim, as a trackpad. */
        val cursoring: Boolean,
    )

    fun draw(c: Canvas, k: Key, pressed: Boolean, state: State) {
        when (k.style) {
            Style.DIGIT -> drawDigit(c, k, pressed)
            Style.BARE -> drawCharacter(c, k, state)
            else -> drawSolid(c, k, pressed, state)
        }
    }

    /** The number pad's: big, and lit while pressed instead of a preview above it. */
    private fun drawDigit(c: Canvas, k: Key, pressed: Boolean) {
        if (pressed) {
            paint.color = colors.key
            c.drawRect(k.rect, paint)
        }
        paint.color = colors.text
        paint.textSize = pen.sp(30)
        pen.centred(c, k.text.orEmpty(), k.rect.centerX(), k.rect.centerY())
    }

    /** A letter or symbol on the full or symbol keyboard. */
    private fun drawCharacter(c: Canvas, k: Key, state: State) {
        paint.color = colors.text
        if (state.cursoring) paint.alpha = 60
        paint.textSize = pen.sp(k.textSize)
        if (k.isLetter) paint.typeface = pen.light
        val x = k.rect.centerX()
        val y = k.rect.centerY()
        pen.centred(c, k.shown(state.upper), x + lean.at(x, y), y)
        paint.typeface = pen.regular
        paint.alpha = 255
        // A hint of the digit a top-row letter gives when held.
        if (k.digit == null) return
        paint.textSize = pen.sp(10)
        paint.color = colors.textDim
        paint.alpha = 150
        pen.centred(c, k.digit, k.rect.right - pen.dp(8), k.rect.top + pen.dp(10))
        paint.alpha = 255
    }

    private fun drawSolid(c: Canvas, k: Key, pressed: Boolean, state: State) {
        var bg = colors.key
        var fg = colors.text
        if (k.style == Style.ACCENT) {
            bg = colors.enter
            fg = colors.enterText
        } else if (k.style == Style.CONTROL) {
            bg = colors.keyAlt // shift on shows as a filled arrow, not a lit key
        }
        if (k.flat) {
            // No box: enter shows in the accent colour instead.
            if (pressed) {
                paint.color = colors.key
                c.drawRect(k.rect, paint)
            }
            fg = if (k.style == Style.ACCENT || k.action == Action.SHIFT) colors.accent else colors.text
        } else {
            paint.color = if (pressed) blend(bg, fg, 0.18f) else bg
            c.drawRect(k.rect, paint)
        }
        paint.color = fg
        stroke.color = fg
        val x = k.rect.centerX()
        val y = k.rect.centerY()
        if (k.text != null) {
            paint.textSize = pen.sp(k.textSize)
            pen.centred(c, k.text, x, y)
            return
        }
        when (k.action) {
            Action.SHIFT -> icons.shift(
                c, x, y, on = state.shift != KeylineView.SHIFT_OFF, locked = state.shift == KeylineView.SHIFT_LOCK,
            )
            Action.DELETE -> if (k.flat) drawFlatBackspace(c, x, y) else icons.backspace(c, x, y)
            Action.SPACE -> if (k.flat) drawFlatSpace(c, k, x, y, state)
            Action.SEARCH -> icons.search(c, x, y)
            Action.ENTER -> icons.enter(c, x, y, state.enterLabel)
            else -> {}
        }
    }

    /** Without a box around it, the icon alone has to read as the key. */
    private fun drawFlatBackspace(c: Canvas, x: Float, y: Float) {
        c.save()
        c.scale(1.17f, 1.17f, x, y)
        stroke.strokeWidth = pen.dp(Pen.LINE_DP) / 1.17f * 1.15f // only a little bolder
        icons.backspace(c, x, y)
        stroke.strokeWidth = pen.dp(Pen.LINE_DP)
        c.restore()
    }

    /** Space without a box: a thin bracket, or arrows while it moves the cursor. */
    private fun drawFlatSpace(c: Canvas, k: Key, x: Float, y: Float, state: State) {
        if (state.cursoring) {
            paint.color = colors.accent
            icons.cursorArrows(c, x, y)
            return
        }
        val half = min(k.rect.width() * 0.28f, pen.dp(48))
        val h = pen.dp(6)
        val bottom = y + pen.dp(4)
        stroke.color = blend(colors.background, colors.text, 0.6f)
        stroke.strokeWidth = pen.dp(1.4f)
        path.reset()
        path.moveTo(x - half, bottom - h)
        path.lineTo(x - half, bottom)
        path.lineTo(x + half, bottom)
        path.lineTo(x + half, bottom - h)
        c.drawPath(path, stroke)
        stroke.strokeWidth = pen.dp(Pen.LINE_DP)
    }
}
