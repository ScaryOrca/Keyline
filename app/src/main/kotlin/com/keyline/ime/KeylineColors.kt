package com.keyline.ime

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.os.Build

/** The looks to choose from. Saved by name. */
internal enum class Theme {
    /** [LIGHT] or [DARK], with the phone. */
    AUTO, LIGHT, DARK, BLACK, MIDNIGHT,

    /** Colors from the user's wallpaper, light or dark with the phone; Android 12 and up. */
    WALLPAPER;

    companion object {
        /** The ones this phone has. */
        val available get() = entries.filter { it != WALLPAPER || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }
    }
}

/** The accent, as it is on a dark theme and on a light one. Saved by name. */
internal enum class Accent(val onDark: Int, val onLight: Int) {
    CYAN(0xFF7FD4E6.toInt(), 0xFF00728A.toInt()),
    BLUE(0xFF8DB9FF.toInt(), 0xFF2F62C9.toInt()),
    GREEN(0xFF8ED8A6.toInt(), 0xFF1E7544.toInt()),
    AMBER(0xFFEFC36C.toInt(), 0xFF875800.toInt()),
    CORAL(0xFFF5A391.toInt(), 0xFFB0402C.toInt()),
    LILAC(0xFFC5B4F6.toInt(), 0xFF6A4BC0.toInt()),
}

