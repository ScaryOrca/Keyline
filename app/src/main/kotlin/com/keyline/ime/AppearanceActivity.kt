package com.keyline.ime

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import com.keyline.R

/** How the keyboard looks: its theme, accent and height. */
internal class AppearanceActivity : Screen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        show(R.string.appearance, tryIt = true) {
            addView(themeTiles(), inset())
            addView(accentsOrNote(), inset(top = 10, bottom = 10))
            addView(group().apply {
                addView(choice(R.string.setup_height, KeyHeight.entries, HEIGHT_NAMES, Prefs::height) {
                    Prefs.setHeight(context, it)
                })
            }, inset())
        }
    }

    /** The themes, as pictures of the keyboard in each, three to a row. */
    private fun themeTiles(): View = vertical().apply {
        for ((r, themes) in Theme.available.chunked(3).withIndex()) {
            addView(LinearLayout(context).apply {
                for (i in 0 until 3) {
                    val tile = themes.getOrNull(i)?.let(::themeTile) ?: View(context)
                    addView(tile, fill(MATCH_PARENT).apply { if (i > 0) leftMargin = dp(8) })
                }
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (r > 0) topMargin = dp(8) })
        }
    }

    private fun themeTile(theme: Theme): View = vertical().apply {
        fun colors(theme: Theme) = SetupColors.of(KeylineColors.of(context, theme))
        val main = if (theme == Theme.AUTO) Theme.DARK else theme
        var accent = Prefs.accent(context)
        var first = colors(main)
        var second = colors(Theme.LIGHT)
        val picture = TileView(context, { first }, compact = false, { second }.takeIf { theme == Theme.AUTO })
        picture.painted {
            // Only for a new accent, not at every step of the fade.
            if (accent != Prefs.accent(context)) {
                accent = Prefs.accent(context)
                first = colors(main)
                second = colors(Theme.LIGHT)
            }
        }
        pad(10, 10, 10, 10)
        addView(picture, LayoutParams(MATCH_PARENT, dp(46)))
        addView(label(getString(THEME_NAMES.getValue(theme)), 13, semibold) { it.text }.apply { pad(0, 9, 0, 0) })
        painted { frame(theme == Prefs.theme(context)) }
        setOnClickListener {
            if (theme == Prefs.theme(context)) return@setOnClickListener
            Prefs.setTheme(context, theme)
            showChanges()
        }
    }

    /** The accents, or for a theme that takes its colors from the wallpaper, a note saying so in their place. */
    private fun accentsOrNote(): View = FrameLayout(this).apply {
        fun wallpaper() = Prefs.theme(context) == Theme.WALLPAPER && Theme.WALLPAPER in Theme.available
        painted { fillWith(palette.surface) }
        addView(accents().painted { visibility = if (wallpaper()) View.INVISIBLE else View.VISIBLE })
        val note = label(getString(R.string.setup_wallpaper_note), 13, regular) { it.dim }
        note.gravity = Gravity.CENTER_VERTICAL
        note.pad(16, 8, 16, 8)
        note.painted { visibility = if (wallpaper()) View.VISIBLE else View.INVISIBLE }
        addView(note, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun accents(): View = LinearLayout(this).apply {
        pad(6, 4, 6, 4)
        for (accent in Accent.entries) {
            val swatch = Swatch(context, ::palette, accent)
            swatch.contentDescription = getString(ACCENT_NAMES.getValue(accent))
            swatch.painted { isSelected = accent == Prefs.accent(context) }
            swatch.setOnClickListener {
                if (accent == Prefs.accent(context)) return@setOnClickListener
                Prefs.setAccent(context, accent)
                showChanges()
            }
            addView(swatch, fill(dp(48)))
        }
    }

    companion object {
        val THEME_NAMES = mapOf(
            Theme.AUTO to R.string.theme_auto,
            Theme.LIGHT to R.string.theme_light,
            Theme.DARK to R.string.theme_dark,
            Theme.BLACK to R.string.theme_black,
            Theme.MIDNIGHT to R.string.theme_midnight,
            Theme.WALLPAPER to R.string.theme_wallpaper,
        )
        val ACCENT_NAMES = mapOf(
            Accent.CYAN to R.string.accent_cyan,
            Accent.BLUE to R.string.accent_blue,
            Accent.GREEN to R.string.accent_green,
            Accent.AMBER to R.string.accent_amber,
            Accent.CORAL to R.string.accent_coral,
            Accent.LILAC to R.string.accent_lilac,
        )
        val HEIGHT_NAMES = mapOf(
            KeyHeight.SHORT to R.string.height_short,
            KeyHeight.NORMAL to R.string.height_normal,
            KeyHeight.TALL to R.string.height_tall,
            KeyHeight.TALLER to R.string.height_taller,
        )

        /** The choices made here, in a few words. */
        fun summary(c: Context): String {
            val theme = Prefs.theme(c).takeIf { it in Theme.available } ?: Theme.AUTO
            return listOfNotNull(
                c.getString(THEME_NAMES.getValue(theme)),
                c.getString(ACCENT_NAMES.getValue(Prefs.accent(c))).takeIf { theme != Theme.WALLPAPER }?.lowercase(),
                c.getString(R.string.appearance_keys, c.getString(HEIGHT_NAMES.getValue(Prefs.height(c))).lowercase()),
            ).joinToString()
        }
    }
}
