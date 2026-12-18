package com.keyline.ime

import android.graphics.RectF
import kotlin.math.max

/** The keys on the keyboard showing, and where they are. */
internal class KeyLayout(private val sizes: Sizes) {
    val keys = ArrayList<Key>()
    private val gap = sizes.gap

    /** What the keyboard showing is, or is over. */
    private var base = KeylineView.BASE_STRIP
    private var symbols = false
    private var numberRow = false

    /** Starts over, for a keyboard that is, or is over, [base] or symbols. */
    fun clear(base: Int, symbols: Boolean, numberRow: Boolean) {
        keys.clear()
        this.base = base
        this.symbols = symbols
        this.numberRow = numberRow
    }

    /** The key at a point, using the space around keys too, so gaps don't swallow taps. */
    fun at(x: Float, y: Float): Key? {
        fun distance(k: Key): Float {
            val dx = max(0f, max(k.rect.left - x, x - k.rect.right))
            val dy = max(0f, max(k.rect.top - y, y - k.rect.bottom))
            return dx * dx + dy * dy
        }
        return keys.minByOrNull(::distance)?.takeIf { distance(it) <= gap * gap * 4 }
    }

    /** The strip's bottom row, from [y]. */
    fun addStripRow(w: Int, y: Float) = addBottomRow(
        w, y, flat = false, textStyle = Style.PLAIN,
        cells = listOf(
            Cell(1.3f, Action.MODE), Cell(1.1f, Action.SHIFT), Cell(0.9f, text = ","),
            Cell(4.2f, Action.SPACE), Cell(0.9f, text = "."), Cell(1.3f, Action.DELETE),
            Cell(1.3f, Action.ENTER),
        ),
    )

    /**
     * Compact's keys, in the top bar, edge to edge and flush: no background shows
     * between them or around them. Shift and backspace, alike, at either end.
     * Symbols are on the full keyboard (swipe up), and numbers and punctuation in
     * the hold-and-slide-up row. Returns the left edge of the keys on the right.
     */
    fun addCompactKeys(w: Int, enter: Boolean): Float {
        val key = sizes.barKey
        add(Action.SHIFT, null, 0f, 0f, key, sizes.bar, flat = false)
        var right = w - key
        if (enter) {
            right -= key
            add(Action.ENTER, null, right, 0f, right + key, sizes.bar, flat = false)
        }
        add(Action.DELETE, null, w - key, 0f, w.toFloat(), sizes.bar, flat = false)
        return right
    }

    /** The full keyboard, below the suggestion bar: [rows], and a bottom row with [alt] in it, if any. */
    fun addFull(w: Int, rows: List<String>, alt: String?) {
        val bottom = addLetterRows(w, rows, sizes.bar, shift = true)
        addFullBottomRow(w, bottom + gap, alt, ".")
    }

    /**
     * The symbol keyboard, laid out like the full one but with no shift: rows of
     * symbols, backspace at the end of the last, and a bottom row with the way
     * back at the left and enter at the right.
     */
    fun addSymbols(w: Int, page: Int) {
        val rows = KeySets.SYMBOL_PAGES[page]
        val cell = w / 10f
        var y = sizes.bar
        for (row in rows.dropLast(1)) {
            addCharacters(row, 0f, cell, y)
            y += sizes.row
        }
        // The other page's key and backspace, where shift and backspace are on letters.
        val side = 1.5f * cell
        val label = if (page == 0) "=\\<" else "?123"
        add(Action.PAGE, label, gap, y + gap, side - gap, y + sizes.row)
        addCharacters(rows.last(), side, (w - 2 * side) / rows.last().length, y)
        add(Action.DELETE, null, w - side + gap, y + gap, w - gap, y + sizes.row)
        val (alt, end) = KeySets.SYMBOL_ENDS[page]
        addFullBottomRow(w, y + sizes.row + gap, alt, end)
    }

    /** The number pad: digits in a 3 by 4 block, with a column of other keys, [corner] at its top. */
    fun addNumberPad(w: Int, corner: String) {
        val cw = (w - gap) / 4f
        val grid = listOf(
            Cell(text = "1"), Cell(text = "2"), Cell(text = "3"), Cell(text = corner),
            Cell(text = "4"), Cell(text = "5"), Cell(text = "6"), Cell(action = Action.SPACE),
            Cell(text = "7"), Cell(text = "8"), Cell(text = "9"), Cell(action = Action.DELETE),
            Cell(action = Action.MODE), Cell(text = "0"), Cell(text = "."), Cell(action = Action.ENTER),
        )
        grid.forEachIndexed { i, cell ->
            val l = gap + i % 4 * cw
            val t = gap + i / 4 * sizes.numberRow
            add(
                cell.action, cell.text, l, t, l + cw - gap, t + sizes.numberRow - gap,
                flat = false, textStyle = Style.DIGIT,
            )
        }
    }

