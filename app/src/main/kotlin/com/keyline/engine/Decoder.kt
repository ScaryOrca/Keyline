package com.keyline.engine

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Turns a sequence of imprecise taps into ranked words with Bayes' rule:
 *
 * ```
 *   P(word | taps, prev)  ∝  P(word | prev) · Π_i P(x_i | word[i])
 * ```
 *
 * Each tap is scored against every letter once, then every vocabulary word
 * whose length matches is scored by summing its letters' log likelihoods.
 * Longer words are scored the same way on their first letters, to offer
 * completions. A letter picked exactly (from the magnifier) is treated as
 * certain.
 *
 * Typing slips are forgiven once per word, at a cost ([editPenalty]): a word one
 * letter longer than the taps, with one letter (not its last) never tapped, and a
 * word one letter shorter, with one ordinary tap extra. Each is scored on its
 * best alignment.
 *
 * A missed space is also forgiven ([splitPenalty]): for 4 or more taps, every
 * split into two words is tried ("ofthe" as "of the"), the second word in the
 * context of the first.
 */
class Decoder(
    val languageModel: LanguageModel,
    val touchModel: TouchModel,
) {
    /** Log cost of one skipped letter or extra tap; negative infinity turns slips off. */
    var editPenalty = DEFAULT_EDIT_PENALTY

    /** Log cost of a missed space; negative infinity turns splitting off. */
    var splitPenalty = DEFAULT_SPLIT_PENALTY

    /**
     * Log cost of a letter added to a layout (ñ) typed as the plain one it looks like
     * (n), as on a keyboard without it; negative infinity reads only its own key.
     */
    var plainPenalty = DEFAULT_PLAIN_PENALTY

    /** Log likelihoods of pressing each key of the full keyboard meaning each letter: see [nearKeys]. */
    private val near = nearKeys(languageModel.layout)

    /** Which words follow the one before; all false between calls. */
    private var isSeen = BooleanArray(0)

    class Tap private constructor(
        val x: Float,
        /** Letter index the user picked exactly, or -1 for an ordinary tap. */
        val exact: Int,
        /**
         * A key pressed on the full keyboard: [exact] is the key, but the keys
         * around it (on the QWERTY grid) are possible slips, and it may be an
         * extra tap.
         */
        val near: Boolean,
        /** The accented letter picked by holding the key, lower case: certain, unlike the key alone. */
        val accent: Char? = null,
    ) {
        val isExact: Boolean
            get() = exact >= 0

        companion object {
            /** A key pressed on the full keyboard, which may have been a neighbor. */
            fun key(letter: Int, layout: Layout) = Tap(layout.x(letter), letter, near = true)

            /** A letter of a word from the full keyboard's keys, plain or with an accent; null for other characters. */
            fun key(c: Char, layout: Layout): Tap? {
                val letter = LanguageModel.letterOf(c, layout)
                if (letter < 0) return null
                val accent = c.lowercaseChar().takeIf { layout.index(it) < 0 }
                return Tap(layout.x(letter), letter, near = true, accent)
            }

            fun at(x: Float) = Tap(x, -1, near = false)

            fun exactly(letter: Int, layout: Layout) = Tap(layout.x(letter), letter, near = false)

            /** A letter picked exactly, plain or with an accent (é); null for other characters. */
            fun exactly(c: Char, layout: Layout): Tap? {
                val letter = LanguageModel.letterOf(c, layout)
                if (letter < 0) return null
                return Tap(layout.x(letter), letter, near = false, c.lowercaseChar().takeIf { layout.index(it) < 0 })
            }
        }
    }

    enum class Kind {
        WORD,
        COMPLETION,

        /** The most likely letter for each tap, not in the vocabulary. */
        LITERAL,

        /** Two words, for taps that missed the space between them; the word has a space in it. */
        SPLIT,
    }

    class Candidate internal constructor(val word: String, val score: Double, val kind: Kind) {
        override fun toString(): String = word + String.format(Locale.ROOT, "(%.2f)", score)
    }

    class Result internal constructor(
        /** Whole-word interpretations of the taps, best first, the literal string among them. */
        val words: List<Candidate>,
        /** Longer words that begin with an interpretation of the taps, best first. */
        val completions: List<Candidate>,
        /** The most likely letter for each tap, with any accent it was given. */
        val literal: String,
    ) {
        fun best(): Candidate? = words.firstOrNull()

        internal companion object {
            val EMPTY = Result(emptyList(), emptyList(), "")
        }
    }

    /**
     * What space should type instead of the letters pressed, for autocorrect on the
     * full keyboard: the best whole word, if the letters aren't a word themselves
     * and it's likelier than them as typed. A word of exactly those letters, but for
     * an apostrophe or accents ("im" for "I'm"), comes before any other. Accents typed
     * are never taken off. Null to keep the letters.
     */
    fun autocorrection(r: Result): Candidate? {
        val layout = languageModel.layout
        // No literal candidate means the letters are a word: keep them.
        val literal = r.words.firstOrNull { it.kind == Kind.LITERAL } ?: return null
        val letters = LanguageModel.plain(r.literal, layout)
        val accents = r.literal.filter { layout.index(it) < 0 }
        val words = r.words.filter { c ->
            (c.kind == Kind.WORD || c.kind == Kind.SPLIT) && accents.all { it in c.word.lowercase() }
        }
        val word = words.firstOrNull {
            it.kind == Kind.WORD && LanguageModel.plain(it.word, layout).replace("'", "").equals(letters, true)
        } ?: words.firstOrNull() ?: return null
        if (literal.word != r.literal) return null
        if (r.literal.length < 2) return null // "u" or "x" is meant as typed
        return word.takeIf { it.score > literal.score }
    }

    fun decode(taps: List<Tap>, prevWord: String?, maxWords: Int, maxCompletions: Int): Result {
        val n = taps.size
        if (n == 0) return Result.EMPTY
        val lm = languageModel
        val layout = lm.layout

        val table = Array(n) { FloatArray(layout.size) }
        val literal = StringBuilder(n)
        // Letters picked by hand (from the magnifier, or an accented key): fixed in place.
        val certain = BooleanArray(n) {
            val t = taps[it]
            t.isExact && (t.accent != null || !t.near)
        }
        val hasCertain = certain.any { it }
        // All from the full keyboard's keys: swaps and a missed last letter too.
        val keys = taps.all { it.near }
        val literalPrior = when {
            keys -> OOV_LOG_PRIOR + OOV_PER_KEY * max(0, n - OOV_SHORT)
            taps.all { it.isExact } -> OOV_LOG_PRIOR
            else -> OOV_LOG_PRIOR_STRIP
        }
        var literalScore = literalPrior
        var lowestBest = Float.MAX_VALUE // the weakest tap's best letter, for the extra-tap bound
        val droppable = BooleanArray(n)
        val upTo = DoubleArray(n + 1) // the most likelihood taps 0..k-1 can give, for the split bounds
        for (i in 0 until n) {
            val t = taps[i]
            val row = table[i]
            when {
                t.near && t.accent == null -> near[t.exact].copyInto(row)
                t.isExact -> {
                    row.fill(EXACT_MISS)
                    row[t.exact] = 0f
                }
                else -> touchModel.logLikelihoods(t.x, layout, row)
            }
            if (!t.isExact || t.near && t.accent == null) {
                for (l in 26 until layout.size) row[l] = max(row[l], row[layout.plainOf(l)] + plainPenalty.toFloat())
            }
            var best = 0
            for (l in 1 until layout.size) if (row[l] > row[best]) best = l
            literal.append(t.accent ?: layout.char(best))
            literalScore += row[best]
            upTo[i + 1] = upTo[i] + row[best]
            droppable[i] = !t.isExact || (t.near && t.accent == null) // a letter picked on purpose is never a slip
            if (droppable[i]) lowestBest = min(lowestBest, row[best])
        }
        // A letter picked by hand is certain, so no slip may add, drop or move one.
        val edits = n >= MIN_TAPS_FOR_EDIT && editPenalty > Double.NEGATIVE_INFINITY && !hasCertain
        val editCost = if (keys) KEY_EDIT else editPenalty

        // No word can score more likelihood than the best letter for every tap.
        val maxLikelihood = literalScore - literalPrior
        // Nor, with one tap left out, more than that less the weakest tap that can go.
        val maxWithoutOne =
            if (lowestBest == Float.MAX_VALUE) Double.NEGATIVE_INFINITY else maxLikelihood - lowestBest

        val context = lm.context(prevWord)
        val seen = context.seen
        val unseen = context.rest

        // Splits: firsts[k] are words for taps 0..k-1, seconds[k] words for taps k..n-1.
        val split = n >= MIN_TAPS_FOR_SPLIT && splitPenalty > Double.NEGATIVE_INFINITY && !hasCertain
        val firsts = Array(if (split) n else 0) { TopK(SPLIT_FIRSTS) }
        val seconds = Array(if (split) n else 0) { TopK(SPLIT_SECONDS) }

        val words = TopK(maxWords)
        val completions = TopK(if (n in MIN_TAPS_FOR_COMPLETION until MAX_TAPS) maxCompletions else 0)
        val letters = lm.letters
        val starts = lm.starts
        // Asked of every word, where a look in the map would be slow.
        if (isSeen.size < lm.size) isSeen = BooleanArray(lm.size * 5 / 4)
        for (w in seen.keys) isSeen[w] = true
        for (w in 0 until lm.size) {
            if (lm.isBlocked(w)) continue
            val from = starts[w]
            val len = starts[w + 1] - from
            // Any letter picked by hand must match the word at its own position.
            if (hasCertain) {
                var mismatch = false
                for (i in 0 until min(n, len)) {
                    if (certain[i] && letters[from + i].toInt() != taps[i].exact) {
                        mismatch = true
                        break
                    }
                }
                if (mismatch) continue
            }
            if (split && len < n && (len > 1 || isOneLetterWord(lm.word(w)))) {
                // As the first word (in context), and as the second (with its own prior
                // here, replaced by its prior after the first once the pairs are formed).
                val firstPrior = if (isSeen[w]) seen.getValue(w) else lm.logPrior(w) + unseen
                if (firsts[len].wouldAccept(firstPrior + upTo[len])) {
                    var s = firstPrior
                    for (i in 0 until len) s += table[i][letters[from + i].toInt()]
                    firsts[len].offer(w, s)
                }
                val k = n - len
                val ownPrior = lm.logPrior(w).toDouble()
                if (seconds[k].wouldAccept(ownPrior + upTo[n] - upTo[k])) {
                    var s = ownPrior
                    for (i in 0 until len) s += table[k + i][letters[from + i].toInt()]
                    seconds[k].offer(w, s)
                }
            }
            val extraTap = edits && len == n - 1
            if ((len < n && !extraTap) || len > n + MAX_COMPLETION_EXTRA) continue
            val skipped = edits && len == n + 1

            val prior = if (isSeen[w]) seen.getValue(w) else lm.logPrior(w) + unseen
            if (extraTap) {
                if (words.wouldAccept(prior + editCost + maxWithoutOne)) {
                    words.offer(w, prior + editCost + withExtraTap(table, letters, from, droppable))
                }
                continue
            }
            if (skipped && words.wouldAccept(prior + editCost + maxLikelihood)) {
                words.offer(w, prior + editCost + withSkippedLetter(table, letters, from, last = keys))
            }
            val target = if (len == n) words else completions
            if (target.capacity == 0 || !target.wouldAccept(prior + maxLikelihood)) continue
            var s = prior
            for (i in 0 until n) s += table[i][letters[from + i].toInt()]
            if (keys && edits && len == n) s = max(s, prior + KEY_SWAP + withSwap(table, letters, from))
            target.offer(w, s)
        }
        for (w in seen.keys) isSeen[w] = false

        val wordList = words.toCandidates(lm, Kind.WORD)
        if (split) addSplits(wordList, firsts, seconds, maxWords)
        addLiteral(wordList, literal.toString(), literalScore + unseen, maxWords)
        return Result(wordList, completions.toCandidates(lm, Kind.COMPLETION), literal.toString())
    }

    /** Always offers the literal string, in its place by score, unless it is a word already. */
    private fun addLiteral(list: MutableList<Candidate>, literal: String, score: Double, max: Int) {
        if (list.any { it.word.equals(literal, ignoreCase = true) }) return
        if (languageModel.knows(literal)) return
        val c = Candidate(literal, score, Kind.LITERAL)
        val at = placeFor(list, score)
        if (at == list.size || list.size < max) {
            list.add(at, c)
        } else {
            list[list.lastIndex] = c
            list.sortByDescending { it.score }
        }
    }

    /**
     * Pairs each split's best first words with its best second words, scores the
     * second in the context of the first, charges the missed space, and puts the
     * best pairs into [list] where their scores place them.
     */
    private fun addSplits(list: MutableList<Candidate>, firsts: Array<TopK>, seconds: Array<TopK>, max: Int) {
        val lm = languageModel
        val pairs = ArrayList<Candidate>()
        for (k in 1 until firsts.size) {
            for (a in 0 until firsts[k].count) {
                val first = lm.word(firsts[k].ids[a])
                val after = lm.context(first)
                for (b in 0 until seconds[k].count) {
                    val w = seconds[k].ids[b]
                    val prior = after.seen[w] ?: (lm.logPrior(w) + after.rest)
                    val score = firsts[k].scores[a] + seconds[k].scores[b] - lm.logPrior(w) + prior + splitPenalty
                    pairs += Candidate(first + " " + lm.word(w), score, Kind.SPLIT)
                }
            }
        }
        pairs.sortByDescending { it.score }
        for (c in pairs.take(2)) {
            val at = placeFor(list, c.score)
            if (at >= max) break
            list.add(at, c)
            if (list.size > max) list.removeAt(list.lastIndex)
        }
    }

    /** A small best-k list of (word index, score), best first. */
    private class TopK(val capacity: Int) {
        val ids = IntArray(capacity)
        val scores = DoubleArray(capacity)
        var count = 0
            private set

        /** Whether a word whose score can be at most [bound] could still make the list. */
        fun wouldAccept(bound: Double): Boolean = count < capacity || bound > scores[count - 1]

        fun offer(id: Int, score: Double) {
            if (count == capacity && score <= scores[count - 1]) return
            var at = if (count == capacity) count - 1 else count++
            while (at > 0 && scores[at - 1] < score) {
                ids[at] = ids[at - 1]
                scores[at] = scores[at - 1]
                at--
            }
            ids[at] = id
            scores[at] = score
        }

        fun toCandidates(lm: LanguageModel, kind: Kind): MutableList<Candidate> =
            MutableList(count) { Candidate(lm.word(ids[it]), scores[it], kind) }
    }

    companion object {
        const val MAX_TAPS = 24

        /** Log prior of a string that is not in the vocabulary. */
        private const val OOV_LOG_PRIOR = -18.0

        /**
         * What is added to it on the full keyboard for each letter past the first few.
         * Short strings that aren't words are often slang ("brb"); long ones are mostly
         * words with several keys missed ("leyboarf").
         */
        private const val OOV_PER_KEY = -2.0
        private const val OOV_SHORT = 5

        /**
         * The same for taps on the strip, whose nearest letters are seldom the ones
         * meant: they win only when no word is anywhere near.
         */
        private const val OOV_LOG_PRIOR_STRIP = -38.0

        /** Log likelihood of an exact tap for any letter but the one picked. */
        private const val EXACT_MISS = -40f

        /** How many letters past the taps a completion may run. */
        private const val MAX_COMPLETION_EXTRA = 8
        private const val MIN_TAPS_FOR_COMPLETION = 2

        /** Fewest taps before a slip (a skipped letter or an extra tap) is considered. */
        private const val MIN_TAPS_FOR_EDIT = 3

        /** Default log cost of a slip: rare, so it wins only on clearly better evidence. */
        const val DEFAULT_EDIT_PENALTY = -6.0

        /** Fewest taps for trying two words in one (a missed space). */
        private const val MIN_TAPS_FOR_SPLIT = 4

        /** Default log cost of typing an added letter as its plain one: see [plainPenalty]. */
        const val DEFAULT_PLAIN_PENALTY = -3.0

        /** Default log cost of a missed space. */
        const val DEFAULT_SPLIT_PENALTY = -4.0

        /** Candidates kept for each part of each split, before scoring the pairs. */
        private const val SPLIT_FIRSTS = 2
        private const val SPLIT_SECONDS = 3

        /** Spread of a key press on the full keyboard, in keys. */
        private const val KEY_SIGMA = 0.45f

        /**
         * Log costs, on the full keyboard, of a skipped letter or extra tap, and of two
         * letters typed the other way round. Tuned on held-out sentences with typos made
         * in each way: this balance fixes about 94% of neighbor slips and swaps, 97% of
         * extra or doubled letters and 74% of skipped ones. They go with KEY_SIGMA: a
         * wider one finds words with more keys missed, but fewer of those with a slip.
         */
        private const val KEY_EDIT = -4.5
        private const val KEY_SWAP = -3.5

        /** How far in each row of the full keyboard starts, in keys. */
        private val INDENTS = floatArrayOf(0f, 0.5f, 1.5f)

        /**
         * Log likelihood of pressing key `[i]` when meaning letter `[j]`, on the full
         * keyboard's grid of [layout]'s keys: falling off with the square of the distance
         * in keys, so a neighbor costs about 3 and two keys away about 12.
         */
        private fun nearKeys(layout: Layout): Array<FloatArray> {
            val kx = FloatArray(layout.size)
            val ky = FloatArray(layout.size)
            for ((r, letters) in layout.rows.withIndex()) {
                for ((i, c) in letters.withIndex()) {
                    kx[layout.index(c)] = INDENTS[r] + i
                    ky[layout.index(c)] = r.toFloat()
                }
            }
            return Array(layout.size) { i ->
                FloatArray(layout.size) { j ->
                    val dx = kx[i] - kx[j]
                    val dy = ky[i] - ky[j]
                    max(EXACT_MISS, -(dx * dx + dy * dy) / (2 * KEY_SIGMA * KEY_SIGMA))
                }
            }
        }

        /** Where a candidate with [score] goes in a best-first list: after its equals. */
        private fun placeFor(list: List<Candidate>, score: Double): Int {
            val at = list.indexOfFirst { it.score < score }
            return if (at < 0) list.size else at
        }

        /** Only "a" and "I" stand as one-letter words; the dictionary's other single letters don't. */
        private fun isOneLetterWord(w: String) = w == "a" || w == "I"

        /**
         * The best score of the word whose [letters] begin at [from] (one longer than
         * the taps) with one of its letters not tapped (its last only if [last]): taps
         * before it match the letters before it, and taps after it the letters after it.
         */
        private fun withSkippedLetter(table: Array<FloatArray>, letters: ByteArray, from: Int, last: Boolean): Double {
            val n = table.size
            val after = DoubleArray(n + 1) // after[j]: taps j.. matched to letters j+1..
            for (i in n - 1 downTo 0) after[i] = after[i + 1] + table[i][letters[from + i + 1].toInt()]
            var best = Double.NEGATIVE_INFINITY
            var before = 0.0
            for (j in 0 until n) { // letter j skipped
                best = max(best, before + after[j])
                before += table[j][letters[from + j].toInt()]
            }
            return if (last) max(best, before) else best
        }

        /** The best score of the word whose [letters] begin at [from], two neighboring taps the other way round. */
        private fun withSwap(table: Array<FloatArray>, letters: ByteArray, from: Int): Double {
            val n = table.size
            var all = 0.0
            for (i in 0 until n) all += table[i][letters[from + i].toInt()]
            var best = Double.NEGATIVE_INFINITY
            for (i in 0 until n - 1) {
                val a = letters[from + i].toInt()
                val b = letters[from + i + 1].toInt()
                if (a == b) continue
                best = max(best, all - table[i][a] - table[i + 1][b] + table[i][b] + table[i + 1][a])
            }
            return best
        }

        /**
         * The best score of the word whose [letters] begin at [from] (one shorter than
         * the taps) with one ordinary tap left out as a slip.
         */
        private fun withExtraTap(table: Array<FloatArray>, letters: ByteArray, from: Int, droppable: BooleanArray): Double {
            val n = table.size
            val after = DoubleArray(n + 1) // after[j]: taps j.. matched to letters j-1..
            for (i in n - 1 downTo 1) after[i] = after[i + 1] + table[i][letters[from + i - 1].toInt()]
            var best = Double.NEGATIVE_INFINITY
            var before = 0.0
            for (j in 0 until n) { // tap j left out
                if (droppable[j]) best = max(best, before + after[j + 1])
                if (j < n - 1) before += table[j][letters[from + j].toInt()]
            }
            return best
        }
    }
}
