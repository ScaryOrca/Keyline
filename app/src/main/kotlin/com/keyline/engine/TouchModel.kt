package com.keyline.engine

import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * P(touch position | intended letter).
 *
 * Each letter's taps are modeled as a Gaussian along the strip, centered on the
 * letter's position plus a learned per-letter bias, with a shared learned
 * spread. A small uniform component absorbs wild taps, so a single stray touch
 * cannot rule a word out.
 *
 * The model adapts to its user: every word the user accepts tells us which
 * letter each tap was aimed at, and the residuals update the bias and spread.
 * The same fingers type every language, so it is shared by all: each letter's
 * bias is measured from where that letter is in the layout it was typed on.
 */
class TouchModel {
    private val bias = FloatArray(Layout.MAX_LETTERS)
    private var variance = DEFAULT_SIGMA * DEFAULT_SIGMA

    var observations = 0L
        private set

    val sigma: Float
        get() = sqrt(variance.toDouble()).toFloat()

    /** Where taps aimed at [letter] land on average, on [layout]. */
    fun mean(letter: Int, layout: Layout): Float = layout.x(letter) + bias[letter]

    /** Fills `out[letter]` with log P(x | letter) for every letter of [layout]. */
    fun logLikelihoods(x: Float, layout: Layout, out: FloatArray) {
        val spread = variance.toDouble()
        val norm = 1.0 / sqrt(2 * PI * spread)
        val floor = (OUTLIER / Layout.WIDTH).toDouble()
        for (l in 0 until layout.size) {
            val d = (x - mean(l, layout)).toDouble()
            val p = (1 - OUTLIER) * norm * exp(-d * d / (2 * spread)) + floor
            out[l] = ln(p).toFloat()
        }
    }

    /** Learns from a tap at [x] on [layout] that the user confirmed was aimed at [letter]. */
    fun observe(x: Float, letter: Int, layout: Layout) {
        val residual = x - layout.x(letter)
        val b = bias[letter] + BIAS_RATE * (residual - bias[letter])
        bias[letter] = b.coerceIn(-MAX_BIAS, MAX_BIAS)
        val e = residual - bias[letter]
        observations++
        // Leave clear misses out of the spread estimate; the outlier term covers them.
        if (e * e > 9 * variance) return
        variance = clampVariance(variance + VARIANCE_RATE * (e * e - variance))
    }

    fun reset() {
        bias.fill(0f)
        variance = DEFAULT_SIGMA * DEFAULT_SIGMA
        observations = 0
    }

    /** One line: the layout, variance, observation count, then a bias for each letter of [Layout.ALPHABET]. */
    fun serialize(): String = buildString {
        append(LAYOUT_TAG).append(' ')
        append(String.format(Locale.ROOT, "%.5f %d", variance, observations))
        for (b in bias) append(String.format(Locale.ROOT, " %.5f", b))
    }

    /** Loads a [serialize]d line; a damaged one changes nothing. */
    fun deserialize(line: String) {
        var p = line.trim().split(' ')
        val sameLayout = p[0] == LAYOUT_TAG
        if (sameLayout) p = p.drop(1)
        // Saved before there were letters after z, those have none.
        if (p.size !in 2 + 26..2 + Layout.MAX_LETTERS) return
        val v = p[0].toFloatOrNull() ?: return
        val n = p[1].toLongOrNull() ?: return
        val b = p.drop(2).map { it.toFloatOrNull() ?: return }
        variance = clampVariance(v)
        observations = n
        // Biases from another layout are measured against the old positions.
        for (l in bias.indices) bias[l] = if (sameLayout) b.getOrElse(l) { 0f } else 0f
    }

    private fun clampVariance(v: Float) = v.coerceIn(MIN_SIGMA * MIN_SIGMA, MAX_SIGMA * MAX_SIGMA)

    companion object {
        const val DEFAULT_SIGMA = 0.5f
        private const val MIN_SIGMA = 0.2f
        private const val MAX_SIGMA = 1.2f
        private const val MAX_BIAS = 0.75f

        /** Probability mass given to "the tap could have been anywhere". */
        private const val OUTLIER = 0.02f
        private const val BIAS_RATE = 0.05f
        private const val VARIANCE_RATE = 0.01f

        /**
         * The layout the biases are measured against. Saved models from another keep
         * their spread but start their biases again.
         */
        private const val LAYOUT_TAG = "even"
    }
}
