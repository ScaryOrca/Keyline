package com.keyline.ime

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import com.keyline.R

/** The keyboard's layout, vibration, keys and swipes. */
internal class KeyboardActivity : Screen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        show(R.string.keyboard, tryIt = true) {
            addView(layoutTiles(), inset(bottom = 10))
            addView(group().apply {
                addView(choice(R.string.setup_vibration, Vibration.entries, VIBRATION_NAMES, Prefs::vibration) {
                    Prefs.setVibration(context, it)
                    click() // how it feels
                })
            }, inset())
            addView(header(R.string.keyboard_full))
            addView(group().apply {
                addView(toggle(R.string.setup_number_row, R.string.setup_number_row_sub, Prefs::numberRow, Prefs::setNumberRow))
                addView(toggle(R.string.setup_hide_comma, R.string.setup_hide_comma_sub, Prefs::hideComma, Prefs::setHideComma))
            }, inset())
            addView(header(R.string.keyboard_swipes))
            addView(group().apply {
                addView(toggle(R.string.setup_enter_gesture, R.string.setup_enter_gesture_sub, Prefs::enterGesture, Prefs::setEnterGesture))
                addView(toggle(R.string.setup_swipe_guide, R.string.setup_swipe_guide_sub, Prefs::swipeGuide, Prefs::setSwipeGuide))
            }, inset())
        }
    }

    /** The strip or compact, as pictures to choose from. */
    private fun layoutTiles(): View = LinearLayout(this).apply {
        addView(
            tile(TileView(context, ::palette, compact = false), R.string.setup_standard, R.string.setup_standard_sub),
            fill(MATCH_PARENT).apply { rightMargin = dp(5) },
        )
        addView(
            tile(TileView(context, ::palette, compact = true), R.string.setup_compact, R.string.setup_compact_sub),
            fill(MATCH_PARENT).apply { leftMargin = dp(5) },
        )
    }

    private fun tile(picture: TileView, name: Int, sub: Int): View = vertical().apply {
        painted { frame(picture.compact == Prefs.compact(context)) }
        pad(12, 12, 12, 12)
        addView(picture, LayoutParams(MATCH_PARENT, dp(74)))
        addView(label(getString(name), 15, semibold) { it.text }.apply { pad(0, 10, 0, 2) })
        addView(label(getString(sub), 12, regular) { it.dim })
        setOnClickListener {
            Prefs.setCompact(context, picture.compact)
            repaint(parent as View)
        }
    }

    companion object {
        private val VIBRATION_NAMES = mapOf(
            Vibration.OFF to R.string.vibration_off,
            Vibration.PHONE to R.string.vibration_phone,
            Vibration.LIGHT to R.string.vibration_light,
            Vibration.STRONG to R.string.vibration_strong,
        )

        /** The main choices made here, in a few words. */
        fun summary(c: Context): String = listOf(
            if (Prefs.compact(c)) R.string.setup_compact else R.string.setup_standard,
            if (Prefs.numberRow(c)) R.string.keyboard_number_row else R.string.keyboard_no_number_row,
        ).joinToString { c.getString(it) }
    }
}
