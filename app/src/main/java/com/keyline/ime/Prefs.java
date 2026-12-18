package com.keyline.ime;

import android.content.Context;
import android.content.SharedPreferences;

/** User settings, shared by the setup screen and the keyboard. */
final class Prefs {
    static final String COMPACT = "compact";
    static final String ENTER_GESTURE = "enter_gesture";
    static final String SWIPE_GUIDE = "swipe_guide";
    static final String NUMBER_ROW = "number_row";
    static final String AUTOCORRECT = "autocorrect";
    static final String HIDE_COMMA = "hide_comma";

    private Prefs() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    /** Whether to hide the bottom row and move its keys into the top bar. */
    static boolean compact(Context c) {
        return prefs(c).getBoolean(COMPACT, false);
    }

    static void setCompact(Context c, boolean on) {
        prefs(c).edit().putBoolean(COMPACT, on).apply();
    }

    /** Whether an up-right swipe on the strip is enter (and compact shows no enter key). */
    static boolean enterGesture(Context c) {
        return prefs(c).getBoolean(ENTER_GESTURE, false);
    }

    static void setEnterGesture(Context c, boolean on) {
        prefs(c).edit().putBoolean(ENTER_GESTURE, on).apply();
    }

    /** Whether swiping on the strip shows a guide to where each swipe goes. */
    static boolean swipeGuide(Context c) {
        return prefs(c).getBoolean(SWIPE_GUIDE, true);
    }

    static void setSwipeGuide(Context c, boolean on) {
        prefs(c).edit().putBoolean(SWIPE_GUIDE, on).apply();
    }

    /** Whether space corrects a misspelling typed on the full keyboard (in fields that suit it). */
    static boolean autocorrect(Context c) {
        return prefs(c).getBoolean(AUTOCORRECT, true);
    }

    static void setAutocorrect(Context c, boolean on) {
        prefs(c).edit().putBoolean(AUTOCORRECT, on).apply();
    }

    /** Whether the full keyboard leaves out its comma key (the suggestion bar has one). */
    static boolean hideComma(Context c) {
        return prefs(c).getBoolean(HIDE_COMMA, false);
    }

    static void setHideComma(Context c, boolean on) {
        prefs(c).edit().putBoolean(HIDE_COMMA, on).apply();
    }

    /** Whether the full keyboard shows a number row above the letters. */
    static boolean numberRow(Context c) {
        return prefs(c).getBoolean(NUMBER_ROW, false);
    }

    static void setNumberRow(Context c, boolean on) {
        prefs(c).edit().putBoolean(NUMBER_ROW, on).apply();
    }

    /** Skin tone for emoji that take one: 0 the default yellow, 1 (light) to 5 (dark). */
    static int skinTone(Context c) {
        return prefs(c).getInt("skin_tone", 0);
    }

    static void setSkinTone(Context c, int tone) {
        prefs(c).edit().putInt("skin_tone", tone).apply();
    }

    /** Recently used emoji, most recent first, separated by spaces. */
    static String recentEmoji(Context c) {
        return prefs(c).getString("recent_emoji", "");
    }

    static void setRecentEmoji(Context c, String list) {
        prefs(c).edit().putString("recent_emoji", list).apply();
    }
}
