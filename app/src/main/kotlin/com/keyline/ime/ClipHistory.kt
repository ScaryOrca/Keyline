package com.keyline.ime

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
        @JvmField val text: String,
        @JvmField val time: Long,
        @JvmField var pinned: Boolean,
    )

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

    /** Drops what has expired, or is dated over an hour ahead (the clock was changed). */
    private fun prune(now: Long) {
        items.removeAll { !it.pinned && abs(now - it.time) > LIFETIME_MS }
    }

    /** Writes the history out; quietly keeps the old file if it can't. */
    fun save() {
        val tmp = File(file.path + ".tmp")
        try {
            tmp.bufferedWriter().use { w ->
                for (it in items) w.write("${if (it.pinned) "p" else "u"}\t${it.time}\t${escape(it.text)}\n")
            }
        } catch (_: IOException) {
            tmp.delete()
            return
        }
        if (!tmp.renameTo(file)) tmp.delete()
    }

    private fun readLine(line: String) {
        val f = line.split('\t', limit = 3)
        if (f.size < 3) return
        val time = f[1].toLongOrNull() ?: return // a damaged line: skipped
        items += Item(unescape(f[2]), time, pinned = f[0] == "p")
    }

    companion object {
        const val LIFETIME_MS = 60 * 60 * 1000L

        /** Unpinned items kept at most, and the longest text kept. */
        const val MAX_ITEMS = 30
        const val MAX_LENGTH = 20_000

        /** The history in [dir], as saved there. */
        @JvmStatic
        fun load(dir: File): ClipHistory {
            val h = ClipHistory(File(dir, "clips.txt"))
            if (h.file.exists()) {
                try {
                    h.file.forEachLine { h.readLine(it) }
                } catch (_: IOException) {
                    // nothing more to read: what there is so far
                }
            }
            return h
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
