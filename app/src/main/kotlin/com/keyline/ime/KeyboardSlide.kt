package com.keyline.ime

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min

/**
 * A change of keyboard under way: a picture of it before and after, and their
 * heights. While it runs the view is as tall as the taller, the app stays laid
 * out for the shorter, and both are drawn, cross-fading, anchored to the moving
 * top edge.
 */
internal class KeyboardSlide(
    private val from: Bitmap,
    private val to: Bitmap?,
    private val fromHeight: Float,
    private val toHeight: Float,
) {
    val tallest = max(fromHeight, toHeight)
    val shortest = min(fromHeight, toHeight)
    private val animator = ValueAnimator.ofFloat(0f, 1f)
    private var progress = 0f

    fun start(onFrame: () -> Unit, onEnd: () -> Unit) {
        animator.duration = SLIDE_MS
        animator.interpolator = DecelerateInterpolator(1.5f)
        animator.addUpdateListener {
            progress = it.animatedValue as Float
            onFrame()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                onEnd()
                from.recycle()
                to?.recycle()
            }
        })
        animator.start()
    }

    /** Ends it at once, on the new keyboard. */
    fun cancel() = animator.cancel()

    /**
     * The top edge moves from the old height to the new, the old keyboard fading
     * into the new, down to [bottom] in a view [w] by [h]. Where both are alike
     * (the suggestion bar), nothing changes.
     */
    fun draw(c: Canvas, paint: Paint, background: Int, bottom: Float, w: Float, h: Float) {
        val edge = bottom - (fromHeight + (toHeight - fromHeight) * progress)
        paint.color = background
        c.drawRect(0f, edge, w, h, paint)
        c.save()
        c.clipRect(0f, edge, w, bottom)
        // The old one as it was, the new one over it, and the old one's extra
        // height fading to background: old (1 - t) plus new t everywhere.
        c.drawBitmap(from, 0f, edge, null)
        paint.alpha = (255 * progress).toInt()
        if (to != null) c.drawBitmap(to, 0f, edge, paint)
        if (fromHeight > toHeight) c.drawRect(0f, edge + toHeight, w, edge + fromHeight, paint)
        paint.alpha = 255
        c.restore()
    }

    private companion object {
        const val SLIDE_MS = 200L
    }
}
