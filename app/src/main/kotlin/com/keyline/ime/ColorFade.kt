package com.keyline.ime

import android.animation.ValueAnimator

/** Fades from one set of colors to another, so that a new theme doesn't come as a flash. */
internal class ColorFade {
    private var animator: ValueAnimator? = null

    /** Calls [step] with how far along it is, the last time with 1. Replaces a fade under way. */
    fun start(step: (Float) -> Unit) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FADE_MS
            addUpdateListener { step(it.animatedValue as Float) }
            start()
        }
    }

    /** Goes straight to the end. */
    fun finish() {
        animator?.end()
        animator = null
    }

    private companion object {
        const val FADE_MS = 220L
    }
}
