package com.keyline.engine

import com.keyline.engine.Decoder.Kind
import com.keyline.engine.Decoder.Tap
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderTest {
    private val lm = dictionary()
    private val touch = TouchModel()
    private val decoder = Decoder(lm, touch)

    /** One of the app's assets, wherever the tests are run from. */
    private fun asset(name: String): File =
        listOf("src/main/assets", "app/src/main/assets").map { File(it, name) }.first { it.exists() }

    private fun dictionary() = LanguageModel().apply { asset("words.txt").reader().use(::loadBase) }

    private fun loadPairs() = asset("bigrams.txt").reader().use(lm::loadBigrams)

    /** A fresh language model with what [lm] has learned, as saved and loaded again. */
    private fun savedAndLoaded(): LanguageModel {
        val saved = StringWriter().also(lm::writeUserData).toString()
        return dictionary().apply { readUserData(StringReader(saved)) }
    }

    private fun letters(word: String): List<Int> = LanguageModel.keyOf(word)!!.map { it.toInt() }

    /** Taps on the center of each letter of [word], offset by [shift] key widths. */
    private fun taps(word: String, shift: Float = 0f): List<Tap> = letters(word).map { Tap.at(Layout.x(it) + shift) }

    private fun exactly(word: String): List<Tap> = letters(word).map(Tap::exactly)

    private fun decode(taps: List<Tap>, prev: String? = null) = decoder.decode(taps, prev, 3, 2)

    private fun best(taps: List<Tap>, prev: String? = null): String? = decode(taps, prev).best()?.word

    /** The decoder's first three whole-word choices. */
    private fun topThree(taps: List<Tap>): List<String> = decode(taps).words.map { it.word }

    /** What autocorrect makes of [typed] on the full keyboard. */
    private fun corrected(typed: String): String {
        val result = decoder.decode(letters(typed).map(Tap::key), null, 6, 4)
        return Decoder.autocorrection(result)?.word ?: typed
    }

    @Test
    fun forgivesASkippedLetter() {
        assertTrue("people" in topThree(taps("peple")))
        assertTrue("because" in topThree(taps("becuse")))
    }

    @Test
    fun forgivesAnExtraTap() {
        assertTrue("keyboard" in topThree(taps("keyboarrd")))
        assertTrue("there" in topThree(taps("theree")))
    }

    @Test
    fun exactLettersAreNeverDroppedAsSlips() {
        // Four exact letters spelling "xthe" must not become "the" by dropping the x.
        assertEquals("xthe", best(exactly("xthe")))
    }

    @Test
    fun forgottenWordsAreNotSuggestedUntilWrittenAgain() {
        assertEquals("the", best(taps("the")))
        assertTrue(lm.forget("the"))
        assertNotEquals("the", best(taps("the")))
        // Kept forgotten through a save and load.
        val loaded = savedAndLoaded()
        assertTrue(loaded.isBlocked(loaded.find("the")))
        // Written again on purpose, it comes back.
        lm.learn("the", null)
        assertEquals("the", best(taps("the")))
    }

    @Test
    fun predictsLikelyNextWords() {
        loadPairs()
        assertTrue("to" in lm.predict("want", 3))
        assertTrue("you" in lm.predict("thank", 3))
        assertEquals(emptyList<String>(), lm.predict("qzxv", 3)) // unknown: no guesses
    }

    @Test
    fun corpusPairsHelpDecoding() {
        loadPairs()
        // After "new", taps on "york" read as york.
        assertEquals("York", best(taps("york"), "new"))
    }

    @Test
    fun missedSpaceGivesTwoWords() {
        loadPairs()
        assertTrue("of the" in topThree(taps("ofthe")))
        assertTrue("I want" in topThree(taps("iwant")))
        // A real long word is left alone.
        for (w in listOf("keyboard", "because", "something", "another")) assertEquals(w, best(taps(w)))
    }

    @Test
    fun layoutKeepsQwertyOrder() {
        val order = (0 until Layout.LETTERS).joinToString("") { ('a' + Layout.atRank(it)).toString() }
        assertEquals("qazwsxedcrfvtgbyhnujmikolp", order)
    }

    @Test
    fun centeredTapsGiveCommonWords() {
        for (w in listOf("the", "and", "you", "hello", "people", "because", "keyboard")) assertEquals(w, best(taps(w)))
    }

    @Test
    fun contractionsNeedNoApostrophe() {
        assertEquals("don't", best(taps("dont")))
        assertEquals("I'm", best(taps("im")))
    }

    @Test
    fun exactLettersSpellUnknownWords() {
        val best = decode(exactly("zxqv")).best()
        assertEquals("zxqv", best?.word)
        assertEquals(Kind.LITERAL, best?.kind)
    }

    @Test
    fun literalIsAlwaysOffered() {
        val result = decode(taps("the"))
        assertTrue(result.literal in result.words.map { it.word })
    }

    @Test
    fun completionsExtendTheTaps() {
        assertEquals("people", decode(taps("peop")).completions.first().word)
    }

    @Test
    fun learnsNewWordsAndUnlearns() {
        // Slightly off-center taps for an unknown word read as a common word...
        val taps = taps("zorb", 0.1f)
        assertNotEquals("zorb", best(taps))
        // ...until the user has written it a few times.
        repeat(3) { lm.learn("zorb", null) }
        val best = decode(taps).best()
        assertEquals("zorb", best?.word)
        assertEquals(Kind.WORD, best?.kind)
        repeat(3) { lm.unlearn("zorb", null) }
        assertNotEquals("zorb", best(taps))
    }

    @Test
    fun previousWordChangesTheChoice() {
        // "york" and "took" share taps closely enough that context decides.
        repeat(5) { lm.learn("york", "new") }
        assertEquals("York", best(taps("york"), "new"))
        assertEquals("York", best(taps("york"), "New"))
    }

    @Test
    fun touchModelLearnsAConsistentOffset() {
        val shift = 0.45f
        assertTrue(decode(taps("hello", shift)).words.isNotEmpty())
        repeat(1500) {
            val letter = it % Layout.LETTERS
            touch.observe(Layout.x(letter) + shift, letter)
        }
        assertEquals(shift, touch.mean(0) - Layout.x(0), 0.05f)
        assertEquals("hello", best(taps("hello", shift)))
    }

    @Test
    fun userDataRoundTrips() {
        repeat(2) { lm.learn("keyline", "use") }
        val loaded = savedAndLoaded()
        assertTrue("keyline" in loaded)
        assertEquals(2, loaded.followerTotal(loaded.find("use")))

        touch.observe(Layout.x(0) + 0.3f, 0)
        val copy = TouchModel().apply { deserialize(touch.serialize()) }
        assertEquals(touch.mean(0), copy.mean(0), 1e-4f)
        assertEquals(touch.sigma, copy.sigma, 1e-4f)
    }

    @Test
    fun properNounsComeWithCapitals() {
        assertEquals("London", best(taps("london"), "in"))
        assertEquals("Monday", best(taps("monday"), "on"))
        // Written in lower case, it still counts as the same word.
        assertEquals("London", lm.canonical("london"))
        assertEquals(lm.find("London"), lm.find("london"))
        // Words that are often common nouns stay lower-case.
        assertEquals("may", lm.canonical("may"))
    }

    @Test
    fun brandsAreSpelledTheirWay() {
        for (name in listOf("Google", "GitHub", "ChatGPT", "DuckDuckGo", "iPhone", "McDonald's")) {
            assertEquals(name, best(taps(name)))
        }
        // Everyday words that are also brands stay as they are.
        for (w in listOf("brave", "signal", "target", "slack", "apple")) assertEquals(w, best(taps(w)))
    }

    @Test
    fun namesTheUserCapitalizesKeepTheirCapitals() {
        lm.learn("keyline", null)
        assertTrue(lm.setForm("Keyline"))
        assertEquals("Keyline", lm.canonical("keyline"))
        assertFalse(lm.setForm("Will")) // a common word keeps its form
        assertEquals("Keyline", savedAndLoaded().canonical("keyline"))

        lm.clearUserData()
        assertEquals("keyline", lm.canonical("keyline"))
    }

    @Test
    fun autocorrectFixesANeighborKey() {
        assertEquals("hello", corrected("hwllo"))
        assertEquals("because", corrected("becausr"))
        assertEquals("people", corrected("peoplw"))
    }

    @Test
    fun autocorrectFixesSwappedMissedAndDoubledLetters() {
        assertEquals("the", corrected("teh"))
        assertEquals("because", corrected("becuase"))
        assertEquals("people", corrected("peopel"))
        assertEquals("because", corrected("becuse"))
        assertEquals("because", corrected("becaus"))
        assertEquals("until", corrected("untill"))
        assertEquals("tomorrow", corrected("tomorow"))
    }

    /** However well aimed the taps before, a real word beats the letters nearest the taps. */
    @Test
    fun stripPrefersAWordToItsNearestLetters() {
        assertEquals("keyboard", best(taps("leyyiwfe")))
        repeat(40) { for (l in 0 until Layout.LETTERS) touch.observe(Layout.x(l), l) }
        assertEquals("keyboard", best(taps("keuboard")))
        assertEquals("yesterday", best(taps("yesterdsu")))
        assertNotEquals("leyyiwfe", best(taps("leyyiwfe")))
        assertEquals("leyyiwfe", decode(taps("leyyiwfe")).literal) // still there to pick
    }

    @Test
    fun aWordTakenBackIsNoLongerOne() {
        lm.learn("keuboard", null)
        assertEquals("keuboard", corrected("keuboard"))
        lm.unlearn("keuboard", null)
        assertFalse(lm.knows("keuboard"))
        assertEquals("keyboard", corrected("keuboard"))
        lm.learn("keuboard", null)
        lm.clearUserData()
        assertEquals("keyboard", corrected("keuboard"))
        assertTrue(lm.knows("keyboard"))
    }

    @Test
    fun listsAddedAndForgottenWords() {
        val before = lm.known
        repeat(2) { lm.learn("zorblax", null) }
        lm.learn("pizza", null)
        assertEquals(listOf("zorblax" to 2), lm.addedWords())
        lm.forget("pizza")
        assertEquals(listOf("pizza"), lm.forgottenWords())
        assertEquals(before, lm.known)
        lm.forget("zorblax")
        lm.allow("pizza")
        assertTrue(lm.knows("pizza"))
        assertTrue(lm.addedWords().isEmpty() && lm.forgottenWords().isEmpty())
        assertEquals(before, lm.known)
    }

    @Test
    fun autocorrectFixesSeveralMissedKeys() {
        for ((typed, meant) in listOf("leyboarf" to "keyboard", "jryvoard" to "keyboard", "tjabl" to "thank", "wesyher" to "weather")) {
            assertEquals(meant, corrected(typed))
        }
        // Nothing near enough to be what was meant.
        for (w in listOf("leyyiwfe", "zorblat", "kubernetes")) assertEquals(w, corrected(w))
    }

    @Test
    fun autocorrectAddsAMissedApostrophe() {
        for (w in listOf("don't", "didn't", "isn't", "can't", "won't", "I'm", "I've", "you're", "that's")) {
            assertEquals(w, corrected(w.replace("'", "").lowercase()))
        }
        for (w in listOf("its", "were", "well", "ill", "lets", "wed", "shed")) assertEquals(w, corrected(w))
    }

    /** Whatever came before: "that im" is not "that in". */
    @Test
    fun autocorrectPrefersAMissedApostropheToASlip() {
        loadPairs()
        for (prev in listOf(null, "and", "that", "if", "what", "when", "but", "think")) {
            for (w in listOf("I'm", "you'd", "can't", "what's", "don't")) {
                val keys = letters(w).map(Tap::key)
                assertEquals("after $prev", w, Decoder.autocorrection(decoder.decode(keys, prev, 6, 4))?.word)
            }
        }
    }

    @Test
    fun autocorrectKeepsRealWords() {
        for (w in listOf("fir", "the", "cat")) assertEquals(w, corrected(w))
    }

    @Test
    fun autocorrectKeepsWhatIsFarFromAnyWord() {
        assertEquals("zqxv", corrected("zqxv"))
    }

    /** Learning works out only the priors that change; loading works out all of them. */
    @Test
    fun priorsAreTheSameLearnedOrLoaded() {
        repeat(3) { lm.learn("hello", "the") }
        lm.learn("zorblatt", "hello")
        lm.learn("because", null)
        lm.learn("people", null)
        lm.unlearn("because", null)
        lm.forget("people")
        val loaded = savedAndLoaded()
        assertEquals(loaded.size, lm.size)
        for (i in 0 until lm.size) assertEquals(lm.word(i), loaded.logPrior(loaded.find(lm.word(i))), lm.logPrior(i), 0f)
    }

    @Test
    fun accentedLettersAreOnTheirPlainKeys() {
        assertEquals("cafe", LanguageModel.plain("café"))
        assertEquals("Zoe SORENSEN strase", LanguageModel.plain("Zoë SØRENSEN straße"))
        assertEquals(letters("jalapeno"), letters("jalapeño"))
        assertEquals(null, LanguageModel.keyOf("кафе"))
        assertEquals(null, LanguageModel.keyOf("καφέ"))
    }

    @Test
    fun plainSpellingComesFirstUntilTheAccentedOneIsPicked() {
        assertEquals("fiance", best(taps("fiance")))
        assertEquals(listOf("café"), lm.otherAccents("cafe"))
        assertEquals(listOf("cafe"), lm.otherAccents("café"))
        assertEquals("cafe", corrected("cafe"))
        assertEquals(null, lm.preferredAccents("cafe"))
        repeat(2) { lm.learn("café", null) }
        assertEquals("café", lm.preferredAccents("cafe"))
        assertEquals("café", savedAndLoaded().preferredAccents("cafe"))
        repeat(2) { lm.learn("cafe", null) }
        assertEquals(null, lm.preferredAccents("cafe"))
    }

    @Test
    fun wordsThatMeanSomethingElseKeepTheirLetters() {
        repeat(5) { lm.learn("résumé", null) }
        assertEquals(null, lm.preferredAccents("resume"))
        assertEquals(listOf("résumé"), lm.otherAccents("resume"))
    }

    @Test
    fun accentsAreAddedWhenThePlainLettersAreNoWord() {
        assertEquals("Nestlé", corrected("nestle"))
        assertEquals("Pokémon", corrected("pokemon"))
        assertEquals("Beyoncé", corrected("beyonce"))
        assertEquals("Pokémon", best(taps("pokemon")))
        assertEquals("muñequita", corrected("muñequita"))
        lm.learn("Zbyněk", null)
        assertEquals("zbyněk", corrected("zbynek"))
    }

    @Test
    fun accentsTypedAreKept() {
        fun fixed(typed: String): String {
            val result = decoder.decode(typed.mapNotNull(Tap::key), null, 6, 4)
            assertEquals(typed, result.literal)
            return Decoder.autocorrection(result)?.word ?: typed
        }
        for (word in listOf("café", "thé", "ñandu")) assertEquals(word, fixed(word))
        assertEquals("jalapeño", fixed("jalspeño"))
    }

    /** What two words typed on the strip, with [first] tapped off to one side, are read again as. */
    private fun reread(first: String, second: String, shift: Float): String? {
        val a = decoder.decode(taps(first, shift), null, 6, 0)
        val b = decoder.decode(taps(second), a.best()!!.word, 6, 0)
        return decoder.reread(a, b, taps(second))?.let { it.first + " " + it.second }
    }

    @Test
    fun theNextWordCorrectsTheOneBefore() {
        loadPairs()
        // "his much" for "how much": taps between the two.
        val between = letters("his").zip(letters("how")) { a, b -> Tap.at(Layout.x(a) * 0.6f + Layout.x(b) * 0.4f) }
        val first = decoder.decode(between, null, 6, 0)
        assertNotEquals("how", first.best()!!.word)
        val much = decoder.decode(taps("much"), first.best()!!.word, 6, 0)
        val pair = decoder.reread(first, much, taps("much"))!!
        assertEquals("how much", pair.first + " " + pair.second)
        decoder.rereadGain = Double.POSITIVE_INFINITY
        assertEquals(null, decoder.reread(first, much, taps("much")))
    }

    @Test
    fun wordsThatGoTogetherAreNotQuestioned() {
        loadPairs()
        for ((a, b) in listOf("how" to "much", "going" to "home", "thank" to "you", "good" to "morning")) {
            assertEquals(null, reread(a, b, 0f))
        }
    }

    @Test
    fun wordsFollowAnAccentedOneAsThePlainOne() {
        loadPairs()
        assertTrue(lm.predict("cafe", 3).isNotEmpty())
        assertEquals(lm.predict("cafe", 3), lm.predict("café", 3))
    }
}
