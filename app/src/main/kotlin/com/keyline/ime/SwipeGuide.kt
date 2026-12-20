package com.keyline.ime

import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Lines out from where the finger went down, each ending in a circle with what
 * that swipe does: delete a word, space, the full keyboard (or, from the
 * strip's numbers, its letters), and enter if that
 * swipe is on. Cyan runs along the line the finger is heading down, and its
 * circle swells and lights once letting go there would act. The rest stay faint.
 *
 * It appears only once the finger heads up, the swipes that are easy to mix up;
 * quick swipes left and right for delete and space don't bring it up. The
 * circles open outward as it fades in, then it stays until the finger lifts.
 */
internal class SwipeGuide(private val look: Look) {
    private val pen = look.pen
    private val icons = look.icons
    private val colors get() = look.colors
    private val touchSlop = look.sizes.touchSlop
    private val swipe = look.sizes.swipe

    /** The see-through room above the keyboard that the circles may reach into. */
    private val band = look.sizes.band

    /** The swipes, in the order they're drawn, and which way each goes. */
    private enum class Way(val x: Float, val y: Float) {
        LEFT(-1f, 0f), RIGHT(1f, 0f), UP(0f, -1f), ENTER(DIAGONAL, -DIAGONAL)
    }

    /** What the guide shows for one finger, easing from frame to frame. */
    class State {
        /** Its strength: it shows once the finger heads up, then stays. */
        var strength = 0f

        /** For each swipe: how lit its circle is, and how far along its line the cyan is. */
        val lit = FloatArray(4)
        val run = FloatArray(4)
        var at = 0L
    }

    /** Set while drawing if anything is still moving. */
    private var moving = false

    /** Whether a finger moved by [dx], [dy] has brought the guide up in full. */
    fun isFull(dx: Float, dy: Float) = headingUp(dx, dy) && hypot(dx, dy) >= touchSlop + pen.dp(FADE_IN_DP)

    /** More than 25 degrees above level, either way. */
    private fun headingUp(dx: Float, dy: Float) = dy < 0 && -dy > abs(dx) * 0.47f // tan 25 degrees

    /**
     * The swipe the finger is heading for, by the same rules as letting go, or
     * null; [reach] says whether it is far enough yet.
     */
    private fun heading(dx: Float, dy: Float, up: Boolean, enter: Boolean): Way? = when {
        hypot(dx, dy) <= touchSlop -> null
        enter && angleOf(dx, dy) in ENTER_ANGLES -> Way.ENTER
        abs(dx) > abs(dy) -> if (dx < 0) Way.LEFT else Way.RIGHT
        else -> if (up && dy < 0) Way.UP else null
    }

    /** How near the finger is to making a swipe: 1 once letting go would do it. */
    private fun reach(way: Way, dx: Float, dy: Float): Float {
        val d = when (way) {
            Way.ENTER -> hypot(dx, dy)
            Way.UP -> -dy
            else -> abs(dx)
        }
        return ((d - touchSlop) / (swipe - touchSlop)).coerceIn(0f, 1f)
    }

    /**
     * Draws the guide for [p], if it is up, on a keyboard [width] by [height].
     * [enterLabel] is the enter swipe's label, or null if that swipe is off;
     * [toLetters], the swipe up goes from numbers to letters.
     * Returns whether it is still moving, and wants another frame.
     */
    fun draw(c: Canvas, p: Pointer, width: Float, height: Float, enterLabel: String?, toLetters: Boolean): Boolean {
        val paint = pen.paint
        val state = p.guide
        val enter = enterLabel != null
        val dx = p.dx
        val dy = p.dy
        if (headingUp(dx, dy) || state.strength > 0f) {
            val grow = (hypot(dx, dy) - touchSlop) / pen.dp(FADE_IN_DP)
            state.strength = max(state.strength, grow.coerceIn(0f, 1f))
        }
        val a = state.strength
        if (a <= 0f) return false
        val up = p.region == Region.STRIP // only the strip has a swipe up
        val heading = heading(dx, dy, up, enter)
        val reach = if (heading == null) 0f else reach(heading, dx, dy)

        // Ease each line and circle toward where it should be.
        moving = false
        val now = SystemClock.uptimeMillis()
        val dt = if (state.at == 0L) 0f else min(48, now - state.at) / 1000f
        state.at = now
        for (way in Way.entries) {
            val i = way.ordinal
            state.lit[i] = ease(state.lit[i], if (way == heading && reach >= 1f) 1f else 0f, dt * 18)
            state.run[i] = ease(state.run[i], if (way == heading) reach else 0f, dt * 24)
        }

        // The letters recede behind it.
        paint.color = colors.background
        paint.alpha = (210 * a).toInt()
        c.drawRect(0f, 0f, width, height, paint)
        paint.alpha = 255

        val small = pen.dp(24)
        val big = pen.dp(29)
        val pad = big + pen.dp(4)
        val endX = FloatArray(4) { max(pad, min(width - pad, p.downX + Way.entries[it].x * pen.dp(92))) }
        val endY = FloatArray(4) { max(-band + pad, p.downY + Way.entries[it].y * pen.dp(92)) }
        if (enter && up) {
            // Near the right edge, the keyboard's circle moves aside for enter's.
            val apart = big + small + pen.dp(9)
            val y = endY[Way.ENTER.ordinal] - endY[Way.UP.ordinal]
            if (abs(y) < apart) {
                val x = sqrt(apart * apart - y * y)
                endX[Way.UP.ordinal] = min(endX[Way.UP.ordinal], endX[Way.ENTER.ordinal] - x)
            }
        }
        val room = swipe + pen.dp(12) // less than this to the edge, and there is no swiping that way
        val open = 0.55f + 0.45f * (1f - (1f - a) * (1f - a) * (1f - a))
        for (way in Way.entries) {
            val there = when (way) {
                Way.UP -> up
                Way.ENTER -> enter
                Way.LEFT -> p.downX >= room
                Way.RIGHT -> p.downX <= width - room
            }
            if (!there) continue
            val i = way.ordinal
            val r = small + (big - small) * state.lit[i]
            val lx = (endX[i] - p.downX) * open
            val ly = (endY[i] - p.downY) * open
            drawLine(c, p, lx, ly, r, state.run[i], a)
            drawCircle(c, way, p.downX + lx, p.downY + ly, r, state.lit[i], a, enterLabel, toLetters)
        }
        return moving
    }

    /** The line, from just off the finger to a circle of radius [r] at [lx], [ly], and the cyan along it. */
    private fun drawLine(c: Canvas, p: Pointer, lx: Float, ly: Float, r: Float, run: Float, a: Float) {
        val stroke = pen.stroke
        val l = max(1f, hypot(lx, ly))
        val ux = lx / l
        val uy = ly / l
        val from = pen.dp(18)
        val to = l - r - pen.dp(5)
        if (to <= from) return
        val x = p.downX + ux * from
        val y = p.downY + uy * from
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeWidth = pen.dp(1.5f)
        stroke.color = colors.text
        stroke.alpha = (72 * a).toInt()
        c.drawLine(x, y, p.downX + ux * to, p.downY + uy * to, stroke)
        if (run > 0.02f) {
            val end = from + (to - from) * run
            stroke.strokeWidth = pen.dp(3)
            stroke.color = colors.accent
            stroke.alpha = (255 * a).toInt()
            c.drawLine(x, y, p.downX + ux * end, p.downY + uy * end, stroke)
        }
        stroke.strokeCap = Paint.Cap.SQUARE
        stroke.strokeWidth = pen.dp(Pen.LINE_DP)
    }

    /** The circle, and its icon, larger than on the keys. */
    private fun drawCircle(
        c: Canvas, way: Way, x: Float, y: Float, r: Float, lit: Float, a: Float, enterLabel: String?,
        toLetters: Boolean,
    ) {
        val paint = pen.paint
        val stroke = pen.stroke
        paint.color = blend(colors.bar, colors.accent, lit)
        paint.alpha = (255 * a).toInt()
        c.drawCircle(x, y, r, paint)
        val fg = blend(colors.text, colors.accentText, lit)
        paint.color = fg
        paint.alpha = (255 * a).toInt()
        stroke.color = fg
        stroke.alpha = (255 * a).toInt()
        val scale = 1.25f + 0.2f * lit
        c.save()
        c.scale(scale, scale, x, y)
        when (way) {
            Way.LEFT -> icons.backspace(c, x, y)
            Way.RIGHT -> icons.space(c, x, y)
            Way.UP -> if (toLetters) {
                paint.textSize = pen.sp(13)
                pen.centered(c, "abc", x, y)
            } else {
                icons.keyboard(c, x, y)
            }
            Way.ENTER -> icons.enter(c, x, y, enterLabel.orEmpty())
        }
        c.restore()
        paint.alpha = 255
        stroke.alpha = 255
    }

    /** [v] moved [part] of the way to [to], asking for another frame until it's there. */
    private fun ease(v: Float, to: Float, part: Float): Float {
        val next = v + (to - v) * min(1f, part)
        if (abs(to - next) < 0.01f) return to
        moving = true
        return next
    }

    companion object {
        /** How far past a tap's slop the finger goes up for the guide to be in full, in dp. */
        private const val FADE_IN_DP = 20

        /** The square root of a half: 45 degrees. */
        private const val DIAGONAL = 0.70710677f

        /** The swipe up and to the right: flatter is space; steeper is the full keyboard. */
        val ENTER_ANGLES = 25.0..70.0

        /** Which way a finger moved, in degrees above level to the right. */
        fun angleOf(dx: Float, dy: Float): Double = Math.toDegrees(atan2(-dy.toDouble(), dx.toDouble()))
    }
}
