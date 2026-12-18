package com.keyline.engine

import kotlin.math.abs

/**
 * The one-dimensional letter layout.
 *
 * Every QWERTY key is projected onto the horizontal axis, keeping the stagger of
 * a physical keyboard for the order, so the strip reads q a z w s x e d c ... and
 * anyone who knows QWERTY already knows roughly where each letter is. The letters
 * are then spaced evenly in that order. Positions are in key widths, from 0 to
 * [WIDTH].
 */
object Layout {
    const val LETTERS = 26
    const val WIDTH = 10f

    private val ROWS = arrayOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val ROW_OFFSET = floatArrayOf(0f, 0.25f, 0.75f)

    private val x = FloatArray(LETTERS)
    private val row = IntArray(LETTERS)

    /** Letter indices sorted by position along the strip. */
    private val order: IntArray

    init {
        for ((r, letters) in ROWS.withIndex()) {
            for ((i, c) in letters.withIndex()) {
                x[c - 'a'] = ROW_OFFSET[r] + i + 0.5f
                row[c - 'a'] = r
            }
        }
        order = (0 until LETTERS).sortedBy { x[it] }.toIntArray()
        // Then even spacing in that order, as Minuum did: the stagger's alternating
        // quarter- and half-key gaps made the letters clump (qa, zws, xed, ...).
        for (i in 0 until LETTERS) x[order[i]] = (i + 0.5f) * WIDTH / LETTERS
    }

    /** Position of a letter (0 = 'a') along the strip, in key widths. */
    @JvmStatic
    fun x(letter: Int): Float = x[letter]

    /** QWERTY row of a letter: 0 top, 1 home, 2 bottom. */
    @JvmStatic
    fun row(letter: Int): Int = row[letter]

    /** The letter at position [i] of the strip, left to right. */
    @JvmStatic
    fun atRank(i: Int): Int = order[i]

    /** Where a letter sits in the left-to-right strip order. */
    @JvmStatic
    fun rankOf(letter: Int): Int = order.indexOf(letter)

    /** The letter whose centre is closest to [x]. */
    @JvmStatic
    fun nearest(x: Float): Int = (0 until LETTERS).minBy { abs(x(it) - x) }

    /** Letter index of [c], or -1 if it is not an ASCII letter. */
    @JvmStatic
    fun index(c: Char): Int = when (c) {
        in 'a'..'z' -> c - 'a'
        in 'A'..'Z' -> c - 'A'
        else -> -1
    }
}
