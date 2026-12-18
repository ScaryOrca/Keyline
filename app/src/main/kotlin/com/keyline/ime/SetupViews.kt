package com.keyline.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import com.keyline.engine.Layout
import kotlin.math.roundToInt

/** The setup screen's colours, after the keyboard's. */
internal class SetupColors(
    val bg: Int,
    val surface: Int,
    val field: Int,
    val bar: Int,
    val text: Int,
    val dim: Int,
    val accent: Int,
    val accentText: Int,
    val letters: Int,
    val line: Int,
    val danger: Int,
) {
    companion object {
        val DARK = SetupColors(
            bg = 0xFF0E0F0F.toInt(),
            surface = 0xFF1B1C1B.toInt(),
            field = 0xFF2E302F.toInt(),
            bar = 0xFF323232.toInt(),
            text = 0xFFECEEED.toInt(),
            dim = 0xFF9C9E9D.toInt(),
            accent = 0xFF7FD4E6.toInt(),
            accentText = 0xFF0F1110.toInt(),
            letters = 0xFFCFEAF0.toInt(),
            line = 0xFF2A2C2B.toInt(),
            danger = 0xFFF2A39B.toInt(),
        )
        val LIGHT = SetupColors(
            bg = 0xFFEDF0F5.toInt(),
            surface = 0xFFFFFFFF.toInt(),
            field = 0xFFFFFFFF.toInt(),
            bar = 0xFFDDE2EA.toInt(),
            text = 0xFF1A1C20.toInt(),
            dim = 0xFF5D6370.toInt(),
            accent = 0xFF3466D0.toInt(),
            accentText = 0xFFFFFFFF.toInt(),
            letters = 0xFF1A1C20.toInt(),
            line = 0xFFDDE2EA.toInt(),
            danger = 0xFFB3261E.toInt(),
        )
    }
}

/** A view the setup screen draws itself; only ever made in code. */
@SuppressLint("ViewConstructor")
internal abstract class SetupView(context: Context, protected val colors: SetupColors) : View(context) {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Dp to whole pixels. */
    protected fun dp(v: Float): Float = (v * resources.displayMetrics.density).roundToInt().toFloat()
}

/** A square switch: an outlined track and thumb when off; filled in the accent when on. */
@SuppressLint("ViewConstructor")
internal class SquareSwitch(context: Context, colors: SetupColors, on: Boolean) : SetupView(context, colors) {
    var on = on
        set(value) {
            field = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val s = dp(2f)
        val pad = dp(3f) + s
        val thumb = h - 2 * pad
        if (on) {
            paint.style = Paint.Style.FILL
            paint.color = colors.accent
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.color = colors.accentText
            canvas.drawRect(w - pad - thumb, pad, w - pad, pad + thumb, paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = s
            paint.color = colors.dim
            canvas.drawRect(s / 2, s / 2, w - s / 2, h - s / 2, paint)
            paint.style = Paint.Style.FILL
            canvas.drawRect(pad, pad, pad + thumb, pad + thumb, paint)
        }
    }
}

/** A small picture of the strip keyboard, or compact (no bottom row). */
@SuppressLint("ViewConstructor")
internal class TileView(context: Context, colors: SetupColors, val compact: Boolean) : SetupView(context, colors) {
    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = colors.bg
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = colors.bar
        canvas.drawRect(0f, 0f, w, dp(14f), paint)

        // The letters, as a dotted line.
        val bottom = if (compact) h else h - dp(16f)
        val y = (dp(14f) + bottom) / 2
        paint.color = colors.letters
        paint.alpha = 140
        var x = w * 0.08f
        while (x < w * 0.92f) {
            canvas.drawRect(x, y - dp(1f), x + dp(3f), y + dp(1f), paint)
            x += dp(7f)
        }
        paint.alpha = 255
        if (compact) return

        // The bottom row: space the widest, and enter in the accent.
        val gap = dp(2f)
        val unit = (w - gap) / KEY_WIDTHS.sum()
        var left = gap
        for ((i, keyWidth) in KEY_WIDTHS.withIndex()) {
            paint.color = if (i == KEY_WIDTHS.lastIndex) colors.accent else colors.field
            val right = left + keyWidth * unit
            canvas.drawRect(left, h - dp(16f) + gap, right - gap, h - gap, paint)
            left = right
        }
    }

    private companion object {
        val KEY_WIDTHS = intArrayOf(1, 1, 4, 1, 1)
    }
}

