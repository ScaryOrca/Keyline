package com.keyline.engine

import kotlin.math.abs

/**
 * A language's letters, and where each is on the one-dimensional strip.
 *
 * Every key of the language's keyboard is projected onto the horizontal axis,
 * keeping the stagger of a physical keyboard for the order, so the strip reads
 * q a z w s x e d c ... and anyone who knows QWERTY already knows roughly where
 * each letter is. The letters are then spaced evenly in that order. Positions
 * are in key widths, from 0 to [WIDTH].
 *
 * Letters are numbered a to z (0-25), then the letters some languages add, in
 * the order of [ALPHABET]: ñ is 26 in every layout that has it, so what is
 * learned about a letter holds in each.
 */
class Layout private constructor(
    /** The letter keys, row by row, as on the full keyboard. */
    val rows: List<String>,
    /** The strip's order, left to right; null for the keyboard's, projected. */
    order: String?,
) {
    /** How many letters: 26, and one more for each the language adds. */
    val size: Int = 26 + rows.sumOf { row -> row.count { it !in 'a'..'z' } }

    private val x = FloatArray(size)
    private val row = IntArray(size)

    /** Letter indices sorted by position along the strip. */
    private val order: IntArray

    init {
        val projected = FloatArray(size)
        for ((r, letters) in rows.withIndex()) {
            for ((i, c) in letters.withIndex()) {
                val l = index(c)
                require(l >= 0) { "$c is not a letter of the alphabet" }
                projected[l] = ROW_OFFSET[r] + i + 0.5f
                row[l] = r
            }
        }
        this.order = order?.map { index(it) }?.toIntArray() ?: (0 until size).sortedBy { projected[it] }.toIntArray()
        require(this.order.sorted() == (0 until size).toList()) { "the order must have every letter once" }
        // Then even spacing in that order, as Minuum did: the stagger's alternating
        // quarter- and half-key gaps made the letters clump (qa, zws, xed, ...).
        for (i in 0 until size) x[this.order[i]] = (i + 0.5f) * WIDTH / size
    }

    /** Position of a letter (0 = 'a') along the strip, in key widths. */
    fun x(letter: Int): Float = x[letter]

    /** Keyboard row of a letter: 0 top, 1 home, 2 bottom. */
    fun row(letter: Int): Int = row[letter]

    /** The letter at position [i] of the strip, left to right. */
    fun atRank(i: Int): Int = order[i]

    /** Where a letter sits in the left-to-right strip order. */
    fun rankOf(letter: Int): Int = order.indexOf(letter)

    /** The letter whose center is closest to [x]. */
    fun nearest(x: Float): Int = (0 until size).minBy { abs(x(it) - x) }

    /** Letter index of [c], either case, or -1 if it is not one of this layout's letters. */
    fun index(c: Char): Int = when (c) {
        in 'a'..'z' -> c - 'a'
        in 'A'..'Z' -> c - 'A'
        else -> ALPHABET.indexOf(c.lowercaseChar()).takeIf { it in 0 until size } ?: -1
    }

    /** The letter, in lower case. */
    fun char(letter: Int): Char = ALPHABET[letter]

    /** The plain letter an added one looks like, as n for ñ; for a to z, the letter itself. */
    fun plainOf(letter: Int): Int = if (letter < 26) letter else PLAIN[letter - 26] - 'a'

    /** Whether [c] is a letter of its own here, rather than one with an accent: ñ in Spanish. */
    fun isOwnLetter(c: Char): Boolean = index(c) >= 0

    /** The same letters with the strip in another [order], for trying one out. */
    fun withOrder(order: String) = Layout(rows, order)

    companion object {
        const val WIDTH = 10f

        /** Every letter any layout has, by index: a to z, then those languages add. */
        const val ALPHABET = "abcdefghijklmnopqrstuvwxyzñ"

        /** The plain letter each added one looks like, in [ALPHABET]'s order. */
        private const val PLAIN = "n"

        /** The most letters a layout has. */
        const val MAX_LETTERS = ALPHABET.length

        private val ROW_OFFSET = floatArrayOf(0f, 0.25f, 0.75f)

        /** The strip of a keyboard with these [rows] of letter keys. */
        fun of(rows: List<String>) = Layout(rows, null)

        val ENGLISH = of(listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"))

        /** Spanish keyboards have ñ right of l: on the strip, the far right end. */
        val SPANISH = of(listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"))
    }
}
