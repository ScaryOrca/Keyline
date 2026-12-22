package com.keyline.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import com.keyline.engine.Layout
import kotlin.math.roundToInt

/** The setup screen's colors, after the keyboard's. */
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
    /** A button not chosen, among several. */
    val segment: Int,
    val danger: Int,
    /** The accents to choose from, as this theme shows them. */
    val accents: List<Int>,
) {
    /** These colors, [t] of the way to [to]. */
    fun toward(to: SetupColors, t: Float): SetupColors {
        if (t >= 1f) return to
        fun mix(color: (SetupColors) -> Int) = blend(color(this), color(to), t)
        return SetupColors(
            bg = mix { it.bg },
            surface = mix { it.surface },
            field = mix { it.field },
            bar = mix { it.bar },
            text = mix { it.text },
            dim = mix { it.dim },
            accent = mix { it.accent },
            accentText = mix { it.accentText },
            letters = mix { it.letters },
            line = mix { it.line },
            segment = mix { it.segment },
            danger = mix { it.danger },
            accents = accents.zip(to.accents) { a, b -> blend(a, b, t) },
        )
    }

    companion object {
        /** The settings screen in the keyboard's theme. */
        fun of(k: KeylineColors) = SetupColors(
            bg = k.background,
            surface = if (k.isDark) blend(k.background, k.text, 0.07f) else k.key,
            field = k.key,
            bar = k.bar,
            text = k.text,
            dim = if (k.isDark) blend(k.textDim, k.background, 0.2f) else k.textDim,
            accent = k.accent,
            accentText = k.accentText,
            letters = k.letters,
            line = blend(k.background, k.text, 0.13f),
            segment = if (k.isDark) blend(k.background, k.text, 0.15f) else k.keyAlt,
            danger = if (k.isDark) 0xFFF2A39B.toInt() else 0xFFB3261E.toInt(),
            accents = Accent.entries.map { if (k.isDark) it.onDark else it.onLight },
        )
    }
}

/** A view the setup screen draws itself; only ever made in code. */
@SuppressLint("ViewConstructor")
internal abstract class SetupView(context: Context, private val palette: () -> SetupColors) : View(context) {
    /** Changes as the theme does: don't keep it. */
    protected val colors get() = palette()
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Dp to whole pixels. */
    protected fun dp(v: Float): Float = (v * resources.displayMetrics.density).roundToInt().toFloat()
}

/** A square switch: an outlined track and thumb when off; filled in the accent when on. */
@SuppressLint("ViewConstructor")
internal class SquareSwitch(context: Context, palette: () -> SetupColors, on: Boolean) : SetupView(context, palette) {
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

/** An accent to choose: a square of it, framed if it is the one selected. */
@SuppressLint("ViewConstructor")
internal class Swatch(context: Context, palette: () -> SetupColors, private val accent: Accent) :
    SetupView(context, palette) {
    override fun onDraw(canvas: Canvas) {
        fun square(half: Float) =
            canvas.drawRect(width / 2f - half, height / 2f - half, width / 2f + half, height / 2f + half, paint)
        if (isSelected) {
            paint.color = colors.text
            square(dp(20f))
            paint.color = colors.surface
            square(dp(18f))
        }
        paint.color = colors.accents[accent.ordinal]
        square(dp(14f))
    }
}

/** A small picture of the strip keyboard, or compact (no bottom row). */
@SuppressLint("ViewConstructor")
internal class TileView(
    context: Context,
    palette: () -> SetupColors,
    val compact: Boolean,
    /** Other colors, for the half of it past a slant: a theme that is light or dark. */
    private val others: (() -> SetupColors)? = null,
) : SetupView(context, palette) {
    private val half = Path()

    override fun onDraw(canvas: Canvas) {
        draw(canvas, colors)
        if (others == null) return
        val w = width.toFloat()
        val h = height.toFloat()
        half.rewind()
        half.moveTo(w * 0.62f, 0f)
        half.lineTo(w, 0f)
        half.lineTo(w, h)
        half.lineTo(w * 0.38f, h)
        half.close()
        canvas.save()
        canvas.clipPath(half)
        draw(canvas, others())
        canvas.restore()
    }

    private fun draw(canvas: Canvas, colors: SetupColors) {
        val w = width.toFloat()
        val h = height.toFloat()
        val bar = h * 14 / 74
        val row = h * 16 / 74
        paint.color = colors.bg
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = colors.bar
        canvas.drawRect(0f, 0f, w, bar, paint)

        // The letters, as a dotted line.
        val bottom = if (compact) h else h - row
        val y = (bar + bottom) / 2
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
            canvas.drawRect(left, h - row + gap, right - gap, h - gap, paint)
            left = right
        }
    }

    private companion object {
        val KEY_WIDTHS = intArrayOf(1, 1, 4, 1, 1)
    }
}

/** The strip, staggered and colored as on the keyboard, with taps spelling "keyline". */
@SuppressLint("ViewConstructor")
internal class StripView(context: Context, palette: () -> SetupColors, font: Typeface) : SetupView(context, palette) {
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

