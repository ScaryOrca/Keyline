package com.keyline.ime

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/** User settings, shared by the setup screen and the keyboard. */
internal object Prefs {
    const val COMPACT = "compact"
    const val ENTER_GESTURE = "enter_gesture"
    const val SWIPE_GUIDE = "swipe_guide"
    const val NUMBER_ROW = "number_row"
    const val AUTOCORRECT = "autocorrect"
    const val HIDE_COMMA = "hide_comma"
    const val CLEAN_LINKS = "clean_links"
    const val THEME = "theme"
    const val ACCENT = "accent"
    const val HEIGHT = "height"
    const val LANGUAGE = "language"
    private const val VIBRATION = "vibration"
    private const val SKIN_TONE = "skin_tone"
    const val RECENT_EMOJI = "recent_emoji"

    /** The settings that are on or off. */
    private val SWITCHES = listOf(COMPACT, ENTER_GESTURE, SWIPE_GUIDE, NUMBER_ROW, AUTOCORRECT, HIDE_COMMA, CLEAN_LINKS)

    /** The ones that are one of several. */
    private val CHOICES = listOf(THEME, ACCENT, HEIGHT, VIBRATION, LANGUAGE)

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun set(c: Context, key: String, on: Boolean) = prefs(c).edit().putBoolean(key, on).apply()

    /** Whether to hide the bottom row and move its keys into the top bar. */
    fun compact(c: Context): Boolean = prefs(c).getBoolean(COMPACT, false)

    fun setCompact(c: Context, on: Boolean) = set(c, COMPACT, on)

    /** Whether an up-right swipe on the strip is enter (and compact shows no enter key). */
    fun enterGesture(c: Context): Boolean = prefs(c).getBoolean(ENTER_GESTURE, false)

    fun setEnterGesture(c: Context, on: Boolean) = set(c, ENTER_GESTURE, on)

    /** Whether swiping on the strip shows a guide to where each swipe goes. */
    fun swipeGuide(c: Context): Boolean = prefs(c).getBoolean(SWIPE_GUIDE, true)

    fun setSwipeGuide(c: Context, on: Boolean) = set(c, SWIPE_GUIDE, on)

    /** Whether space corrects a misspelling typed on the full keyboard (in fields that suit it). */
    fun autocorrect(c: Context): Boolean = prefs(c).getBoolean(AUTOCORRECT, true)

    fun setAutocorrect(c: Context, on: Boolean) = set(c, AUTOCORRECT, on)

    /** Whether the full keyboard leaves out its comma key (the suggestion bar has one). */
    fun hideComma(c: Context): Boolean = prefs(c).getBoolean(HIDE_COMMA, false)

    fun setHideComma(c: Context, on: Boolean) = set(c, HIDE_COMMA, on)

    /** Whether links lose their tracking when pasted ([Links]). */
    fun cleanLinks(c: Context): Boolean = prefs(c).getBoolean(CLEAN_LINKS, false)

    fun setCleanLinks(c: Context, on: Boolean) = set(c, CLEAN_LINKS, on)

    /** Whether the full keyboard shows a number row above the letters. */
    fun numberRow(c: Context): Boolean = prefs(c).getBoolean(NUMBER_ROW, false)

    fun setNumberRow(c: Context, on: Boolean) = set(c, NUMBER_ROW, on)

    fun theme(c: Context): Theme = choice(c, THEME, Theme.AUTO)

    fun setTheme(c: Context, theme: Theme) = choose(c, THEME, theme)

    /** The accent, for the themes that don't take theirs from the wallpaper. */
    fun accent(c: Context): Accent = choice(c, ACCENT, Accent.CYAN)

    fun setAccent(c: Context, accent: Accent) = choose(c, ACCENT, accent)

    fun height(c: Context): KeyHeight = choice(c, HEIGHT, KeyHeight.NORMAL)

    fun setHeight(c: Context, height: KeyHeight) = choose(c, HEIGHT, height)

    fun language(c: Context): Language = choice(c, LANGUAGE, Language.ENGLISH)

    fun setLanguage(c: Context, language: Language) = choose(c, LANGUAGE, language)

    fun vibration(c: Context): Vibration = choice(c, VIBRATION, Vibration.PHONE)

    fun setVibration(c: Context, vibration: Vibration) = choose(c, VIBRATION, vibration)

    /** A setting that is one of several, saved as its name in lower case. */
    private inline fun <reified E : Enum<E>> choice(c: Context, key: String, default: E): E =
        named<E>(prefs(c).getString(key, null)) ?: default

    private fun choose(c: Context, key: String, value: Enum<*>) =
        prefs(c).edit().putString(key, value.name.lowercase(Locale.ROOT)).apply()

    private inline fun <reified E : Enum<E>> named(name: String?): E? =
        enumValues<E>().find { it.name.equals(name, ignoreCase = true) }

    /** Skin tone for emoji that take one: 0 the default yellow, 1 (light) to 5 (dark). */
    fun skinTone(c: Context): Int = prefs(c).getInt(SKIN_TONE, 0)

    fun setSkinTone(c: Context, tone: Int) = prefs(c).edit().putInt(SKIN_TONE, tone).apply()

    /** Recently used emoji, most recent first, separated by spaces. */
    fun recentEmoji(c: Context): String = prefs(c).getString(RECENT_EMOJI, null).orEmpty()

    fun setRecentEmoji(c: Context, list: String) = prefs(c).edit().putString(RECENT_EMOJI, list).apply()

    /** Every setting the user has changed, as text. */
    fun export(c: Context): Map<String, String> {
        val all = prefs(c).all
        return (SWITCHES + CHOICES + SKIN_TONE + RECENT_EMOJI).filter { it in all }.associateWith { all[it].toString() }
    }

    /** Puts the settings as [export] gave them; any it doesn't have, or that make no sense, go to their defaults. */
    fun restore(c: Context, saved: Map<String, String>) {
        val edit = prefs(c).edit()
        for (key in SWITCHES) {
            val on = saved[key]?.toBooleanStrictOrNull()
            if (on != null) edit.putBoolean(key, on) else edit.remove(key)
        }
        // A name this version doesn't know reads as the default.
        for (key in CHOICES) saved[key]?.let { edit.putString(key, it) } ?: edit.remove(key)
        val tone = saved[SKIN_TONE]?.toIntOrNull()
        if (tone in 0 until EmojiTones.TONES) edit.putInt(SKIN_TONE, tone!!) else edit.remove(SKIN_TONE)
        edit.putString(RECENT_EMOJI, saved[RECENT_EMOJI].orEmpty())
        edit.apply()
    }
}
