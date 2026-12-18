import com.keyline.engine.Decoder
import com.keyline.engine.Decoder.Kind
import com.keyline.engine.Decoder.Tap
import com.keyline.engine.LanguageModel
import com.keyline.engine.Layout
import com.keyline.engine.TouchModel
import java.io.File
import java.util.Random
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/*
 * Simulated typist: picks words by corpus frequency, taps each letter with
 * Gaussian noise, and reports how often the decoder's first choice (what space
 * commits) and its top three are right.
 *
 * With a slip rate, that share of words (of 3+ letters) has one slip: half a
 * letter not tapped (never the last), half an extra tap near a letter. The
 * penalty is the decoder's cost of a slip; "off" disables slips in decoding.
 *
 * Usage: ./gradlew -q simulate --args="words.txt [sigma] [trials] [biasShift] [adaptFirst] [slipRate] [penalty|off]"
 *
 * Sentence mode types held-out sentences word by word, with the true previous
 * word as context, and also scores next-word prediction (is the next word in
 * the top three?). Corpus pairs are loaded unless "none"; mu tunes them.
 *
 *        ./gradlew -q simulate --args="words.txt --sentences held_out.txt bigrams.txt|none [mu] [sentences] [mergeRate] [splitPenalty|off]"
 *
 * With a merge rate, that share of words is typed together with the next one,
 * as if the space between them were missed; the target is then "first second".
 */
fun main(args: Array<String>) {
    if (args.getOrNull(1) == "--sentences") typeSentences(args) else typeWords(args)
}

private fun typeWords(args: Array<String>) {
    val sigma = args.getOrNull(1)?.toFloat() ?: 0.4f
    val trials = args.getOrNull(2)?.toInt() ?: 3000
    val shift = args.getOrNull(3)?.toFloat() ?: 0f
    val adapt = args.getOrNull(4)?.toInt() ?: 0
    val slipRate = args.getOrNull(5)?.toDouble() ?: 0.0
    val penalty = args.getOrNull(6) ?: Decoder.DEFAULT_EDIT_PENALTY.toString()

    val lm = dictionary(args[0])
    val touch = TouchModel()
    val decoder = Decoder(lm, touch).apply { editPenalty = penaltyOf(penalty) }
    val typist = Typist(Random(42), sigma, shift)
    val pick = commonWords(lm, typist.random)

    // Optional warm-up: the user accepts words, and the touch model learns from them.
    repeat(adapt) {
        for (letter in lettersOf(pick())) touch.observe(typist.aimAt(letter), letter)
    }

    var top1 = 0
    var top3 = 0
    var letters = 0
    var nanos = 0L
    repeat(trials) {
        val word = pick()
        val key = lettersOf(word)
        val taps = typist.type(key).toMutableList()
        if (key.size >= 3 && typist.random.nextDouble() < slipRate) typist.slip(taps, key)
        val start = System.nanoTime()
        val result = decoder.decode(taps, null, 3, 2)
        nanos += System.nanoTime() - start
        letters += key.size
        if (result.best()?.word == word) top1++
        if (result.offers(word)) top3++
    }
    println(
        "sigma=%.2f shift=%.2f adapt=%d slips=%.2f penalty=%s learnedSigma=%.3f  ".format(
            sigma, shift, adapt, slipRate, penalty, touch.sigma,
        ) + "top1=%.1f%%  top3=%.1f%%  avg %.2f ms/decode (%.1f letters)".format(
            percent(top1, trials), percent(top3, trials), nanos / 1e6 / trials, letters / trials.toDouble(),
        ),
    )
}

