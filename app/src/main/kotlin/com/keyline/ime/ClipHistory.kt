package com.keyline.ime

import android.content.Context
import java.io.File
import java.io.IOException
import kotlin.math.abs

/**
 * Text copied lately, newest first, as other keyboards keep it: an item lasts an
 * hour unless pinned, and pinned ones stay until unpinned or deleted. Kept in a
 * file (in the app's no-backup folder), so a restart keeps the hour's copies.
 * Callers leave out what shouldn't be kept: copies marked sensitive, and copies
 * made in a password field or incognito.
 */
internal class ClipHistory(private val file: File) {
    class Item(
        val text: String,
        val time: Long,
        var pinned: Boolean,
    ) {
        /** This item on one line, for a file. */
        fun toLine(): String = "${if (pinned) "p" else "u"}\t$time\t${escape(text)}"

        companion object {
            /** Reads what [toLine] wrote; null if it's damaged. */
            fun fromLine(line: String): Item? {
                val f = line.split('\t', limit = 3)
                if (f.size < 3) return null
                return Item(unescape(f[2]), f[1].toLongOrNull() ?: return null, pinned = f[0] == "p")
            }

            private fun escape(s: String): String = buildString(s.length) {
                for (c in s) {
                    when (c) {
                        '\\' -> append("\\\\")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        '\t' -> append("\\t")
                        else -> append(c)
                    }
                }
            }

            private fun unescape(s: String): String = buildString(s.length) {
                var i = 0
                while (i < s.length) {
                    var c = s[i++]
                    if (c == '\\' && i < s.length) {
                        c = when (val n = s[i++]) {
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            else -> n
                        }
                    }
                    append(c)
                }
            }
        }
    }

    private val items = ArrayList<Item>()

    /** Newest first, less any unpinned item over an hour old. */
    fun items(now: Long): List<Item> {
        prune(now)
        return items
    }

    /** The newest item, or null. */
    fun latest(now: Long): Item? = items(now).firstOrNull()

    /** [copied] at [now]: to the top, once (a pin stays with it). */
    fun add(copied: String?, now: Long) {
        if (copied == null || copied.all { it <= ' ' }) return
        val text = copied.take(MAX_LENGTH)
        val pinned = items.any { it.text == text && it.pinned }
        items.removeAll { it.text == text }
        items.add(0, Item(text, now, pinned))
        prune(now)
        var unpinned = 0
        items.removeAll { !it.pinned && ++unpinned > MAX_ITEMS }
    }

    fun setPinned(item: Item, pinned: Boolean) {
        item.pinned = pinned
    }

    fun remove(item: Item) {
        items.remove(item)
    }

    val pinned: List<Item>
        get() = items.filter { it.pinned }

    /** Adds [pins] from a backup, each once, in their places by age. */
    fun restore(pins: List<Item>) {
        for (pin in pins) {
            val known = items.find { it.text == pin.text }
            if (known != null) known.pinned = true else items += Item(pin.text, pin.time, pinned = true)
        }
        items.sortByDescending { it.time }
    }

    /** Drops what has expired, or is dated over an hour ahead (the clock was changed). */
    private fun prune(now: Long) {
        items.removeAll { !it.pinned && abs(now - it.time) > LIFETIME_MS }
    }

    /** Writes the history out; quietly keeps the old file if it can't. */
    fun save() {
        val tmp = File(file.path + ".tmp")
        try {
            tmp.bufferedWriter().use { w ->
                for (it in items) w.write(it.toLine() + "\n")
            }
        } catch (_: IOException) {
            tmp.delete()
            return
        }
        if (!tmp.renameTo(file)) tmp.delete()
    }

    companion object {
        const val LIFETIME_MS = 60 * 60 * 1000L

        /** Unpinned items kept at most, and the longest text kept. */
        const val MAX_ITEMS = 30
        const val MAX_LENGTH = 20_000

        private var instance: ClipHistory? = null

        /** The app's one history, shared by the keyboard and the settings screen; main thread only. */
        fun get(c: Context): ClipHistory = instance ?: load(c.noBackupFilesDir).also { instance = it }

        /** The history in [dir], as saved there. */
        fun load(dir: File): ClipHistory {
            val h = ClipHistory(File(dir, "clips.txt"))
            if (h.file.exists()) {
                try {
                    h.file.forEachLine { line -> Item.fromLine(line)?.let { h.items += it } }
                } catch (_: IOException) {
                    // nothing more to read: what there is so far
                }
            }
            return h
        }
    }
}
