package com.keyline.ime

/** What [before], the text before the cursor, is once its last word is deleted, with any space after it. */
internal fun withoutLastWord(before: String): String =
    before.dropLastWhile(Char::isWhitespace).dropLastWhile { !it.isWhitespace() }

/** [text] just deleted by swiping, one word or several in a row, to offer to put back. */
internal class Deleted<Word>(
    val text: String,
    /** The word still being typed at the end of [text], if there was one. */
    val word: Word?,
    /** What was left before the cursor: the last of it, or [all]. */
    private val left: String,
    private val all: Boolean,
) {
    /** Whether [before], read from up to [REACH] characters, shows the cursor still where the text was. */
    fun isAt(before: String): Boolean = if (all) before == left else before.endsWith(left)

    /** With [more] deleted, from before it. */
    fun after(more: Deleted<Word>) = Deleted(more.text + text, word, more.left, more.all)

    companion object {
        /** How much text before the cursor is read. */
        const val REACH = 64

        /** For [before], read from up to [REACH] characters, with only [left] of it kept. */
        fun <Word> from(before: String, left: String, word: Word? = null) =
            Deleted(before.substring(left.length), word, left, all = before.length < REACH)
    }
}
