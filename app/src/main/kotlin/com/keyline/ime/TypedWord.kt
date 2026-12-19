package com.keyline.ime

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
internal fun caseOf(capitals: List<Boolean>, locked: Boolean): Int = when {
    capitals.isEmpty() || capitals.none { it } -> KeylineView.SHIFT_OFF
    capitals.all { it } && (capitals.size > 1 || locked) -> KeylineView.SHIFT_LOCK
    capitals[0] -> KeylineView.SHIFT_ONCE
    else -> KeylineView.SHIFT_OFF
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
