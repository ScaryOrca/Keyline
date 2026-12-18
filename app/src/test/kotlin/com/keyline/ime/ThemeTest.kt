package com.keyline.ime

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    /** Text can be read on what it is drawn on, in every theme and accent: WCAG's 4.5 to 1. */
    @Test
    fun textIsReadable() {
        for (theme in listOf(Theme.LIGHT, Theme.DARK, Theme.BLACK, Theme.MIDNIGHT)) {
            for (accent in Accent.entries) {
                val k = KeylineColors.of(theme, accent)
                val s = SetupColors.of(k)
                val pairs = mapOf(
                    "key" to (k.text to k.key), "other key" to (k.text to k.keyAlt),
                    "band" to (k.text to k.bandLight), "suggestion" to (k.textDim to k.bar),
                    "best suggestion" to (k.tonalText to k.tonal), "enter" to (k.enterText to k.enter),
                    "picked letter" to (k.accentText to k.accent), "strip, top" to (k.rows[0] to k.strip),
                    "strip, middle" to (k.rows[1] to k.strip), "strip, bottom" to (k.rows[2] to k.strip),
                    "settings" to (s.text to s.surface), "settings, small" to (s.dim to s.surface),
                    "settings, heading" to (s.accent to s.bg), "settings, link" to (s.accent to s.surface),
                    "settings, button" to (s.text to s.segment), "settings, danger" to (s.danger to s.bg),
                )
                for ((what, colors) in pairs) {
                    val ratio = contrast(colors.first, colors.second)
                    assertTrue("$theme $accent, $what: $ratio", ratio >= 4.5)
                }
            }
        }
    }

    private fun contrast(a: Int, b: Int): Double {
        val (x, y) = luminance(a) to luminance(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val v = (color shr shift and 0xFF) / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
