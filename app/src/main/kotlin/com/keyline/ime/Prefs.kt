package com.keyline.ime

import android.content.Context
import android.content.SharedPreferences

/** User settings, shared by the setup screen and the keyboard. */
internal object Prefs {
    const val COMPACT = "compact"
    const val ENTER_GESTURE = "enter_gesture"
    const val SWIPE_GUIDE = "swipe_guide"
    const val NUMBER_ROW = "number_row"
    const val AUTOCORRECT = "autocorrect"
    const val HIDE_COMMA = "hide_comma"
    private const val SKIN_TONE = "skin_tone"
    private const val RECENT_EMOJI = "recent_emoji"

    @JvmStatic
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun set(c: Context, key: String, on: Boolean) = prefs(c).edit().putBoolean(key, on).apply()

    /** Whether to hide the bottom row and move its keys into the top bar. */
    @JvmStatic
    fun compact(c: Context): Boolean = prefs(c).getBoolean(COMPACT, false)

    @JvmStatic
    fun setCompact(c: Context, on: Boolean) = set(c, COMPACT, on)

    /** Whether an up-right swipe on the strip is enter (and compact shows no enter key). */
    @JvmStatic
    fun enterGesture(c: Context): Boolean = prefs(c).getBoolean(ENTER_GESTURE, false)

    @JvmStatic
    fun setEnterGesture(c: Context, on: Boolean) = set(c, ENTER_GESTURE, on)

    /** Whether swiping on the strip shows a guide to where each swipe goes. */
    @JvmStatic
    fun swipeGuide(c: Context): Boolean = prefs(c).getBoolean(SWIPE_GUIDE, true)

    @JvmStatic
    fun setSwipeGuide(c: Context, on: Boolean) = set(c, SWIPE_GUIDE, on)

    /** Whether space corrects a misspelling typed on the full keyboard (in fields that suit it). */
    @JvmStatic
    fun autocorrect(c: Context): Boolean = prefs(c).getBoolean(AUTOCORRECT, true)

    @JvmStatic
    fun setAutocorrect(c: Context, on: Boolean) = set(c, AUTOCORRECT, on)

    /** Whether the full keyboard leaves out its comma key (the suggestion bar has one). */
    @JvmStatic
    fun hideComma(c: Context): Boolean = prefs(c).getBoolean(HIDE_COMMA, false)

    @JvmStatic
    fun setHideComma(c: Context, on: Boolean) = set(c, HIDE_COMMA, on)

    /** Whether the full keyboard shows a number row above the letters. */
    @JvmStatic
    fun numberRow(c: Context): Boolean = prefs(c).getBoolean(NUMBER_ROW, false)

    @JvmStatic
    fun setNumberRow(c: Context, on: Boolean) = set(c, NUMBER_ROW, on)

    /** Skin tone for emoji that take one: 0 the default yellow, 1 (light) to 5 (dark). */
    @JvmStatic
    fun skinTone(c: Context): Int = prefs(c).getInt(SKIN_TONE, 0)

    @JvmStatic
    fun setSkinTone(c: Context, tone: Int) = prefs(c).edit().putInt(SKIN_TONE, tone).apply()

    /** Recently used emoji, most recent first, separated by spaces. */
    fun recentEmoji(c: Context): String = prefs(c).getString(RECENT_EMOJI, null).orEmpty()

    fun setRecentEmoji(c: Context, list: String) = prefs(c).edit().putString(RECENT_EMOJI, list).apply()
}