    /**
     * Emoji search's keys, from [top]: the letter rows (backspace but no shift:
     * searches are lowercase), and ABC, space, and search, which shows the
     * results in the panel's grid.
     */
    fun addSearchKeys(w: Int, top: Float) {
        val bottom = addLetterRows(w, KeySets.LETTER_ROWS, top, shift = false)
        addPanelRow(w, bottom + gap, Action.SEARCH)
    }

    /** The emoji panel's bottom row, like the full keyboard's: ABC where ?123 is, [end] where enter is. */
    fun addPanelRow(w: Int, y: Float, end: Action) =
        addBottomRow(w, y, listOf(Cell(1.5f, Action.LETTERS), Cell(7f, Action.SPACE), Cell(1.5f, end)))

    /** Rows of keys from [top], with backspace, and maybe shift, either side of the last. Returns their bottom. */
    private fun addLetterRows(w: Int, rows: List<String>, top: Float, shift: Boolean): Float {
        val cell = w / 10f
        rows.forEachIndexed { r, row ->
            val y = top + r * sizes.row
            val left = (w - row.length * cell) / 2f
            if (r == rows.lastIndex) {
                if (shift) add(Action.SHIFT, null, gap, y + gap, left - gap, y + sizes.row)
                add(Action.DELETE, null, w - left + gap, y + gap, w - gap, y + sizes.row)
            }
            addCharacters(row, left, cell, y)
        }
        return top + rows.size * sizes.row
    }

    /** A key for each character of [row], [cell] wide, from [left]. */
    private fun addCharacters(row: String, left: Float, cell: Float, y: Float) = row.forEachIndexed { i, ch ->
        val l = left + i * cell
        add(null, ch.toString(), l, y + gap, l + cell, y + sizes.row)
    }

    /** A key in a row, by how wide it is beside the others. */
    private class Cell(val weight: Float = 1f, val action: Action? = null, val text: String? = null)

    /**
     * The full and symbol keyboards' bottom row: the mode key, a field key (or
     * none), emoji, space, [end] and enter.
     */
    private fun addFullBottomRow(w: Int, y: Float, alt: String?, end: String) = addBottomRow(
        w, y,
        listOfNotNull(
            Cell(1.5f, Action.MODE),
            alt?.let { Cell(text = it) },
            Cell(1f, Action.EMOJI),
            // With no comma, space takes its room, and the row balances (?123 ☺ | . ⏎).
            Cell(if (alt == null) 5f else 4f, Action.SPACE),
            Cell(text = end),
            Cell(1.5f, Action.ENTER),
        ),
    )

    private fun addBottomRow(
        w: Int, y: Float, cells: List<Cell>, flat: Boolean = true, textStyle: Style = Style.BARE,
    ) {
        val unit = (w - gap) / cells.fold(0f) { sum, it -> sum + it.weight }
        var left = gap
        for (cell in cells) {
            val right = left + cell.weight * unit
            add(cell.action, cell.text, left, y, right - gap, y + sizes.bottomRow - gap, flat, textStyle)
            left = right
        }
    }

    private fun add(
        action: Action?, text: String?, l: Float, t: Float, r: Float, b: Float,
        flat: Boolean = true, textStyle: Style = Style.BARE,
    ) {
        val style = when (action) {
            null -> textStyle
            Action.ENTER, Action.SEARCH -> Style.ACCENT
            Action.SPACE -> Style.PLAIN
            else -> Style.CONTROL
        }
        val label = text ?: when (action) {
            Action.MODE -> if (!symbols) "?123" else if (base == KeylineView.BASE_NUMBER) "123" else "abc"
            Action.LETTERS -> "ABC"
            Action.EMOJI -> KeySets.EMOJI_MARK
            else -> null
        }
        keys += Key(action, label, style, RectF(l, t, r, b), flat, textSize(action, label, style), digitFor(label))
    }

    private fun textSize(action: Action?, text: String?, style: Style): Int = when {
        action == Action.EMOJI -> 27
        action != null -> 13
        style == Style.PLAIN -> if (text == "," || text == ".") 19 else 17
        // Letters a little larger than the number row, the comma and period as large; symbols between.
        text == "," || text == "." -> 24
        symbols || base != KeylineView.BASE_FULL || text == null -> 22
        text[0] in 'a'..'z' -> 24
        text[0] in '0'..'9' -> 21
        else -> 22
    }

    /** The digit a top-row letter offers when held, with the number row hidden; else null. */
    private fun digitFor(text: String?): String? {
        if (numberRow || symbols || text?.length != 1) return null
        return KeySets.NUMBER_ROW.getOrNull(KeySets.TOP_ROW.indexOf(text))?.toString()
    }
}