/** The keyboard's colors. */
internal class KeylineColors(
    val isDark: Boolean,
    val background: Int,
    /** The letter strip, the suggestion bar, character keys and space, other keys. */
    val strip: Int,
    val bar: Int,
    val key: Int,
    val keyAlt: Int,
    val text: Int,
    val textDim: Int,
    /** The letters on the strip. */
    val letters: Int,
    /** The accent (tap marks, the picked letter) and text on it. */
    val accent: Int,
    val accentText: Int,
    /** The best suggestion's box, and its text. */
    val tonal: Int,
    val tonalText: Int,
    /** The enter key and its icon: lit on a light theme, quieter on a dark one. */
    val enter: Int = if (isDark) keyAlt else accent,
    val enterText: Int = if (isDark) accent else accentText,
) {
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

    /** The key popup: a lighter key color. */
    val preview = blend(key, text, 0.14f)

    /** These colors, [t] of the way to [to]. */
    fun toward(to: KeylineColors, t: Float): KeylineColors {
        if (t >= 1f) return to
        fun mix(color: (KeylineColors) -> Int) = blend(color(this), color(to), t)
        return KeylineColors(
            isDark = to.isDark,
            background = mix { it.background },
            strip = mix { it.strip },
            bar = mix { it.bar },
            key = mix { it.key },
            keyAlt = mix { it.keyAlt },
            text = mix { it.text },
            textDim = mix { it.textDim },
            letters = mix { it.letters },
            accent = mix { it.accent },
            accentText = mix { it.accentText },
            tonal = mix { it.tonal },
            tonalText = mix { it.tonalText },
            enter = mix { it.enter },
            enterText = mix { it.enterText },
        )
    }

    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val BLACK = 0xFF000000.toInt()
        private const val INK = 0xFF0F1110.toInt()

        /** The theme and accent the user chose, or the ones given. */
        fun of(c: Context, theme: Theme = Prefs.theme(c), accent: Accent = Prefs.accent(c)): KeylineColors {
            val byPhone = if (c.isNight) Theme.DARK else Theme.LIGHT
            return when {
                theme == Theme.AUTO -> of(byPhone, accent)
                theme != Theme.WALLPAPER -> of(theme, accent)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (c.isNight) wallpaperDark(c) else wallpaperLight(c)
                else -> of(byPhone, accent)
            }
        }

        /** One of the themes with colors of its own, not the phone's or the wallpaper's. */
        fun of(theme: Theme, accent: Accent): KeylineColors = when (theme) {
            Theme.LIGHT -> KeylineColors(
                isDark = false,
                background = 0xFFF0F1F1.toInt(),
                strip = WHITE,
                bar = 0xFFDFE1E1.toInt(),
                key = WHITE,
                keyAlt = 0xFFE1E3E3.toInt(),
                text = 0xFF17191A.toInt(),
                textDim = 0xFF54595A.toInt(),
                letters = 0xFF17191A.toInt(),
                accent = accent.onLight,
                accentText = WHITE,
                tonal = blend(WHITE, accent.onLight, 0.22f),
                tonalText = blend(BLACK, accent.onLight, 0.45f),
            )
            Theme.BLACK -> dark(
                accent, background = BLACK, bar = 0xFF1B1C1C.toInt(), key = 0xFF1D1E1E.toInt(),
                keyAlt = 0xFF0D0E0E.toInt(), textDim = 0xFFBDBFBE.toInt(), tonal = 0xFF484A49.toInt(),
            )
            Theme.MIDNIGHT -> dark(
                accent, background = 0xFF0C131F.toInt(), bar = 0xFF253146.toInt(), key = 0xFF202B3D.toInt(),
                keyAlt = 0xFF141D2C.toInt(), textDim = 0xFFB8C2D1.toInt(), tonal = 0xFF4A5B79.toInt(),
                text = 0xFFE8EDF5.toInt(),
            )
            // After the original Minuum: neutral grays, a lighter suggestion bar with darker
            // keys at its ends, and a near-black strip.
            else -> dark(
                accent, background = 0xFF0E0F0F.toInt(), bar = 0xFF323232.toInt(), key = 0xFF2E302F.toInt(),
                keyAlt = 0xFF1B1C1B.toInt(), textDim = 0xFFC4C6C5.toInt(), tonal = 0xFF5D5F5E.toInt(),
            )
        }

        private fun dark(
            accent: Accent,
            background: Int,
            bar: Int,
            key: Int,
            keyAlt: Int,
            textDim: Int,
            tonal: Int,
            text: Int = 0xFFECEEED.toInt(),
        ) = KeylineColors(
            isDark = true,
            background = background,
            strip = background,
            bar = bar,
            key = key,
            keyAlt = keyAlt,
            text = text,
            textDim = textDim,
            letters = blend(0xFFF4F6F5.toInt(), accent.onDark, 0.32f), // a pale tint of the accent
            accent = accent.onDark,
            accentText = INK,
            tonal = tonal,
            tonalText = WHITE,
        )

        @SuppressLint("UseRequiresApi") // that one is in AndroidX
        @TargetApi(Build.VERSION_CODES.S)
        private fun wallpaperDark(c: Context): KeylineColors {
            val low = c.getColor(android.R.color.system_neutral2_900)
            val high = c.getColor(android.R.color.system_neutral2_800)
            val background = blend(low, BLACK, 0.35f)
            return KeylineColors(
                isDark = true,
                background = background,
                strip = background,
                bar = high,
                key = blend(low, high, 0.8f),
                keyAlt = low,
                text = c.getColor(android.R.color.system_neutral1_100),
                textDim = c.getColor(android.R.color.system_neutral2_200),
                letters = c.getColor(android.R.color.system_accent1_100),
                accent = c.getColor(android.R.color.system_accent1_200),
                accentText = background,
                tonal = c.getColor(android.R.color.system_accent2_600),
                tonalText = WHITE,
            )
        }

        @SuppressLint("UseRequiresApi") // that one is in AndroidX
        @TargetApi(Build.VERSION_CODES.S)
        private fun wallpaperLight(c: Context): KeylineColors {
            val key = c.getColor(android.R.color.system_neutral1_10)
            val text = c.getColor(android.R.color.system_neutral1_900)
            val low = c.getColor(android.R.color.system_neutral2_100)
            return KeylineColors(
                isDark = false,
                background = c.getColor(android.R.color.system_neutral2_50),
                strip = key,
                bar = low,
                key = key,
                keyAlt = low,
                text = text,
                textDim = c.getColor(android.R.color.system_neutral2_600),
                letters = text,
                accent = c.getColor(android.R.color.system_accent1_600),
                accentText = c.getColor(android.R.color.system_accent1_0),
                tonal = c.getColor(android.R.color.system_accent2_100),
                tonalText = c.getColor(android.R.color.system_accent2_900),
            )
        }
    }
}

/** The color [t] of the way from [a] to [b], opaque. */
internal fun blend(a: Int, b: Int, t: Float): Int {
    fun channel(shift: Int) = ((a shr shift and 0xFF) * (1 - t) + (b shr shift and 0xFF) * t).toInt() shl shift
    return 0xFF000000.toInt() or channel(16) or channel(8) or channel(0)
}