    private fun setTextSize(sp: Int) {
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), resources.displayMetrics)
    }

    /** Half the font's height above the baseline: added to a middle, the baseline for it. */
    private fun baseline(): Float = paint.fontMetrics.let { (it.ascent + it.descent) / 2 }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = blend(colors.bg, colors.text, 0.04f)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = colors.line
        canvas.drawRect(0f, 0f, w, dp(1f), paint)
        canvas.drawRect(0f, h - dp(1f), w, h, paint)

        setTextSize(11)
        paint.color = blend(colors.bg, colors.dim, 0.75f)
        val markY = dp(17f) - baseline()
        for ((rank, mark) in MARKS.withIndex()) {
            canvas.drawText(mark.toString(), toPx(Layout.ENGLISH.x(Layout.ENGLISH.atRank(rank))), markY, paint)
        }

        setTextSize(19)
        val baseline = baseline()
        for (l in 0 until Layout.ENGLISH.size) {
            val row = Layout.ENGLISH.row(l)
            paint.color = blend(colors.letters, colors.accent, 0.35f * row)
            val y = dp(46f) + (row - 1) * dp(6.5f)
            canvas.drawText(('a' + l).toString(), toPx(Layout.ENGLISH.x(l)), y - baseline, paint)
        }

        // The taps, fading in toward the last.
        paint.color = colors.accent
        for ((i, c) in WORD.withIndex()) {
            paint.alpha = 90 + 165 * (i + 1) / WORD.length
            canvas.drawCircle(toPx(Layout.ENGLISH.x(c - 'a') + MISSES[i]), h - dp(8f), dp(3.5f), paint)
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

internal enum class Glyph { TAP, SPACE, HOLD, LEFT, BACK, REMOVE, APPEARANCE, KEYBOARD, TYPING, BACKUP, ABOUT, NEXT }

/** The line icons: the gestures', buttons' and menu's. */
@SuppressLint("ViewConstructor")
internal class LineIcon(
    context: Context,
    palette: () -> SetupColors,
    private val glyph: Glyph,
    private val color: (SetupColors) -> Int = { it.accent },
) : SetupView(context, palette) {
    private val path = Path()

    init {
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Drawn on a 34 by 34 grid. */
    override fun onDraw(canvas: Canvas) {
        canvas.translate(paddingLeft.toFloat(), paddingTop.toFloat())
        val u = (width - paddingLeft - paddingRight) / 34f
        paint.color = color(colors)
        paint.strokeWidth = 1.8f * u
        path.reset()
        when (glyph) {
            Glyph.TAP -> {
                dot(canvas, 17 * u, 17 * u, 4 * u)
                paint.style = Paint.Style.STROKE
                paint.alpha = 115
                canvas.drawCircle(17 * u, 17 * u, 10 * u, paint)
                paint.alpha = 255
                return
            }
            Glyph.SPACE -> line(u, 6, 14, 6, 20, 28, 20, 28, 14)
            Glyph.HOLD -> {
                dot(canvas, 11 * u, 17 * u, 4 * u)
                line(u, 17, 17, 28, 17)
                line(u, 24, 13, 28, 17, 24, 21)
            }
            Glyph.LEFT -> {
                line(u, 27, 17, 7, 17)
                line(u, 12, 12, 7, 17, 12, 22)
            }
            Glyph.BACK -> {
                line(u, 28, 17, 6, 17)
                line(u, 15, 8, 6, 17, 15, 26)
            }
            Glyph.REMOVE -> {
                line(u, 9, 9, 25, 25)
                line(u, 25, 9, 9, 25)
            }
            Glyph.APPEARANCE -> { // a circle, half of it shaded
                path.addCircle(17 * u, 17 * u, 12 * u, Path.Direction.CW)
                line(u, 17, 5, 17, 29)
                line(u, 17, 11, 27, 11)
                line(u, 17, 17, 29, 17)
                line(u, 17, 23, 27, 23)
            }
            Glyph.KEYBOARD -> {
                path.addRect(4 * u, 9 * u, 30 * u, 26 * u, Path.Direction.CW)
                for (x in 9..25 step 4) dot(canvas, x * u, 15 * u, 1.2f * u)
                line(u, 11, 21, 23, 21)
            }
            Glyph.TYPING -> { // an A, checked
                line(u, 4, 26, 11, 8, 18, 26)
                line(u, 7, 20, 15, 20)
                line(u, 21, 15, 24, 18, 30, 11)
                line(u, 22, 26, 30, 26)
            }
            Glyph.BACKUP -> {
                line(u, 11, 28, 11, 7)
                line(u, 6, 12, 11, 7, 16, 12)
                line(u, 23, 6, 23, 27)
                line(u, 18, 22, 23, 27, 28, 22)
            }
            Glyph.ABOUT -> {
                path.addCircle(17 * u, 17 * u, 12 * u, Path.Direction.CW)
                dot(canvas, 17 * u, 11.5f * u, 1.3f * u)
                line(u, 17, 16, 17, 23)
            }
            Glyph.NEXT -> line(u, 12, 7, 22, 17, 12, 27)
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
