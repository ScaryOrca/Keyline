package com.keyline.ime

/** A language Keyline types in: where its words are, and what is its own. */
internal enum class Language(
    /** Its folder in the assets: words.txt, bigrams.txt and, for accents, ends.txt. */
    val assets: String,
    /** What the user has written in it, in the app's files. */
    val userFile: String,
    /** The full keyboard's letters, row by row. */
    val letterRows: List<String>,
    /**
     * Words that ask, with accents: after "¿", or before "?", these are what is
     * meant, not the same letters without them ("qué", not "que").
     */
    val questionWords: Set<String> = emptySet(),
    /**
     * A letter of its own, in the strip's hold-and-slide picker right after its
     * plain letter, and the mark above it there. The strip itself has only the
     * plain letter, which types either.
     */
    val pickerExtra: Pair<Char, String>? = null,
    /** Marks that open a sentence, offered in the bar at the start of one. */
    val openingMarks: List<String> = emptyList(),
    /** Emoji are suggested for its words: their keywords are in English. */
    val emojiKeywords: Boolean = false,
) {
    ENGLISH("", "user_words.tsv", KeySets.LETTER_ROWS, emojiKeywords = true),
    SPANISH(
        "es/", "user_words_es.tsv", listOf(KeySets.TOP_ROW, "asdfghjklñ", "zxcvbnm"),
        questionWords = setOf(
            "qué", "cómo", "dónde", "adónde", "cuándo", "quién", "quiénes", "cuál", "cuáles",
            "cuánto", "cuánta", "cuántos", "cuántas",
        ),
        pickerExtra = 'ñ' to "¿",
        openingMarks = listOf("¿", "¡"),
    ),
    ;

    /** How it is written in a backup: "[words]" for English, as before there were others. */
    val backupName: String? get() = if (this == ENGLISH) null else assets.removeSuffix("/")
}
