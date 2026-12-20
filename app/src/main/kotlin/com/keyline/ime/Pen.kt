package com.keyline.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue

/** What the keyboard is drawn with: its paints, its fonts and its measures. */
internal class Pen(private val context: Context) {
    private val density = context.resources.displayMetrics.density

    /** The bundled font. Host Grotesk reads heavy, so a step lighter than usual. */
    val regular = bundledFont(context, 400, "sans-serif")

    /** Bolder, for the best suggestion. */
    val medium = bundledFont(context, 600, "sans-serif-medium")

    /** Lighter, for the full keyboard's letters. */
    val light = bundledFont(context, 350, "sans-serif")

    /** For text and filled shapes. */
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = regular }

    /** For the icons' lines. */
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(LINE_DP)
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.MITER
    }

    fun dp(v: Float): Float = v * density

    fun dp(v: Int): Float = v * density

    fun sp(v: Int): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v.toFloat(), context.resources.displayMetrics)

    /** Lines with round ends and corners, as the emoji panel's icons have, or plain ones. */
    fun roundLines(round: Boolean) {
        stroke.strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.SQUARE
        stroke.strokeJoin = if (round) Paint.Join.ROUND else Paint.Join.MITER
    }

    /** [text] centered on a point. */
    fun centered(c: Canvas, text: String, x: Float, y: Float) = aligned(c, Paint.Align.CENTER, text, x, y)

    /** A small note in the middle of somewhere empty. */
    fun note(c: Canvas, text: String, x: Float, y: Float, color: Int) {
        paint.textSize = sp(14)
        paint.color = color
        centered(c, text, x, y)
    }

    /** [text] starting at [x], centered on [y]. */
    fun fromLeft(c: Canvas, text: String, x: Float, y: Float) = aligned(c, Paint.Align.LEFT, text, x, y)

    /** [text] ending at [x], centered on [y]. */
    fun toRight(c: Canvas, text: String, x: Float, y: Float) = aligned(c, Paint.Align.RIGHT, text, x, y)

    private fun aligned(c: Canvas, align: Paint.Align, text: String, x: Float, y: Float) {
        paint.textAlign = align
        val m = paint.fontMetrics
        c.drawText(text, x, y - (m.ascent + m.descent) / 2f, paint)
    }

    /** [text], cut short with an ellipsis if it's wider than [maxWidth]. */
    fun ellipsize(text: String, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var s = text
        while (s.length > 1 && paint.measureText("$s…") > maxWidth) s = s.dropLast(1)
        return "$s…"
    }

    companion object {
        /** How thick the icons' lines are. */
        const val LINE_DP = 1.6f
    }
}

/** The bundled font: Host Grotesk, variable. */
internal const val FONT_FILE = "fonts/HostGrotesk.ttf"

/** The bundled font at [weight], or the system font if it can't be loaded. */
internal fun bundledFont(context: Context, weight: Int, fallback: String): Typeface {
    val bundled = try {
        Typeface.Builder(context.assets, FONT_FILE).setFontVariationSettings("'wght' $weight").build()
    } catch (_: RuntimeException) {
        null
    }
    return bundled ?: Typeface.create(fallback, Typeface.NORMAL)
}
