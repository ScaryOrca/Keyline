package com.keyline.ime

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout.LayoutParams
import com.keyline.R

/** The main gestures, with the full list a tap away, and a field to try them in. */
internal class GesturesActivity : Screen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        show(R.string.gestures, tryIt = true) { addView(gestures(), inset()) }
    }

    private fun gestures(): View {
        val all = label(getString(R.string.setup_gestures), 14, regular) { it.text }.apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            pad(16, 14, 16, 4)
            visibility = View.GONE
        }
        val more = label(getString(R.string.setup_all_gestures), 14, semibold) { it.accent }.apply {
            pad(16, 14, 16, 14)
            setOnClickListener {
                val open = all.visibility != View.VISIBLE
                all.visibility = if (open) View.VISIBLE else View.GONE
                setText(if (open) R.string.setup_fewer_gestures else R.string.setup_all_gestures)
            }
        }
        return group().apply {
            addView(gesture(Glyph.TAP, R.string.setup_how_tap, R.string.setup_how_tap_sub))
            addView(gesture(Glyph.SPACE, R.string.setup_how_space, R.string.setup_how_space_sub))
            addView(gesture(Glyph.HOLD, R.string.setup_how_hold, R.string.setup_how_hold_sub))
            addView(gesture(Glyph.LEFT, R.string.setup_how_swipe, R.string.setup_how_swipe_sub))
            addView(all)
            addView(more)
        }
    }

    private fun gesture(icon: Glyph, title: Int, sub: Int): View = row().apply {
        gravity = Gravity.TOP
        pad(16, 13, 16, 13)
        addView(
            LineIcon(context, ::palette, icon),
            LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(14) },
        )
        addView(titled(title, sub), fill())
    }
}
