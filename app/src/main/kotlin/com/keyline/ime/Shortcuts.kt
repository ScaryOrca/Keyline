package com.keyline.ime

import android.content.Context
import com.keyline.engine.Decoder
import com.keyline.engine.Layout
import com.keyline.engine.TouchModel
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

/**
 * Short things to type for longer ones ("omw" for "on my way"), made in the app and
 * offered in the suggestion bar. Kept in a file, in the order of their names.
 */
internal class Shortcuts(private val file: File) {
    /** [name] is what is typed, without spaces; its case doesn't matter. */
    class Item(val name: String, val text: String) {
        /** This item on one line. It starts with a letter, as a line in a [Backup] must not with a bracket. */
        fun toLine(): String = "s\t${escape(name)}\t${escape(text)}"

        companion object {
            /** Reads what [toLine] wrote; null if it's damaged. */
            fun fromLine(line: String): Item? {
                val f = line.split('\t')
                if (f.size != 3 || f[0] != "s") return null
                return Item(unescape(f[1]), unescape(f[2])).takeIf { isName(it.name) && it.text.isNotBlank() }
            }
        }
    }

    private val byName = HashMap<String, Item>()

    /** All of them, by name. */
    var items: List<Item> = emptyList()
        private set

    /** Adds [item], in place of any with the same name. */
    fun put(item: Item) = putAll(listOf(item))

    fun remove(item: Item) {
        byName.remove(key(item.name))
        sort()
    }

    fun find(name: String): Item? = byName[key(name)]

    /** Adds those of a backup, in place of any here with the same names. */
    fun restore(saved: List<Item>) = putAll(saved)

    private fun putAll(added: List<Item>) {
        for (item in added) byName[key(item.name)] = item
        sort()
    }

    private fun sort() {
        items = byName.values.sortedBy { key(it.name) }
    }

    /**
     * The one [taps] on [layout] spell: exactly, on the full keyboard; on the strip,
     * with every tap near its letter, the closest if several are.
     */
    fun spelled(taps: List<Decoder.Tap>, touch: TouchModel, layout: Layout): Item? = items
        .filter { it.name.length == taps.size && it.name.all { c -> layout.index(c) >= 0 } }
        .map { it to missOf(it.name, taps, touch, layout) }
        .filter { (_, miss) -> miss <= REACH }
        .minByOrNull { (_, miss) -> miss }?.first

    /** How far the worst of [taps] is from its letter in [name], in key widths. */
    private fun missOf(name: String, taps: List<Decoder.Tap>, touch: TouchModel, layout: Layout): Float = taps.indices.maxOf { i ->
        val letter = layout.index(name[i])
        val tap = taps[i]
        when {
            !tap.isExact -> abs(tap.x - touch.mean(letter, layout))
            tap.exact == letter -> 0f
            else -> Float.MAX_VALUE
        }
    }

    /** Whether more typed after [start] could make it one of them. */
    fun mayBecome(start: String): Boolean = start.isNotEmpty() && items.any { it.name.startsWith(start, ignoreCase = true) }

    /** Writes them out; quietly keeps the old file if it can't. */
    fun save() {
        val tmp = File(file.path + ".tmp")
        try {
            tmp.writeText(items.joinToString("") { it.toLine() + "\n" })
        } catch (_: IOException) {
            tmp.delete()
            return
        }
        if (!tmp.renameTo(file)) tmp.delete()
    }

    companion object {
        /** The longest name, and the longest text. */
        const val MAX_NAME = 20
        const val MAX_TEXT = 2000

        /** On the strip, the farthest a tap may be from a name's letter, in key widths. */
        private const val REACH = 1.25f

        fun isName(s: String) = s.length in 1..MAX_NAME && s.none { it.isWhitespace() }

        private fun key(name: String) = name.lowercase(Locale.ROOT)

        private var instance: Shortcuts? = null

        /** The app's shortcuts, shared by the keyboard and the settings; main thread only. */
        fun get(c: Context): Shortcuts =
            instance ?: load(File(c.applicationContext.filesDir, "shortcuts.tsv")).also { instance = it }

        fun load(file: File): Shortcuts = Shortcuts(file).apply {
            if (!file.exists()) return@apply
            try {
                putAll(file.readLines().mapNotNull(Item::fromLine))
            } catch (_: IOException) {
                // none, then
            }
        }
    }
}
