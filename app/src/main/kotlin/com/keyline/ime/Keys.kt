package com.keyline.ime

import android.graphics.RectF

/** The keyboard a field starts on; symbols and emoji open over it, and return to it. */
internal enum class Base { STRIP, FULL, NUMBER }

/** What a key that isn't a character does. */
internal enum class Action {
    /** Opens or closes symbols. */
    MODE,

    /** Swaps between the two pages of symbols. */
    PAGE,
    SHIFT,
    SPACE,
    DELETE,
    ENTER,

    /** Back to letters from the emoji panel. */
    LETTERS,

    /** Opens the emoji panel, on the full keyboard. */
    EMOJI,

    /** In emoji search: show the results in the panel's grid. */
    SEARCH,
}

/** How a key is drawn. */
internal enum class Style {
    /** A character key: the key color. */
    PLAIN,

    /** A control key: the secondary key color. */
    CONTROL,

    /** The enter key: the accent color. */
    ACCENT,

    /** A letter or symbol with no background, and a preview above it while pressed. */
    BARE,

    /** The number pad's: big, with no background, and lit while pressed. */
    DIGIT,
}

/** A key laid out on the keyboard: an action, or a character to type. */
internal class Key(
    val action: Action?,
    /** What it types; for an action, its label, if it isn't an icon. */
    val text: String?,
    val style: Style,
    val rect: RectF,
    /** Drawn without a box, on the full keyboard's bands: just its icon, lit while pressed. */
    val flat: Boolean,
    /** How large [text] is, in sp. */
    val textSize: Int,
    /** The digit a top-row letter offers when held, or null. */
    val digit: String?,
) {
    val isLetter = action == null && text?.length == 1 && text[0] in 'a'..'z'

    /** Its text as it looks with letters in capitals, or not. */
    fun shown(upper: Boolean): String = if (isLetter && upper) text.orEmpty().uppercase() else text.orEmpty()
}

/** Where on the keyboard a finger went down. */
internal enum class Region {
    SUGGESTIONS, STRIP, KEY, EMOJI_TABS, EMOJI_GRID, SEARCH_BAR, SEARCH_RESULTS, CLIP_BAR, CLIP_TITLE, CLIP_LIST, NONE,
}

/** One finger on the keyboard, in keyboard coordinates. */
internal class Pointer(
    val region: Region,
    /** The key it went down on, if [region] is [Region.KEY]. */
    val key: Key?,
    val downX: Float,
    val downY: Float,
    val downAt: Long,
) {
    var x = downX
    var y = downY

    /** How far it has moved from where it went down. */
    val dx get() = x - downX
    val dy get() = y - downY

    /** It has done what it was going to: letting go does nothing. */
    var canceled = false

    /** A left swipe has started deleting words. */
    var deletingWords = false

    /** It went down on a key and moved off into a swipe: no key press. */
    var swiping = false

    /** It went far enough along the strip for a swipe, so letting go back where it started types nothing. */
    var strayed = false

    /** A drag along a scrolling bar or grid, and where its scroll started. */
    var scrolling = false
    var scrollStart = 0f

    /** A sideways drag on the emoji grid, to the next or previous tab. */
    var paging = false

    /** Space held, then slid: moving the cursor, from [cursorX] on. */
    var cursoring = false
    var cursorX = 0f

    /** What the swipe guide shows for it. */
    val guide = SwipeGuide.State()

    var longPress: Runnable? = null
    var wordRepeat: Runnable? = null
}

/** What each key types. */
internal object KeySets {
    const val NUMBER_ROW = "1234567890"
    const val TOP_ROW = "qwertyuiop"
    val LETTER_ROWS = listOf(TOP_ROW, "asdfghjkl", "zxcvbnm")
    val FULL_ROWS = listOf(NUMBER_ROW) + LETTER_ROWS

    /**
     * Symbols, on two pages as Gboard has them. Each page's last row sits between
     * the key to the other page and backspace.
     */
    val SYMBOL_PAGES = listOf(
        listOf("1234567890", "@#\$_&-+()/", "*\"':;!?"),
        listOf("~`|•√π÷×¶∆", "£¢€¥^°={}\\", "%©®™✓[]"),
    )

    /** The symbol pages' keys either side of space. */
    val SYMBOL_ENDS = listOf("," to ".", "<" to ">")

    /** The full keyboard's emoji key. */
    const val EMOJI_MARK = "☺\uFE0E"

    /** The strip's way to emoji, last in its row of marks: a filled star, as Minuum had. */
    const val EMOJI_STAR = "★"

    /**
     * The magnifier's second row: one number or mark above each letter, in strip
     * order, so the part of the strip held shows the marks near it. The rest
     * are behind ?123.
     */
    val MARKS = "1234567890.,?!'\":;@#&()-/$EMOJI_STAR".map { it.toString() }

    /** The strip's numbers, a swipe down from its letters: those of Minuum, and a period. */
    const val STRIP_NUMBERS = "1234567890.-/:"

    /** What holding a key offers, after the key itself: accents, and a few symbols' kin. */
    val ALTERNATES: Map<String, List<String>> = mapOf(
        "a" to "á à â ä ã å æ ā", "c" to "ç ć č", "e" to "é è ê ë ē ė ę",
        "i" to "í ì î ï ī į", "l" to "ł", "n" to "ñ ń", "o" to "ó ò ô ö õ ø œ ō",
        "s" to "ß ś š", "u" to "ú ù û ü ū", "y" to "ý ÿ", "z" to "ž ź ż",
        "$" to "€ £ ¥ ¢ ₹", "-" to "– — •", "\"" to "“ ” „ « »", "'" to "‘ ’ ‚ ‹ ›",
        "?" to "¿", "!" to "¡", "." to "…", "0" to "°", "%" to "‰", "*" to "• †",
        "+" to "±", "=" to "≠ ≈", "<" to "≤ «", ">" to "≥ »", "/" to "÷",
        "1" to "¹ ½ ¼", "2" to "²", "3" to "³ ¾", "&" to "§ ¶",
    ).mapValues { it.value.split(' ') }
}
