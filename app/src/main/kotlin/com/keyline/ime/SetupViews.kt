package com.keyline.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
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
    /** A button not chosen, among several. */
    val segment: Int,
    val danger: Int,
) {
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

/** An accent to choose: a square of it, framed if it is the one chosen. */
@SuppressLint("ViewConstructor")
internal class Swatch(context: Context, colors: SetupColors, private val color: Int, private val chosen: Boolean) :
    SetupView(context, colors) {
    override fun onDraw(canvas: Canvas) {
        fun square(half: Float) =
            canvas.drawRect(width / 2f - half, height / 2f - half, width / 2f + half, height / 2f + half, paint)
        if (chosen) {
            paint.color = colors.text
            square(dp(20f))
            paint.color = colors.surface
            square(dp(18f))
        }
        paint.color = color
        square(dp(14f))
    }
}

/** The keyboard itself, as the settings have it, to look at and not to touch. */
@SuppressLint("ViewConstructor")
internal class KeyboardPreview(context: Context) : FrameLayout(context) {
    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    /** Draws it afresh, the strip or the full keyboard. */
    fun show(full: Boolean) {
        removeAllViews()
        val keyboard = KeylineView(context).apply {
            compact = Prefs.compact(context)
            enterGesture = Prefs.enterGesture(context)
            numberRow = Prefs.numberRow(context)
            hideComma = Prefs.hideComma(context)
            if (full) setBase(KeylineView.BASE_FULL)
            setSuggestions(arrayOf("weather", "wealthy", "weathered"), 0, 3)
            if (!full) setTapMarks("weather".mapIndexed { i, c -> Layout.x(c - 'a') + MISSES[i] })
        }
        // Without the see-through band, which is for popups.
        addView(keyboard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = -keyboard.bandHeight
        })
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = true

    /** Not for the keyboard, which would leave room for the navigation bar. */
    override fun dispatchApplyWindowInsets(insets: WindowInsets) = insets

    private companion object {
        val MISSES = floatArrayOf(0.13f, -0.09f, 0.15f, -0.11f, 0.08f, -0.17f, 0.11f)
    }
}

/** A small picture of the strip keyboard, or compact (no bottom row). */
@SuppressLint("ViewConstructor")
internal class TileView(
    context: Context,
    colors: SetupColors,
    val compact: Boolean,
    /** With other colors, for the half of it past a slant: a theme that is light or dark. */
    private val others: SetupColors? = null,
) : SetupView(context, colors) {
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
        draw(canvas, others)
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

/** The strip, staggered and coloured as on the keyboard, with taps spelling "keyline". */
@SuppressLint("ViewConstructor")
internal class StripView(context: Context, colors: SetupColors, font: Typeface) : SetupView(context, colors) {
    private val rowColors = intArrayOf(
        colors.letters,
        blend(colors.letters, colors.accent, 0.35f),
        blend(colors.letters, colors.accent, 0.7f),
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
        paint.color = blend(colors.bg, colors.text, 0.04f)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = colors.line
        canvas.drawRect(0f, 0f, w, dp(1f), paint)
        canvas.drawRect(0f, h - dp(1f), w, h, paint)

        setTextSize(11)
        paint.color = blend(colors.bg, colors.dim, 0.75f)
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
