package com.keyline.ime

import android.graphics.PointF
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import kotlin.math.abs

/** How far a bar or grid is scrolled, by a finger and then by its own momentum. */
internal class Scroll(private val view: View, private val vertical: Boolean = false) {
    var position = 0f
    private val scroller = OverScroller(view.context)

    /** Stops it where it is. */
    fun stop() = scroller.forceFinished(true)

    /** Back to the start. */
    fun reset() {
        stop()
        position = 0f
    }

    /**
     * Follows [p], as far as [max], once it has moved past [slop]. Returns
     * whether it has just started to.
     */
    fun drag(p: Pointer, max: Float, slop: Int): Boolean {
        val moved = if (vertical) p.dy else p.dx
        val starts = !p.scrolling && abs(moved) > slop
        if (starts) p.scrolling = true
        if (p.scrolling) {
            position = (p.scrollStart - moved).coerceIn(0f, max)
            view.invalidate()
        }
        return starts
    }

    /** The finger let go, at [speed]: carries on, as far as [max]. */
    fun fling(speed: PointF?, max: Float) {
        if (speed == null) return
        if (vertical) {
            scroller.fling(0, position.toInt(), 0, (-speed.y).toInt(), 0, 0, 0, max.toInt())
        } else {
            scroller.fling(position.toInt(), 0, (-speed.x).toInt(), 0, 0, max.toInt(), 0, 0)
        }
        view.postInvalidateOnAnimation()
    }

    /** Moves on to now, if it is carrying on. */
    fun step() {
        if (!scroller.computeScrollOffset()) return
        position = (if (vertical) scroller.currY else scroller.currX).toFloat()
        view.postInvalidateOnAnimation()
    }
}

/** How fast a drag is going. */
internal class DragSpeed {
    private var tracker: VelocityTracker? = null

    fun start() {
        stop()
        tracker = VelocityTracker.obtain()
    }

    fun add(e: MotionEvent) {
        tracker?.addMovement(e)
    }

    /** The speed at the end of the drag, in pixels a second, or null if none was followed. */
    fun end(): PointF? {
        val speed = tracker?.run {
            computeCurrentVelocity(1000)
            PointF(xVelocity, yVelocity)
        }
        stop()
        return speed
    }

    fun stop() {
        tracker?.recycle()
        tracker = null
    }
}