/** The strip, staggered and coloured as on the keyboard, with taps spelling "keyline". */
@SuppressLint("ViewConstructor")
internal class StripView(context: Context, colors: SetupColors, font: Typeface) : SetupView(context, colors) {
    private val rowColors = intArrayOf(
        colors.letters,
        KeylineView.blend(colors.letters, colors.accent, 0.35f),
        KeylineView.blend(colors.letters, colors.accent, 0.7f),
    )

    init {
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = font
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** A position along the strip, in key widths, to pixels. */
    private fun toPx(keys: Float): Float {
        val margin = dp(10f)
        return margin + keys / Layout.WIDTH * (width - 2 * margin)
    }

    @Suppress("DEPRECATION") // scaledDensity: near enough at these sizes
    private fun setTextSize(sp: Int) {
        paint.textSize = sp * resources.displayMetrics.scaledDensity
    }

    /** Half the font's height above the baseline: added to a middle, the baseline for it. */
    private fun baseline(): Float = paint.fontMetrics.let { (it.ascent + it.descent) / 2 }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = KeylineView.blend(colors.bg, colors.text, 0.04f)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = colors.line
        canvas.drawRect(0f, 0f, w, dp(1f), paint)
        canvas.drawRect(0f, h - dp(1f), w, h, paint)

        setTextSize(11)
        paint.color = KeylineView.blend(colors.bg, colors.dim, 0.75f)
        val markY = dp(17f) - baseline()
        for ((rank, mark) in MARKS.withIndex()) {
            canvas.drawText(mark.toString(), toPx(Layout.x(Layout.atRank(rank))), markY, paint)
        }

        setTextSize(19)
        val baseline = baseline()
        for (l in 0 until Layout.LETTERS) {
            val row = Layout.row(l)
            paint.color = rowColors[row]
            val y = dp(46f) + (row - 1) * dp(6.5f)
            canvas.drawText(('a' + l).toString(), toPx(Layout.x(l)), y - baseline, paint)
        }

        // The taps, fading in toward the last.
        paint.color = colors.accent
        for ((i, c) in WORD.withIndex()) {
            paint.alpha = 90 + 165 * (i + 1) / WORD.length
            canvas.drawCircle(toPx(Layout.x(c - 'a') + MISSES[i]), h - dp(8f), dp(3.5f), paint)
        }
        paint.alpha = 255
    }

    private companion object {
        const val MARKS = "1234567890.,?!'\":;@#&()-/★"
        const val WORD = "keyline"

        /** Each tap a little off its letter, as real taps are, in key widths. */
        val MISSES = floatArrayOf(0.13f, -0.09f, 0.15f, -0.11f, 0.08f, -0.17f, 0.11f)
    }
}

internal enum class Gesture { TAP, SPACE, HOLD, LEFT }

/** The gestures' line icons, in the accent. */
@SuppressLint("ViewConstructor")
internal class GestureIcon(context: Context, colors: SetupColors, private val gesture: Gesture) :
    SetupView(context, colors) {
    private val path = Path()

    init {
        paint.color = colors.accent
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Drawn on a 34 by 34 grid. */
    override fun onDraw(canvas: Canvas) {
        val u = width / 34f
        paint.strokeWidth = 1.8f * u
        path.reset()
        when (gesture) {
            Gesture.TAP -> {
                dot(canvas, 17 * u, 17 * u, 4 * u)
                paint.style = Paint.Style.STROKE
                paint.alpha = 115
                canvas.drawCircle(17 * u, 17 * u, 10 * u, paint)
                paint.alpha = 255
                return
            }
            Gesture.SPACE -> line(u, 6, 14, 6, 20, 28, 20, 28, 14)
            Gesture.HOLD -> {
                dot(canvas, 11 * u, 17 * u, 4 * u)
                line(u, 17, 17, 28, 17)
                line(u, 24, 13, 28, 17, 24, 21)
            }
            Gesture.LEFT -> {
                line(u, 27, 17, 7, 17)
                line(u, 12, 12, 7, 17, 12, 22)
            }
        }
        paint.style = Paint.Style.STROKE
        canvas.drawPath(path, paint)
    }

    private fun dot(canvas: Canvas, x: Float, y: Float, r: Float) {
        paint.style = Paint.Style.FILL
        canvas.drawCircle(x, y, r, paint)
    }

    /** Adds a line through the points, given as x, y, x, y, ... in units of [u]. */
    private fun line(u: Float, vararg points: Int) {
        path.moveTo(points[0] * u, points[1] * u)
        for (i in 2 until points.size step 2) path.lineTo(points[i] * u, points[i + 1] * u)
    }
}