private fun typeSentences(args: Array<String>) {
    val pairs = args[3]
    val mu = args.getOrNull(4)
    val limit = args.getOrNull(5)?.toInt() ?: 3000
    val mergeRate = args.getOrNull(6)?.toDouble() ?: 0.0
    val penalty = args.getOrNull(7) ?: Decoder.DEFAULT_SPLIT_PENALTY.toString()

    val lm = dictionary(args[0])
    if (pairs != "none") File(pairs).reader().use(lm::loadBigrams)
    if (mu != null) lm.baseBigramMu = mu.toDouble()
    val decoder = Decoder(lm, TouchModel()).apply { splitPenalty = penaltyOf(penalty) }
    val typist = Typist(Random(7), sigma = 0.4f, shift = 0f)

    var words = 0
    var top1 = 0
    var top3 = 0
    var falseSplits = 0
    var withPrev = 0
    var predicted = 0
    var merged = 0
    var mergedRight = 0

    /** Types [word], or with [next], both with no space between. */
    fun type(word: String, next: String?, prev: String?) {
        if (next != null) {
            val taps = typist.type(lettersOf(word)) + typist.type(lettersOf(next))
            if (taps.size > Decoder.MAX_TAPS) return
            merged++
            if (decoder.decode(taps, prev, 3, 2).best()?.word == "$word $next") mergedRight++
            return
        }
        if (prev != null) {
            withPrev++
            if (word in lm.predict(prev, 3)) predicted++
        }
        val result = decoder.decode(typist.type(lettersOf(word)), prev, 3, 2)
        words++
        if (result.best()?.word == word) top1++ else if (result.best()?.kind == Kind.SPLIT) falseSplits++
        if (result.offers(word)) top3++
    }

    File(args[2]).useLines { lines ->
        for (line in lines.take(limit)) {
            val sentence = wordsOf(line, lm)
            var prev: String? = null // the word before, if it is one the decoder knows
            var at = 0
            while (at < sentence.size) {
                val word = sentence[at++]
                var next: String? = null
                if (word != null) {
                    next = sentence.getOrNull(at)?.takeIf { typist.random.nextDouble() < mergeRate }
                    if (next != null) at++
                    type(word, next, prev)
                }
                prev = next ?: word
            }
        }
    }
    println(
        "pairs=%s mu=%s split=%s  ".format(if (pairs == "none") "none" else "corpus", mu ?: "default", penalty) +
            "words=%d  top1=%.1f%%  top3=%.1f%%  ".format(words, percent(top1, words), percent(top3, words)) +
            "next in top 3 predictions=%.1f%%  ".format(percent(predicted, withPrev)) +
            "wrongly split=%.2f%%  ".format(percent(falseSplits, words)) +
            "merged=%d fixed=%.1f%%".format(merged, percent(mergedRight, merged)),
    )
}

private val TOKEN = Regex("[a-z]+(?:'[a-z]+)*")

/** A sentence's words as the dictionary has them; null for one it doesn't, or the corpus's stock names. */
private fun wordsOf(line: String, lm: LanguageModel): List<String?> =
    TOKEN.findAll(line.lowercase().replace('\u2019', '\'')).map { match ->
        val token = match.value
        val i = if (token.startsWith("tom") || token.startsWith("mary")) -1 else lm.find(token)
        if (i < 0) null else lm.word(i)
    }.toList()

/** Taps letters with noise of [sigma] key widths, [shift] to one side of where they are. */
private class Typist(val random: Random, private val sigma: Float, private val shift: Float) {
    fun aimAt(letter: Int, noise: Float = sigma): Float =
        (Layout.x(letter) + shift + random.nextGaussian().toFloat() * noise).coerceIn(0f, Layout.WIDTH)

    fun type(letters: List<Int>): List<Tap> = letters.map { Tap.at(aimAt(it)) }

    /** Makes one slip in [taps] for [letters]. */
    fun slip(taps: MutableList<Tap>, letters: List<Int>) {
        if (random.nextBoolean()) {
            taps.removeAt(random.nextInt(letters.size - 1)) // a letter not tapped
        } else {
            val at = random.nextInt(letters.size + 1) // an extra tap, near a neighbour
            taps.add(at, Tap.at(aimAt(letters[min(at, letters.lastIndex)], noise = sigma * 2)))
        }
    }
}

/** Picks from the 5,000 most common words, in proportion to how common they are. */
private fun commonWords(lm: LanguageModel, random: Random): () -> String {
    var sum = 0.0
    val upTo = DoubleArray(min(5000, lm.size)) {
        sum += exp(lm.logPrior(it).toDouble())
        sum
    }
    return {
        val at = upTo.binarySearch(random.nextDouble() * upTo.last())
        lm.word(if (at >= 0) at else -at - 1)
    }
}

private fun dictionary(path: String) = LanguageModel().apply { File(path).reader().use(::loadBase) }

private fun lettersOf(word: String): List<Int> = LanguageModel.keyOf(word).orEmpty().map { it.toInt() }

private fun ByteArray?.orEmpty() = this ?: ByteArray(0)

private fun penaltyOf(arg: String) = if (arg == "off") Double.NEGATIVE_INFINITY else arg.toDouble()

private fun percent(part: Int, whole: Int) = 100.0 * part / max(1, whole)

/** Whether [word] is one of the first three choices. */
private fun Decoder.Result.offers(word: String) = words.take(3).any { it.word == word }
