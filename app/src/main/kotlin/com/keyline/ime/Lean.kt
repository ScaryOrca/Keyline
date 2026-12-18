package com.keyline.ime

import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * The characters lean after a finger swiping sideways, as if on elastic: by up
 * to 10dp, those nearest where it went down most. Let go, they spring back
 * with a small wobble. One spring for all.
 */
internal class Lean(private val pen: Pen) {
    private var offset = 0f
    private var speed = 0f

    /** Where the swipe started, which stays for the spring back. */
    private var fromX = 0f
    private var fromY = 0f
    private var steppedAt = 0L

    /**
     * Moves the spring on to now, toward the swiping finger's pull (or none).
     * Returns whether it is still moving.
     */
    fun step(swiping: Pointer?): Boolean {
        var target = 0f
        if (swiping != null) {
            target = (swiping.dx * 0.18f).coerceIn(-pen.dp(10), pen.dp(10))
            fromX = swiping.downX
            fromY = swiping.downY
        }
        val now = SystemClock.uptimeMillis()
        val dt = min(48, now - steppedAt) / 1000f
        steppedAt = now
        if (target == 0f && abs(offset) < pen.dp(0.05f) && abs(speed) < pen.dp(1)) {
            offset = 0f
            speed = 0f
            return false
        }
        // Stiff, lightly damped: it follows quickly and overshoots a little coming back.
        var t = 0f
        while (t < dt) {
            val h = min(STEP, dt - t)
            speed += (380f * (target - offset) - 14f * speed) * h
            offset += speed * h
            t += STEP
        }
        return true
    }

    /** How far the character at [x], [y] leans now. */
    fun at(x: Float, y: Float): Float {
        if (offset == 0f) return 0f
        val ax = (x - fromX) / pen.dp(120)
        val ay = (y - fromY) / pen.dp(90)
        return offset * (0.35f + 0.65f * exp(-ax * ax - ay * ay))
    }

    private companion object {
        /** The spring is worked out in steps this long, in seconds. */
        const val STEP = 1 / 240f
    }
}
