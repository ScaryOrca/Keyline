package com.keyline.ime

import com.keyline.engine.Decoder
import com.keyline.engine.LanguageModel
import com.keyline.ime.Suggestion.Kind

/** Most readings offered for a word; the bar scrolls past the first few. */
private const val MAX_READINGS = 8

/** Most spellings of a word with other accents offered. */
private const val MAX_OTHER_ACCENTS = 2

/**
 * What the taps may mean, with emoji for the likeliest ([emojiFor]): the letters as typed,
 * then what space takes (boxed), unless that is the same, then the others.
 */
internal fun readings(
    word: TypedWord,
    decoder: Decoder,
    autocorrect: Boolean,
    /** Words that ask, if it comes right after "¿": one of these first, if the taps fit it. */
    asking: Set<String>,
    emojiFor: (String) -> List<String>,
): Suggestions {
    val capitals = word.capitals
    val apostrophes = word.apostrophes
    val result = decoder.decode(word.taps, word.prev, 6, 4)
    // Autocorrect: the full keyboard's letters, not a word, likely meant as one, or
    // a word with capitals of its own ("github", "london").
    // Not if it has capitals inside: those were put there on purpose.
    val exact = word.taps.all { it.isExact }
    val ownCapitals = exact && hasInnerCapitals(capitals)
    val correctable = autocorrect && word.resumed == null && word.isOnKeys && !ownCapitals
    val literal = withApostrophes(if (ownCapitals) withCapitals(result.literal, capitals) else result.literal, apostrophes)
    val spelled = when {
        !correctable -> null
        apostrophes.isEmpty() -> ownSpelling(decoder.languageModel, literal)
        else -> withApostropheFixed(word, decoder, result, literal)
    }
    val slip = if (apostrophes.isEmpty()) decoder.autocorrection(result)?.word else null
    val fix = if (correctable && !word.keepTyped) slip ?: spelled else null
    // Letters all picked exactly (the full keyboard, the magnifier) stay as
    // typed; the bar still offers completions and fixes.
    val first = word.resumed ?: fix ?: literal.takeIf { it.isNotEmpty() && exact }
    var words = suggestionsFor(result, first)
    // After "¿", the word that asks: "qué", not "que".
    if (asking.isNotEmpty() && word.resumed == null) {
        decoder.languageModel.otherAccents(words[0]).firstOrNull { it in asking }?.let { question ->
            words = (listOf(question) + words).distinctBy { it.lowercase() }
        }
    }
    // "café" right after "cafe", and the other way round; also if "cafe" is only the letters tapped.
    // So too "uña" after "una", though ñ has a key of its own.
    val accents = listOf(words[0], result.literal).flatMap(decoder.languageModel::lookalikes).take(MAX_OTHER_ACCENTS)
    if (accents.isNotEmpty()) words = (words.take(1) + accents + words.drop(1)).distinctBy { it.lowercase() }
    // After "don'", "don't" before the rest; and not the letters without the apostrophe.
    if (apostrophes.isNotEmpty()) {
        words = words.take(1) + words.drop(1).filter { it != result.literal }
            .sortedByDescending { it.startsWith(literal, ignoreCase = true) }
    }
    val emoji = emojiFor(words[0]).map { Suggestion(it, Kind.EMOJI) }
    // At a sentence start "london" is already London: nothing to take back.
    val typed = literal.takeIf { fix != null && applyCase(fix, word.shift) != applyCase(literal, word.shift) }
    // The letters as typed (on the strip, those nearest the taps), so a tap keeps them.
    val raw = typed ?: literal.takeIf { word.resumed == null && !exact && !it.equals(words[0], ignoreCase = true) }
    val items = buildList {
        raw?.let { add(Suggestion(it, Kind.WORD)) }
        add(Suggestion(words[0], Kind.WORD))
        // Capitals taken back by backspace: still offered.
        val offered = spelled.takeIf { word.keepTyped }
        offered?.let { add(Suggestion(it, Kind.WORD)) }
        // The first emoji near the front, to show without scrolling, the others at the end.
        addAll(emoji.take(1))
        words.drop(1).filter { !it.equals(raw, ignoreCase = true) && it != offered }.mapTo(this) { Suggestion(it, Kind.WORD) }
        addAll(emoji.drop(1))
    }
    return Suggestions(items, boxed = if (raw != null) 1 else 0, typed)
}

/** The spelling of [word] with the accents the user gives it, or the dictionary's capitals, if it has others. */
private fun ownSpelling(words: LanguageModel, word: String): String? {
    words.preferredAccents(word)?.let { return it }
    val i = words.find(word)
    return if (i < 0 || words.isBlocked(i)) null else words.word(i).takeIf { it != word }
}

/**
 * What a word typed as [typed], apostrophe and all, was likely meant as, if not
 * that: the same ending on a word with its own slip or capitals ("wuoldn't",
 * "john's"). Null to keep it, as for "don'", which may become "don't".
 */
private fun withApostropheFixed(word: TypedWord, decoder: Decoder, result: Decoder.Result, typed: String): String? {
    val words = decoder.languageModel
    ownSpelling(words, typed)?.let { return it }
    if (words.knows(typed)) return null
    if ((result.words + result.completions).any { it.word.startsWith(typed, ignoreCase = true) }) return null
    val ending = typed.substring(typed.lastIndexOf('\''))
    fun fits(fix: String) = ' ' !in fix && fix.endsWith(ending) && fix.count { it == '\'' } == word.apostrophes.size
    decoder.autocorrection(result)?.word?.takeIf(::fits)?.let { return it }
    // Possessives, and a closing quote, go on any word.
    if (word.apostrophes.size > 1 || ending !in listOf("'", "'s")) return null
    val start = decoder.decode(word.taps.take(word.apostrophes[0]), word.prev, 6, 0)
    val fixed = decoder.autocorrection(start)?.word ?: ownSpelling(words, start.literal)
    return fixed?.takeIf { ' ' !in it && '\'' !in it }?.plus(ending)
}

/**
 * The best reading first (what space types), or [first] if given, then the
 * other readings and completions by score, without repeats.
 */
private fun suggestionsFor(r: Decoder.Result, first: String?): List<String> {
    val best = first ?: r.words.firstOrNull()?.word ?: r.literal
    val others = (r.words + r.completions).sortedByDescending { it.score }.map { it.word }
    return (listOf(best) + others).distinctBy { it.lowercase() }.take(MAX_READINGS)
}
