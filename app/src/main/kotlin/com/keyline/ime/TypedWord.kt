package com.keyline.ime

import com.keyline.engine.Decoder
import com.keyline.engine.LanguageModel
import java.util.Locale

/** Shift: off, for one letter (or, for a word, its first), or caps lock. */
internal enum class Shift {
    OFF, ONCE, LOCK;

    fun next() = entries[(ordinal + 1) % entries.size]
}

/** Shift, and whether the user turned it on, not auto-capitals at a sentence start. */
internal class ShiftState(val shift: Shift, val byUser: Boolean)

/** A word being typed: its taps, and what else is known of it. */
internal class TypedWord(
    /** The word before it. */
    var prev: String? = null,
    /** Its case: fixed at its first tap, or on the full keyboard by its [capitals]. */
    var shift: Shift = Shift.OFF,
) {
    val taps = ArrayList<Decoder.Tap>()

    /** Which of the [taps] were typed as capitals: each letter's own on the full keyboard, else only the first's. */
    val capitals = ArrayList<Boolean>()

    /** Where it has apostrophes, as how many of the [taps] come before each; only on the full keyboard. */
    val apostrophes = ArrayList<Int>()

    /**
     * Capitalized by the user away from a sentence start: a sign it's a name, whose
     * capitals are then learned.
     */
    var capitalizedByUser = false

    /** The word as written, if the cursor was put back on it; null for a new one. */
    var resumed: String? = null

    /**
     * Letters picked by hand after taps, added to the word the bar suggests:
     * after taps read as "crazy", picking b shows "crazyb". A new tap drops them.
     */
    var manual: String = ""

    /** The suggested word the [manual] letters were added to. */
    var manualBase: String? = null

    /** The taps were rebuilt from the word's letters, not really tapped. */
    var rebuilt = false

    /**
     * It came back by backspace from an autocorrection: it stays as typed (space
     * keeps it, and so learns it) instead of being corrected again.
     */
    var keepTyped = false

    /**
     * Shift as it was before its first letter (null if not known, as for a reopened
     * word): deleting its last letter puts it back, so a capital comes back at once.
     */
    var shiftBefore: ShiftState? = null

    /** It comes right after "¿": a word that asks, if it can be ("qué", not "que"). */
    var asking = false

    val isEmpty get() = taps.isEmpty()

    /** Whether all of it is from the full keyboard, so that each letter has its own case. */
    val isOnKeys get() = taps.all { it.near }
}

/*
 * The capitals and apostrophes of a word typed on the full keyboard, which the
 * decoder knows nothing of. Shift is for one letter there. (On the strip it is for
 * the word, and an apostrophe ends it.)
 */

/**
 * The case, as one of the shift states, of a word with these letters [capitals]:
 * all of them, the first, or none. Capitals elsewhere don't count: see
 * [hasInnerCapitals]. A single capital is only the first letter's, unless caps
 * lock is on ([locked]).
 */
internal fun caseOf(capitals: List<Boolean>, locked: Boolean): Shift = when {
    capitals.isEmpty() || capitals.none { it } -> Shift.OFF
    capitals.all { it } && (capitals.size > 1 || locked) -> Shift.LOCK
    capitals[0] -> Shift.ONCE
    else -> Shift.OFF
}

/** Whether a word has capitals of its own, such as "McD" and "iP": not just its first letter, and not all. */
internal fun hasInnerCapitals(capitals: List<Boolean>): Boolean = capitals.drop(1).any { it } && !capitals.all { it }

/** [letters], each a capital if [capitals] says so. */
internal fun withCapitals(letters: String, capitals: List<Boolean>): String =
    letters.mapIndexed { i, c -> if (capitals.getOrElse(i) { false }) c.uppercaseChar() else c }.joinToString("")

/** [letters] with an apostrophe after the first n of them, for each n in [after] (in order). */
internal fun withApostrophes(letters: String, after: List<Int>): String = buildString {
    append(letters)
    for (n in after.asReversed()) insert(n.coerceAtMost(letters.length), '\'')
}

/** Where the apostrophes of [word] are, for [withApostrophes]. */
internal fun apostrophesOf(word: String): List<Int> =
    word.indices.filter { word[it] == '\'' }.mapIndexed { before, i -> i - before }

/**
 * What to learn when [word] is written: without the ending of a possessive the
 * dictionary lacks ("dog" for "dog's"), which would else come up for "dogs".
 */
internal fun withoutPossessive(word: String, known: (String) -> Boolean): String {
    val base = word.removeSuffix("s").removeSuffix("S")
    return if (known(word) || !(base.endsWith('\'') || word.endsWith('\''))) word else base.trimEnd('\'')
}

/** [word] in the case [shift] gives it. */
internal fun applyCase(word: String, shift: Shift): String = when (shift) {
    Shift.LOCK -> word.uppercase(Locale.getDefault())
    // "iPhone" starts a sentence as it is.
    Shift.ONCE if word.drop(1).any { it.isUpperCase() } -> word
    Shift.ONCE -> word.take(1).uppercase(Locale.getDefault()) + word.drop(1)
    Shift.OFF -> word
}

/**
 * Selected text in the next case: lower case becomes Capitalized (each word's
 * first letter), that becomes UPPER, and UPPER becomes lower case. Text in no
 * one case, such as a sentence, is taken as lower case.
 */
internal fun nextCase(text: String): String {
    val locale = Locale.getDefault()
    val lower = text.lowercase(locale)
    val capitalized = capitalizeWords(lower)
    return when (text) {
        text.uppercase(locale) -> lower
        capitalized -> text.uppercase(locale)
        else -> capitalized
    }
}

/** [text] with the first letter of each word in capitals: after anything but a letter, digit or apostrophe. */
private fun capitalizeWords(text: String): String = buildString(text.length) {
    var start = true
    for (c in text) {
        append(if (start) c.titlecaseChar() else c)
        start = !(c.isLetterOrDigit() || c == '\'' || c == '’')
    }
}

internal fun isWordChar(c: Char) = c.isLetter() || c == '\''

/** The last word of [s], ignoring trailing spaces; null after punctuation, or at a fresh sentence. */
internal fun previousWordIn(s: String): String? = s.trimEnd(' ').takeLastWhile(::isWordChar).ifEmpty { null }

/**
 * Learns what was accepted: one word, or two (a missed space, "of the"), the
 * second after the first.
 */
internal fun learnWords(words: LanguageModel, text: String, prev: String?): Boolean {
    if (' ' !in text) return words.learn(withoutPossessive(text, words::contains), prev)
    val first = text.substringBefore(' ')
    val a = words.learn(first, prev)
    val b = words.learn(text.substringAfter(' '), first)
    return a || b
}

/** Takes back [learnWords]. */
internal fun unlearnWords(words: LanguageModel, text: String, prev: String?) {
    val first = text.substringBefore(' ')
    words.unlearn(withoutPossessive(first, words::contains), prev)
    if (' ' in text) words.unlearn(text.substringAfter(' '), first)
}
