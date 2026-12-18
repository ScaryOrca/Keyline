package com.keyline.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import java.io.IOException

/**
 * Skin tones, from assets/emoji_tones.txt (built by tools/build_emoji.py): for
 * each emoji that takes one, its five toned forms. The user's chosen tone
 * ([Prefs.skinTone]) applies everywhere emoji are offered.
 */
internal class EmojiTones private constructor(private val app: Context) {
    /** Base emoji to its six forms, the base first. */
    private val forms = HashMap<String, Array<String>>()

    /** Any form (toned or not) to its base. */
    private val bases = HashMap<String, String>()

    init {
        val probe = Paint()
        try {
            app.forEachAssetLine("emoji_tones.txt") { line ->
                val tab = line.indexOf('\t')
                if (tab < 0) return@forEachAssetLine
                val base = line.substring(0, tab)
                val toned = line.substring(tab + 1).split(' ')
                // Left out if this phone's fonts can't show the tones.
                if (toned.size != TONES - 1 || !toned.all(probe::hasGlyph)) return@forEachAssetLine
                val all = arrayOf(base, *toned.toTypedArray())
                forms[base] = all
                for (f in all) bases[f] = base
            }
        } catch (_: IOException) {
            // No tones file: emoji stay as they are.
        }
    }

    /** The six forms of [e]'s emoji, the default first; null if it takes no tone. */
    fun forms(e: String): Array<String>? = bases[e]?.let { forms[it] }

    /** [e] in the user's chosen tone (unchanged if it takes none). */
    fun toned(e: String): String = forms(e)?.get(Prefs.skinTone(app)) ?: e

    /** Which of its forms [e] is: 0 (default) to 5; 0 if it takes no tone. */
    fun toneOf(e: String): Int = forms(e)?.indexOf(e) ?: 0

    companion object {
        /** Tones, counting the default yellow: 0 (default) to 5 (dark). */
        const val TONES = 6

        @SuppressLint("StaticFieldLeak") // the application context, which lives as long as the app
        private var instance: EmojiTones? = null

        @JvmStatic
        @Synchronized
        fun get(c: Context): EmojiTones =
            instance ?: EmojiTones(c.applicationContext).also { instance = it }
    }
}
