package com.keyline.engine

import java.io.BufferedReader
import java.io.Reader
import java.io.Writer
import java.text.Normalizer
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * P(word | previous word).
 *
 * A base unigram distribution from a frequency list is mixed with the user's
 * own word counts. Word pairs from a sentence corpus, then the user's own word
 * pairs, sit on top of that, each Dirichlet-smoothed toward the level below:
 *
 * ```
 *   P0(w)       = (1 - u) * Pbase(w) + u * c_user(w) / (N_user + k)
 *   P1(w | prev) = (b(prev, w) + (muB + r(prev)) * P0(w)) / (b(prev) + muB)
 *   P(w | prev)  = (c(prev, w) + mu * P1(w | prev)) / (c(prev) + mu)
 * ```
 *
 * where r(prev) is the part of prev's count in followers too rare to be listed.
 * With no pairs for `prev` at a level, that level passes the one below through
 * unchanged. See [Context] for using it.
 *
 * A word the user has forgotten ([forget]) is blocked: never suggested,
 * dictionary word or not, until the user writes it again.
 */
class LanguageModel(
    /** The letters words are typed with, and where they are. */
    val layout: Layout = Layout.ENGLISH,
) {
    private val words = ArrayList<String>()


    /**
     * Every word's letters as [layout] indices, one word after another; punctuation
     * such as apostrophes is skipped. Word i's are from `starts[i]` up to
     * `starts[i + 1]`. Both are replaced as words are added: don't keep them.
     */
    internal var letters = ByteArray(0)
        private set
    internal var starts = IntArray(1)
        private set

    private var baseP = DoubleArray(0)
    private var userCount = IntArray(0)
    private var blocked = BooleanArray(0)
    private var logP0 = FloatArray(0)
    private var userTotal = 0L

    /** The words the user has written: the only ones whose prior changes as they write. */
    private val written = HashSet<Int>()

    private val index = HashMap<String, Int>()

    /** Every word by its lower-case form, so "london" finds "London". */
    private val lowerIndex = HashMap<String, Int>()

    /** The words with accents, by their letters without them in lower case: "cafe" finds "café". */
    private val accented = HashMap<String, MutableList<Int>>()

    /**
     * The words with letters of the layout's own (ñ), by their letters as plain
     * ones in lower case: "una" finds "uña". Empty for a layout of a to z.
     */
    private val withOwnLetters = HashMap<String, MutableList<Int>>()

    /** Words whose capitals the user changed ([setForm]), with their old form. */
    private val formerForm = HashMap<Int, String>()

    /** The user's word pairs: for a word, how often each word followed it, and the total. */
    private val bigrams = HashMap<Int, HashMap<Int, Int>>()
    private val bigramTotals = HashMap<Int, Int>()

    /** Corpus word pairs, by first word. */
    private val basePairs = HashMap<Int, Followers>()

    /**
     * For words with other accents: how often each comes right before punctuation,
     * of all the times it is written, so "con él." is told from "con el coche".
     */
    private val endShare = HashMap<Int, Double>()

    /** The words that most often follow a word in the corpus, their counts, and the word's total. */
    private class Followers(val next: IntArray, val count: IntArray, val total: Int)

    /** For tuning: smoothing of corpus pairs toward P0; 0 or less ignores them. */
    var baseBigramMu = DEFAULT_BASE_BIGRAM_MU

    val size: Int
        get() = words.size

    fun word(i: Int): String = words[i]

    /**
     * Whether this word is not to be suggested: the user has forgotten it, or it isn't
     * in the dictionary and all they wrote of it was taken back ([unlearn]).
     */
    fun isBlocked(i: Int): Boolean = blocked[i] || (userCount[i] == 0 && baseP[i] == 0.0)

    /** Whether [w] is a word, in any case, that the user hasn't forgotten. */
    fun knows(w: String): Boolean = find(w).let { it >= 0 && !isBlocked(it) }

    /** log P0(w): the context-free prior. */
    fun logPrior(i: Int): Float = logP0[i]

    /** Loads "word TAB count" lines, replacing nothing already loaded. */
    fun loadBase(input: Reader) {
        val counts = LinkedHashMap<String, Long>()
        BufferedReader(input).forEachLine { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@forEachLine
            val w = line.substring(0, tab)
            val c = line.substring(tab + 1).trim().toLongOrNull() ?: return@forEachLine
            if (c <= 0 || keyOf(w, layout) == null) return@forEachLine
            counts[w] = (counts[w] ?: 0) + c
        }
        if (counts.isEmpty()) return
        val total = counts.values.sum().toDouble()
        for ((w, c) in counts) {
            val p = c / total
            val existing = index[w]
            if (existing != null) baseP[existing] = p else add(w, p)
        }
        recompute()
    }

    /**
     * Loads corpus word pairs: "prev TAB total TAB next TAB count ..." lines (from
     * tools/build_bigrams.py). Words not in the vocabulary are skipped; call after
     * [loadBase].
     */
    fun loadBigrams(input: Reader) {
        BufferedReader(input).forEachLine { line ->
            val p = line.split('\t')
            if (p.size < 4) return@forEachLine
            val prev = find(p[0])
            val total = p[1].toIntOrNull() ?: return@forEachLine
            if (prev < 0 || total <= 0) return@forEachLine
            val next = IntArray((p.size - 2) / 2)
            val count = IntArray(next.size)
            var n = 0
            for (i in 2 until p.size - 1 step 2) {
                val w = find(p[i])
                if (w < 0) continue
                count[n] = p[i + 1].toIntOrNull() ?: continue
                next[n++] = w
            }
            if (n > 0) basePairs[prev] = Followers(next.copyOf(n), count.copyOf(n), total)
        }
    }

    /**
     * log P(w | prev) for every word, cheaply: words seen after `prev` (in the
     * corpus or by the user) have their own value; every other word is its
     * context-free prior shifted by [rest].
     */
    class Context internal constructor(
        /** log P(w | prev) for words seen after prev. */
        val seen: Map<Int, Double>,
        /** log P(w | prev) - log P0(w), for words never seen after prev. */
        val rest: Double,
    )

    /** The distribution of the word after [prev] (null or unknown: no context). */
    fun context(prev: String?): Context {
        val p = find(prev)
        if (p < 0) return NO_CONTEXT
        // The corpus mostly writes "café" as "cafe": what follows the one follows the other.
        val base = if (baseBigramMu > 0) basePairs[p] ?: basePairs[find(plain(words[p], layout))] else null
        val user = bigrams[p]
        if (base == null && user == null) return NO_CONTEXT

        // Level 1: corpus pairs over P0.
        val p1 = HashMap<Int, Double>()
        var rest1 = 1.0
        if (base != null) {
            val denom = base.total + baseBigramMu
            // Only the commonest followers are listed; the count left over is spread
            // over all words like P0, as the smoothing is.
            val listed = base.count.sumOf { it.toDouble() }
            rest1 = (baseBigramMu + max(0.0, base.total - listed)) / denom
            for ((i, w) in base.next.withIndex()) {
                p1[w] = base.count[i] / denom + rest1 * exp(logP0[w].toDouble())
            }
        }

        // Level 2: the user's pairs over level 1.
        val seen = HashMap<Int, Double>()
        if (user == null) {
            for ((w, q) in p1) seen[w] = ln(q)
            return Context(seen, ln(rest1))
        }
        val denom = bigramTotals.getValue(p) + BIGRAM_MU
        for ((w, q) in p1) seen[w] = ln(((user[w] ?: 0) + BIGRAM_MU * q) / denom)
        for ((w, c) in user) {
            if (w in seen) continue
            val below = rest1 * exp(logP0[w].toDouble())
            seen[w] = ln((c + BIGRAM_MU * below) / denom)
        }
        return Context(seen, ln(rest1 * BIGRAM_MU / denom))
    }

    /**
     * The words most likely to follow [prev], best first, at most [k]: only words
     * actually seen after it, never forgotten ones.
     */
    fun predict(prev: String?, k: Int): List<String> =
        context(prev).seen.entries
            .sortedByDescending { it.value }
            .asSequence()
            .filterNot { isBlocked(it.key) }
            .take(k)
            .map { words[it.key] }
            .toMutableList()

    /** Index of a word, as written or else in any case ("london" for London); -1 if unknown. */
    fun find(w: String?): Int {
        if (w.isNullOrEmpty()) return -1
        return index[w] ?: lowerIndex[w.lowercase()] ?: -1
    }

    operator fun contains(w: String): Boolean = w in index

    /**
     * Loads "word TAB ends TAB total" lines (from tools/build_spanish.py): of the
     * times a word is written, how many are right before punctuation. Call after
     * [loadBase]. Only with these does [withAccentsFor] change anything.
     */
    fun loadEnds(input: Reader) {
        BufferedReader(input).forEachLine { line ->
            val p = line.split('\t')
            if (p.size != 3) return@forEachLine
            val i = find(p[0])
            val ends = p[1].toDoubleOrNull() ?: return@forEachLine
            val total = p[2].toDoubleOrNull() ?: return@forEachLine
            if (i >= 0 && total > 0) endShare[i] = (ends + 0.5) / (total + 1)
        }
    }

    /**
     * Of [word] and its spellings with other accents, the one likeliest to have
     * been meant, now that what follows it is known: the word [next], or (if
     * null) punctuation. Words in [favored] are much likelier ("qué" before "?").
     * [word] itself, as the dictionary spells it, if none is likelier, or there are
     * no ends loaded.
     */
    fun withAccentsFor(word: String, prev: String?, next: String?, favored: Set<String> = emptySet()): String {
        val own = find(word)
        if (endShare.isEmpty() || own < 0) return word
        val others = otherAccents(word)
        if (others.isEmpty()) return word
        val before = context(prev)
        val after = next?.let(::find) ?: -1
        fun logP(i: Int, given: Context) = given.seen[i] ?: (logP0[i] + given.rest)
        fun score(i: Int): Double {
            val end = endShare[i] ?: DEFAULT_END_SHARE
            val follows = when {
                next == null -> ln(end)
                after < 0 -> ln(1 - end) // a word it doesn't know: the same for each
                else -> ln(1 - end) + logP(after, context(words[i]))
            }
            return logP(i, before) + follows + if (words[i] in favored) FAVORED else 0.0
        }
        val best = (listOf(own) + others.map { find(it) }).maxBy(::score)
        return words[best]
    }

    /** The other words with the same letters as [word], but for their accents: "café" for "cafe", and back. */
    fun otherAccents(word: String): List<String> {
        val letters = plain(word, layout).lowercase()
        return (listOfNotNull(lowerIndex[letters]) + accented[letters].orEmpty())
            .filter { !isBlocked(it) && !words[it].equals(word, ignoreCase = true) }
            .sortedByDescending { logP0[it] }
            .map { words[it] }
    }

    /**
     * [otherAccents], and the words that differ from [word] only by the layout's
     * own letters, as "uña" from "una" and back: for the bar to offer, as they look
     * alike. Not for choosing between them, which the key tapped does.
     */
    fun lookalikes(word: String): List<String> {
        val others = otherAccents(word)
        if (withOwnLetters.isEmpty()) return others
        val bare = plain(word).lowercase()
        val alike = listOfNotNull(lowerIndex[bare]) + accented[bare].orEmpty() + withOwnLetters[bare].orEmpty()
        return (others + alike.filter { !isBlocked(it) && !words[it].equals(word, ignoreCase = true) }.sortedByDescending { logP0[it] }.map { words[it] })
            .distinctBy { it.lowercase() }
    }

    /**
     * The accented word the user means by [word], typed without accents: one they
     * have picked more than once, and more than the plain one. Null if none.
     */
    fun preferredAccents(word: String): String? {
        val letters = word.lowercase()
        if (letters.length < MIN_LETTERS_FOR_ACCENTS || letters in OTHER_WORDS) return null
        val best = accented[letters]?.filterNot(::isBlocked)?.maxByOrNull { userCount[it] } ?: return null
        val plain = lowerIndex[letters]?.let { userCount[it] } ?: 0
        return words[best].takeIf { userCount[best] > max(plain, 1) }
    }

    /** How many words can be suggested. */
    val known: Int
        get() = (0 until size).count { !isBlocked(it) }

    /** The words the user added by writing them, with how often they have. */
    fun addedWords(): List<Pair<String, Int>> =
        written.filter { baseP[it] == 0.0 && !isBlocked(it) }.map { words[it] to userCount[it] }

    /** The dictionary's words that the user has forgotten. */
    fun forgottenWords(): List<String> = (0 until size).filter { blocked[it] && baseP[it] > 0.0 }.map { words[it] }

    /** Lets a word the user has forgotten be suggested again. */
    fun allow(word: String) {
        val i = find(word)
        if (i >= 0) blocked[i] = false
    }

    /** How many times the user has written any word after the word [prev]. */
    fun followerTotal(prev: Int): Int = bigramTotals[prev] ?: 0

    /**
     * Gives a word new capitals ("keyline" to "Keyline"), because the user wrote
     * it so mid-sentence. Only for words of their own, or rare ones: a common
     * word keeps its form. Returns whether it changed.
     */
    fun setForm(form: String): Boolean {
        val i = find(form)
        if (i < 0 || words[i] == form || baseP[i] >= MAX_P_FOR_NEW_FORM) return false
        formerForm.putIfAbsent(i, words[i])
        rename(i, form)
        return true
    }

    private fun rename(i: Int, form: String) {
        index.remove(words[i])
        words[i] = form
        index[form] = i
    }

    /**
     * Forgets a word: drops everything learned about it (its count, and the word
     * pairs it is in) and blocks it, so it is no longer suggested. Writing it
     * again ([learn]) unblocks it. Returns false if the word is unknown.
     */
    fun forget(word: String): Boolean {
        val i = find(canonical(word))
        if (i < 0) return false
        userTotal -= userCount[i]
        userCount[i] = 0
        blocked[i] = true
        bigrams.remove(i)
        bigramTotals.remove(i)
        val rows = bigrams.entries.iterator()
        while (rows.hasNext()) {
            val (prev, row) = rows.next()
            val c = row.remove(i) ?: continue
            if (bigramTotals.addTo(prev, -c) <= 0 || row.isEmpty()) {
                bigramTotals.remove(prev)
                rows.remove()
            }
        }
        recomputeWritten()
        return true
    }

    /**
     * Records that the user wrote [word] after [prev] (which may be null). Unknown
     * words are added to the vocabulary. Returns false if the word has no letters
     * and was ignored.
     */
    fun learn(word: String, prev: String?): Boolean {
        val w = canonical(word)
        if (keyOf(w, layout) == null) return false
        val i = index[w] ?: add(w, 0.0)
        written += i
        blocked[i] = false // written on purpose: no longer forgotten
        userCount[i]++
        userTotal++
        val p = find(prev)
        if (p >= 0 && (p in bigrams || bigrams.size < MAX_BIGRAM_CONTEXTS)) addPair(p, i, 1)
        recomputeWritten()
        return true
    }

    /** Takes back one [learn] call, for when the user undoes a commit. */
    fun unlearn(word: String, prev: String?) {
        val i = find(canonical(word))
        if (i < 0 || userCount[i] == 0) return
        userCount[i]--
        userTotal--
        val p = find(prev)
        val row = bigrams[p]
        if (row != null && i in row) {
            if (row.addTo(i, -1) <= 0) row.remove(i)
            if (bigramTotals.addTo(p, -1) <= 0) {
                bigramTotals.remove(p)
                bigrams.remove(p)
            }
        }
        recomputeWritten()
    }

    private fun addPair(prev: Int, next: Int, n: Int) {
        bigrams.getOrPut(prev) { HashMap() }.addTo(next, n)
        bigramTotals.addTo(prev, n)
    }

    /**
     * The form a word is stored in: as written if known, else the known word in
     * any case ("london" is London), else lower-case if the word is only
     * capitalized at the start (as a sentence start or shift would leave it),
     * else as written.
     */
    fun canonical(w: String): String {
        if (w in index) return w
        val lower = w.lowercase()
        lowerIndex[lower]?.let { return words[it] }
        return if (w.length > 1 && w.substring(1) == w.substring(1).lowercase()) lower else w
    }

    fun clearUserData() {
        for ((i, form) in formerForm) rename(i, form)
        formerForm.clear()
        userCount.fill(0)
        blocked.fill(false)
        userTotal = 0
        written.clear()
        bigrams.clear()
        bigramTotals.clear()
        recompute()
    }

    /**
     * Writes the user's counts: "u TAB word TAB n" and "b TAB prev TAB word TAB n"
     * lines, "x TAB word" for each forgotten word, and "c TAB Word" for each word
     * the user gave capitals (after the counts, which may add the word).
     */
    fun writeUserData(out: Writer) {
        for (i in 0 until size) {
            if (userCount[i] > 0) out.write("u\t${words[i]}\t${userCount[i]}\n")
            if (blocked[i]) out.write("x\t${words[i]}\n")
        }
        for (i in formerForm.keys) out.write("c\t${words[i]}\n")
        for ((prev, row) in bigrams) {
            for ((next, n) in row) out.write("b\t${words[prev]}\t${words[next]}\t$n\n")
        }
    }

    /** Reads what [writeUserData] wrote, skipping damaged lines. */
    fun readUserData(input: Reader) {
        BufferedReader(input).forEachLine { readUserLine(it.split('\t')) }
        recompute()
    }

    private fun readUserLine(p: List<String>) {
        when {
            p.size == 2 && p[0] == "x" -> {
                val i = find(p[1])
                if (i >= 0) blocked[i] = true
            }
            p.size == 2 && p[0] == "c" -> setForm(p[1])
            p.size == 3 && p[0] == "u" -> {
                val n = p[2].toIntOrNull() ?: return
                if (n <= 0 || keyOf(p[1], layout) == null) return
                val w = canonical(p[1])
                val i = index[w] ?: add(w, 0.0)
                written += i
                userCount[i] += n
                userTotal += n
            }
            p.size == 4 && p[0] == "b" -> {
                val n = p[3].toIntOrNull() ?: return
                val prev = find(p[1])
                val next = find(p[2])
                if (n > 0 && prev >= 0 && next >= 0) addPair(prev, next, n)
            }
        }
    }

    private fun add(w: String, p: Double): Int {
        val i = size
        if (i == baseP.size) {
            val capacity = max(1024, i * 2)
            baseP = baseP.copyOf(capacity)
            userCount = userCount.copyOf(capacity)
            blocked = blocked.copyOf(capacity)
            logP0 = logP0.copyOf(capacity)
            starts = starts.copyOf(capacity + 1)
        }
        words += w
        val key = requireNotNull(keyOf(w, layout)) { "no letters in the word" }
        val from = starts[i]
        if (from + key.size > letters.size) letters = letters.copyOf(max(8192, (from + key.size) * 2))
        key.copyInto(letters, from)
        starts[i + 1] = from + key.size
        baseP[i] = p
        index[w] = i
        lowerIndex.putIfAbsent(w.lowercase(), i)
        val plain = plain(w, layout)
        if (plain != w) accented.getOrPut(plain.lowercase()) { ArrayList(1) } += i
        val bare = plain(w)
        if (bare != plain) withOwnLetters.getOrPut(bare.lowercase()) { ArrayList(1) } += i
        return i
    }

    /** Works out the prior of every word. */
    private fun recompute() {
        for (i in 0 until size) recompute(i)
    }

    /** Works out the prior of the words the user has written. */
    private fun recomputeWritten() {
        for (i in written) recompute(i)
    }

    private fun recompute(i: Int) {
        val p = (1 - USER_WEIGHT) * baseP[i] + userCount[i] * (USER_WEIGHT / (userTotal + USER_PSEUDO_COUNT))
        logP0[i] = ln(max(p, MIN_P)).toFloat()
    }

    companion object {
        private const val USER_WEIGHT = 0.15
        private const val USER_PSEUDO_COUNT = 200.0
        private const val BIGRAM_MU = 3.0

        /** Smoothing of the corpus word pairs toward P0; tuned on held-out sentences. */
        private const val DEFAULT_BASE_BIGRAM_MU = 100.0
        private const val MIN_P = 1e-12

        /** How often a word with no count of its own comes right before punctuation. */
        private const val DEFAULT_END_SHARE = 0.1

        /** How much likelier a favored word is, in [withAccentsFor]: about 20 times. */
        private const val FAVORED = 3.0

        /** Stop learning new bigram contexts beyond this, to bound memory and storage. */
        private const val MAX_BIGRAM_CONTEXTS = 20000

        /** A base word at least this common keeps its form: the user's capitals are for rarer words. */
        private const val MAX_P_FOR_NEW_FORM = 3.4e-6 // about the 10,000th word

        /** Shorter words keep their letters, however often the user has picked an accented one: "a" for "à". */
        private const val MIN_LETTERS_FOR_ACCENTS = 3

        /** Without its accents, a word of its own: never taken for the accented one. */
        private val OTHER_WORDS =
            setOf("attache", "divorce", "expose", "lame", "mate", "pate", "pique", "resume", "resumes", "rose", "sake")

        /** Letters that don't come apart into a plain one and an accent, and the keys they are on. */
        private const val JOINED = "ßæœøłđðı"
        private const val JOINED_KEYS = "saoolddi"

        private val NO_CONTEXT = Context(emptyMap(), 0.0)

        /**
         * The letter of [c] on [layout], as an index: its own, or the plain one it has
         * an accent on. A letter of the layout's own, as ñ in Spanish, is itself. -1 if none.
         */
        fun letterOf(c: Char, layout: Layout = Layout.ENGLISH): Int {
            if (c < '\u0080' || layout.isOwnLetter(c)) return layout.index(c)
            if (!c.isLetter()) return -1
            val joined = JOINED.indexOf(c.lowercaseChar())
            if (joined >= 0) return layout.index(JOINED_KEYS[joined])
            return layout.index(Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0])
        }

        /** [w] with its letters' accents off: "Café" as "Cafe". The layout's own letters stay, as ñ in Spanish. */
        fun plain(w: String, layout: Layout = Layout.ENGLISH): String {
            if (w.all { it < '\u0080' }) return w
            return String(CharArray(w.length) {
                val c = w[it]
                val l = if (c < '\u0080' || layout.isOwnLetter(c)) -1 else letterOf(c, layout)
                if (l < 0) c else if (c.isUpperCase()) layout.char(l).uppercaseChar() else layout.char(l)
            })
        }

        /**
         * A word's letters as [layout] indices, without their accents; null if it has
         * none, or has one that isn't on the keys (Greek, say).
         */
        fun keyOf(w: String?, layout: Layout = Layout.ENGLISH): ByteArray? {
            if (w == null) return null
            val k = ByteArray(w.length)
            var n = 0
            for (c in w) {
                val l = letterOf(c, layout)
                if (l >= 0) k[n++] = l.toByte() else if (c.isLetter()) return null
            }
            return if (n == 0) null else k.copyOf(n)
        }

        /** Adds [n] to the count for [key], and returns the new count. */
        private fun HashMap<Int, Int>.addTo(key: Int, n: Int): Int {
            val sum = (this[key] ?: 0) + n
            this[key] = sum
            return sum
        }
    }
}
