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
    private fun taps(word: String, shift: Float = 0f): List<Tap> = letters(word).map { Tap.at(Layout.ENGLISH.x(it) + shift) }

    private fun exactly(word: String): List<Tap> = letters(word).map { Tap.exactly(it, Layout.ENGLISH) }

    private fun decode(taps: List<Tap>, prev: String? = null) = decoder.decode(taps, prev, 3, 2)

    private fun best(taps: List<Tap>, prev: String? = null): String? = decode(taps, prev).best()?.word

    /** The decoder's first three whole-word choices. */
    private fun topThree(taps: List<Tap>): List<String> = decode(taps).words.map { it.word }

    /** What autocorrect makes of [typed] on the full keyboard. */
    private fun corrected(typed: String): String {
        val result = decoder.decode(letters(typed).map { Tap.key(it, Layout.ENGLISH) }, null, 6, 4)
        return decoder.autocorrection(result)?.word ?: typed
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
    fun exactLettersAreNeverShiftedByASkippedLetter() {
        // "helo" must not be read as "hello" by adding a second l.
        assertEquals("helo", best(exactly("helo")))
        assertTrue(decode(exactly("helo")).words.none { it.word == "hello" })
        // Nor when only the last letter was picked by hand.
        val mixed = letters("hel").map { Tap.at(Layout.ENGLISH.x(it)) } + Tap.exactly(letters("o")[0], Layout.ENGLISH)
        assertEquals("helo", best(mixed))
        assertTrue(decode(mixed).words.none { it.word == "hello" })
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
        // Taps a key off "york" read as another word on their own, as York only after "new".
        val taps = taps("tork")
        assertNotEquals("York", best(taps))
        assertEquals("York", best(taps, "new"))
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
        val order = (0 until Layout.ENGLISH.size).joinToString("") { Layout.ENGLISH.char(Layout.ENGLISH.atRank(it)).toString() }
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
        // Taps that read as another word still offer exactly what was tapped.
        val result = decode(taps("leyyiwfe"))
        assertEquals("leyyiwfe", result.literal)
        assertEquals("keyboard", result.best()?.word)
        assertEquals(Kind.LITERAL, result.words.single { it.word == "leyyiwfe" }.kind)
        // When what was tapped is a word, it is offered once, as that word.
        val word = decode(taps("the"))
        assertEquals(listOf(Kind.WORD), word.words.filter { it.word == "the" }.map { it.kind })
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
        // Taps between "york" and "book": book, until "new york" has been written a few times.
        val taps = taps("yook")
        assertNotEquals("York", best(taps, "new"))
        repeat(5) { lm.learn("york", "new") }
        assertEquals("York", best(taps, "new"))
        assertEquals("York", best(taps, "New"))
        // Only after "new": on their own, or after another word, still book.
        assertNotEquals("York", best(taps))
        assertNotEquals("York", best(taps, "the"))
    }

    @Test
    fun touchModelLearnsAConsistentOffset() {
        // Taps nearly half a key to the right: letter by letter, other keys. (The words
        // can still come out right, so the letters are what show the offset is used.)
        val shift = 0.45f
        val taps = taps("hello", shift)
        assertNotEquals("hello", decode(taps).literal)
        repeat(1500) {
            val letter = it % Layout.ENGLISH.size
            touch.observe(Layout.ENGLISH.x(letter) + shift, letter, Layout.ENGLISH)
        }
        assertEquals(shift, touch.mean(0, Layout.ENGLISH) - Layout.ENGLISH.x(0), 0.05f)
        // Learned: the same taps are those letters.
        assertEquals("hello", decode(taps).literal)
        assertEquals("hello", best(taps))
    }

    @Test
    fun userDataRoundTrips() {
        repeat(2) { lm.learn("keyline", "use") }
        val loaded = savedAndLoaded()
        assertTrue("keyline" in loaded)
        assertEquals(2, loaded.followerTotal(loaded.find("use")))

        touch.observe(Layout.ENGLISH.x(0) + 0.3f, 0, Layout.ENGLISH)
        val copy = TouchModel().apply { deserialize(touch.serialize()) }
        assertEquals(touch.mean(0, Layout.ENGLISH), copy.mean(0, Layout.ENGLISH), 1e-4f)
        assertEquals(touch.sigma, copy.sigma, 1e-4f)
    }

    @Test
    fun touchModelKeepsÑAndReadsOldFiles() {
        val ñ = Layout.SPANISH.index('ñ')
        touch.observe(Layout.SPANISH.x(ñ) - 0.2f, ñ, Layout.SPANISH)
        touch.observe(Layout.ENGLISH.x(0) + 0.3f, 0, Layout.ENGLISH)
        val saved = touch.serialize()
        assertEquals(2 + 1 + Layout.MAX_LETTERS, saved.split(' ').size)
        val copy = TouchModel().apply { deserialize(saved) }
        assertEquals(touch.mean(ñ, Layout.SPANISH), copy.mean(ñ, Layout.SPANISH), 1e-4f)
        // Saved before ñ: 26 biases, all kept, and ñ's none.
        val old = TouchModel().apply { deserialize(saved.split(' ').dropLast(1).joinToString(" ")) }
        assertEquals(touch.mean(0, Layout.ENGLISH), old.mean(0, Layout.ENGLISH), 1e-4f)
        assertEquals(old.sigma, copy.sigma, 1e-4f)
        assertEquals(Layout.SPANISH.x(ñ), old.mean(ñ, Layout.SPANISH), 1e-4f)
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
        repeat(40) { for (l in 0 until Layout.ENGLISH.size) touch.observe(Layout.ENGLISH.x(l), l, Layout.ENGLISH) }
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
                val keys = letters(w).map { Tap.key(it, Layout.ENGLISH) }
                assertEquals("after $prev", w, decoder.autocorrection(decoder.decode(keys, prev, 6, 4))?.word)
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
        lm.learn("Zbyněk", null)
        assertEquals("zbyněk", corrected("zbynek"))
    }

    @Test
    fun accentsTypedAreKept() {
        fun fixed(typed: String): String {
            val result = decoder.decode(typed.mapNotNull { Tap.key(it, Layout.ENGLISH) }, null, 6, 4)
            assertEquals(typed, result.literal)
            return decoder.autocorrection(result)?.word ?: typed
        }
        for (word in listOf("café", "thé", "ñandu", "muñequita")) assertEquals(word, fixed(word))
        assertEquals("jalapeño", fixed("jalspeño"))
    }

    @Test
    fun wordsFollowAnAccentedOneAsThePlainOne() {
        loadPairs()
        assertTrue(lm.predict("cafe", 3).isNotEmpty())
        assertEquals(lm.predict("cafe", 3), lm.predict("café", 3))
    }
}
