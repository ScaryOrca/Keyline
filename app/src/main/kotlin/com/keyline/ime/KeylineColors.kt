package com.keyline.ime

import android.content.Context
import android.os.Build

/** The keyboard's colours, dark or light with the phone. */
internal class KeylineColors(context: Context) {
    /** Background, the letter strip, the suggestion bar, character keys and space, other keys. */
    val background: Int
    val strip: Int
    val bar: Int
    val key: Int
    val keyAlt: Int

    /** Text, secondary text, and the letters on the strip. */
    val text: Int
    val textDim: Int
    private val letters: Int

    /** The accent (tap marks, the picked letter) and text on it; the enter key and its icon. */
    val accent: Int
    val accentText: Int
    val enter: Int
    val enterText: Int

    /** The best suggestion's box, and its text. */
    val tonal: Int
    val tonalText: Int

    init {
        if (context.isNight) {
            // After the original Minuum: neutral greys, a lighter suggestion bar with darker
            // keys at its ends, a near-black strip and pale cyan letters.
            background = 0xFF0E0F0F.toInt()
            strip = background
            bar = 0xFF323232.toInt()
            key = 0xFF2E302F.toInt()
            keyAlt = 0xFF1B1C1B.toInt()
            text = 0xFFECEEED.toInt()
            textDim = 0xFFC4C6C5.toInt()
            letters = 0xFFCFEAF0.toInt()
            accent = 0xFF7FD4E6.toInt()
            accentText = 0xFF0F1110.toInt()
            enter = keyAlt
            enterText = accent
            tonal = 0xFF5D5F5E.toInt()
            tonalText = 0xFFFFFFFF.toInt()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Light, in Material You colours from the user's wallpaper theme.
            background = context.getColor(android.R.color.system_neutral2_50)
            key = context.getColor(android.R.color.system_neutral1_10)
            strip = key
            bar = background
            keyAlt = context.getColor(android.R.color.system_neutral2_100)
            text = context.getColor(android.R.color.system_neutral1_900)
            textDim = context.getColor(android.R.color.system_neutral2_600)
            letters = text
            accent = context.getColor(android.R.color.system_accent1_600)
            accentText = context.getColor(android.R.color.system_accent1_0)
            enter = accent
            enterText = accentText
            tonal = context.getColor(android.R.color.system_accent2_100)
            tonalText = context.getColor(android.R.color.system_accent2_900)
        } else {
            background = 0xFFEDF0F5.toInt()
            key = 0xFFFFFFFF.toInt()
            strip = key
            bar = background
            keyAlt = 0xFFDDE2EA.toInt()
            text = 0xFF1A1C20.toInt()
            textDim = 0xFF5D6370.toInt()
            letters = text
            accent = 0xFF3466D0.toInt()
            accentText = 0xFFFFFFFF.toInt()
            enter = accent
            enterText = accentText
            tonal = 0xFFD8E2F8.toInt()
            tonalText = 0xFF0F1B33.toInt()
        }
    }

    /**
     * The full and symbol keyboards' row bands, alternating: just off the
     * background, a step and two steps toward the text.
     */
    val bandDark = blend(background, text, 0.03f)
    val bandLight = blend(background, text, 0.07f)

    /** The strip's letters by QWERTY row: light at the top, toward the accent at the bottom. */
    val rows: IntArray = blend(letters, text, 0.6f).let { top ->
        intArrayOf(top, blend(top, accent, 0.35f), blend(top, accent, 0.7f))
    }

    /** The key popup: a lighter key colour. */
    val preview = blend(key, text, 0.14f)
}

/** The colour [t] of the way from [a] to [b], opaque. */
internal fun blend(a: Int, b: Int, t: Float): Int {
    fun channel(shift: Int) = ((a shr shift and 0xFF) * (1 - t) + (b shr shift and 0xFF) * t).toInt() shl shift
    return 0xFF000000.toInt() or channel(16) or channel(8) or channel(0)
}
