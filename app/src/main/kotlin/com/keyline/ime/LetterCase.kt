package com.keyline.ime

/*
 * The capitals of a word typed on the full keyboard, where shift is for one
 * letter. (On the strip it is for the word.)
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
