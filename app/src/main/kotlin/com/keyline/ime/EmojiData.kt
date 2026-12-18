package com.keyline.ime

import android.content.Context
import android.graphics.Paint
import java.io.IOException

/**
 * The emoji picker's contents: Unicode's groups from assets/emoji.txt (built by
 * tools/build_emoji.py), keeping only emoji this phone's fonts can draw, and the
 * user's recently used emoji, which come first.
 */
internal class EmojiData private constructor() {
    private val groups = ArrayList<Array<String>>()
    private val recent = ArrayList<String>()

    /** Number of tabs: recent plus the groups. */
    fun tabs(): Int = 1 + groups.size

    /** The emoji on a tab, in the chosen skin tone; tab 0 is recent, as typed. */
    fun items(c: Context, tab: Int): Array<String> {
        if (tab == 0) return recent.toTypedArray()
        val tones = EmojiTones.get(c)
        val group = groups[tab - 1]
        return Array(group.size) { tones.toned(group[it]) }
    }

    /** Puts [e] first in recent, and saves the list. */
    fun use(c: Context, e: String) {
        // One entry per emoji, in the tone last used.
        EmojiTones.get(c).forms(e)?.forEach { recent.remove(it) }
        recent.remove(e)
        recent.add(0, e)
        while (recent.size > MAX_RECENT) recent.removeAt(recent.lastIndex)
        Prefs.setRecentEmoji(c, recent.joinToString(" "))
    }

    /** Takes the recent emoji as saved, after a backup has replaced them. */
    fun reloadRecent(c: Context) {
        recent.clear()
        Prefs.recentEmoji(c).split(' ').filterTo(recent) { it.isNotEmpty() }
    }

    /** For search: an emoji, and the words of its name and its keywords. */
    private class Entry(val emoji: String, val name: List<String>, val keywords: List<String>)

    private class SearchData(
        /** In the picker's order. */
        val entries: List<Entry>,
        /** The emoji suggested for a word as it's typed (assets/emoji_keywords.txt), best first. */
        val picks: Map<String, List<String>>,
    )

    private var searchData: SearchData? = null

    /**
     * Emoji for a search, best first, in the chosen skin tone: each word of [query]
     * must begin a word of an emoji's name or keywords. Ranked by the emoji
     * suggested for the word as typed, then a whole word of the name, then the
     * start of one, then keywords; ties in the picker's order. Empty for an empty
     * query.
     */
    fun search(c: Context, query: String): Array<String> {
        val terms = query.trim().lowercase().split(WHITESPACE)
        if (terms[0].isEmpty()) return emptyArray()
        val data = searchData ?: loadSearch(c).also { searchData = it }
        val chosen = data.picks[terms.last()].orEmpty()
        val tones = EmojiTones.get(c)
        return data.entries
            .map { it to score(it, terms, chosen) }
            .filter { (_, score) -> score > 0 }
            .sortedByDescending { (_, score) -> score } // stable: picker order on ties
            .take(MAX_RESULTS)
            .map { (entry, _) -> tones.toned(entry.emoji) }
            .toTypedArray()
    }

    /** How well an emoji matches the search; 0 if one of the [terms] doesn't match at all. */
    private fun score(entry: Entry, terms: List<String>, chosen: List<String>): Int {
        var score = 0
        for (t in terms) {
            val best = when {
                t in entry.name -> 4
                entry.name.any { it.startsWith(t) } -> 3
                t in entry.keywords -> 2
                entry.keywords.any { it.startsWith(t) } -> 1
                else -> return 0
            }
            score += best
        }
        for ((k, e) in chosen.withIndex()) if (same(e, entry.emoji)) score += 100 - k
        // A name that is just the query ("cat", "pizza") first of all.
        if (entry.name == terms) score += 50
        return score
    }

    private fun loadSearch(c: Context): SearchData {
        val shown = groups.flatMapTo(HashSet()) { it.asList() }
        val entries = ArrayList<Entry>()
        try {
            c.forEachAssetLine("emoji_search.txt") { line ->
                val f = line.split('\t')
                if (f.size < 3 || f[0] !in shown) return@forEachAssetLine // one this phone can't draw
                entries += Entry(f[0], f[1].split(' '), if (f[2].isEmpty()) emptyList() else f[2].split(' '))
            }
        } catch (_: IOException) {
            // No search data: searches find nothing.
        }
        val picks = HashMap<String, List<String>>()
        try {
            c.forEachAssetLine("emoji_keywords.txt") { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) picks[line.substring(0, tab)] = line.substring(tab + 1).split(' ')
            }
        } catch (_: IOException) {
            // No keywords: ranking by names alone.
        }
        return SearchData(entries, picks)
    }

    companion object {
        /** Unicode's groups, each a tab after recent. */
        private const val GROUPS = 9
        private const val MAX_RECENT = 36
        private const val MAX_RESULTS = 160
        private val WHITESPACE = Regex("\\s+")

        fun load(c: Context): EmojiData {
            val d = EmojiData()
            val probe = Paint()
            try {
                c.forEachAssetLine("emoji.txt") { line ->
                    val tab = line.indexOf('\t')
                    if (tab >= 0 && d.groups.size < GROUPS) d.groups += probe.drawable(line.substring(tab + 1))
                }
            } catch (_: IOException) {
                // No emoji file: the picker shows only recent emoji.
            }
            d.reloadRecent(c)
            return d
        }

        /** Whether two are the same emoji, give or take the "draw as emoji" mark. */
        private fun same(a: String, b: String) = a.replace("\uFE0F", "") == b.replace("\uFE0F", "")
    }
}
