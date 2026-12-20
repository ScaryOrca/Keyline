package com.keyline.ime

import com.keyline.engine.Decoder

/** One thing the suggestion bar offers, as decoded (before case is applied). */
internal class Suggestion(
    val text: String,
    val kind: Kind,
    /** What it puts in, for a [Kind.SHORTCUT] or [Kind.COPY], which [text] may shorten. */
    val full: String = text,
    /** For a [Kind.SHORTCUT]: what it takes the place of before the cursor, or the word being typed if null. */
    val typed: String? = null,
) {
    enum class Kind {
        /** A reading of the word being typed. */
        WORD,

        /** An emoji for it. */
        EMOJI,

        /** A likely next word. */
        NEXT,

        /** Punctuation, after a word or a sentence end. */
        MARK,
        SHORTCUT,

        /** A copy, to paste. */
        COPY,

        /** Text just deleted, to put back. */
        UNDO,

        /** The last two words as they were likelier meant. */
        FIX,
    }
}

/** What the suggestion bar offers. */
internal class Suggestions(
    val items: List<Suggestion> = emptyList(),
    /** The one boxed, or -1: what space takes while a word is typed. */
    val boxed: Int = -1,
    /** The letters as typed, while the one boxed is an autocorrection of them. */
    val typed: String? = null,
    /** How many to show at once, if they are short. */
    val room: Int = 3,
    /** What the word being typed was decoded as, if it was. */
    val decoded: Decoder.Result? = null,
) {
    /** What space, enter or punctuation will type; null with no word being typed. */
    val best: String? get() = items.getOrNull(boxed)?.takeIf { it.kind == Suggestion.Kind.WORD }?.text

    /** With [item] right after the one boxed. */
    fun withNext(item: Suggestion) =
        Suggestions(items.toMutableList().apply { add(boxed + 1, item) }, boxed, typed, room, decoded)
}

/** [text] as the bar shows it: on one line, or dots if it is a password. */
internal fun preview(text: String, sensitive: Boolean): String {
    if (sensitive) return "••••••"
    val line = text.trim().replace(Regex("\\s+"), " ")
    return if (line.length > 40) line.take(40) + "…" else line
}
