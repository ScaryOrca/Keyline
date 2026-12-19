package com.keyline.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.keyline.R

/**
 * The keyboard, and over its suggestion bar, the password manager's entries
 * ([Logins]) when there are any. These are views, as they are drawn by another
 * process; everything else [keyboard] draws itself.
 *
 * Entries sit on top of the whole window, so nothing can be drawn over them: they
 * are hidden while the keyboard needs the bar for anything else, such as a key's
 * popup, and cut off by hand at the bar's ends.
 */
@SuppressLint("ViewConstructor") // only made in code
internal class KeyboardFrame(val keyboard: KeylineView) : FrameLayout(keyboard.context) {
    private val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val bar = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFillViewport = true
        visibility = INVISIBLE
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        setOnScrollChangeListener { _, _, _, _, _ -> cut() }
    }
    private val pasteKey = PasteKey(context)
    private var entries = emptyList<View>()
    private val area = Rect()

    init {
        addView(keyboard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(bar, LayoutParams(0, 0)) // placed by place()
        keyboard.onBarChange = ::place
    }

    /** Shows [logins] in place of the suggestions, none to show those again. [copy] is offered first, to paste. */
    fun show(logins: List<View>, copy: String?) {
        pasteKey.copy = copy
        pasteKey.visibility = if (copy == null) GONE else VISIBLE
        if (logins != entries) {
            entries = logins
            row.removeAllViews()
            if (logins.isNotEmpty()) row.addView(pasteKey, LinearLayout.LayoutParams(keyboard.barHeight, LayoutParams.MATCH_PARENT))
            for (view in logins) {
                (view.parent as? ViewGroup)?.removeView(view) // from the keyboard before it was remade
                row.addView(view)
            }
            bar.scrollTo(0, 0)
        }
        place()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        place()
    }

    /** Puts the entries where the suggestions are, or hides them if the keyboard is using the bar. */
    private fun place() {
        val free = entries.isNotEmpty() && keyboard.freeBar(area)
        if (free) {
            bar.setBackgroundColor(keyboard.barColor)
            bar.measure(
                MeasureSpec.makeMeasureSpec(area.width(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(area.height(), MeasureSpec.EXACTLY),
            )
            bar.layout(area.left, area.top, area.right, area.bottom)
            cut()
        }
        bar.visibility = if (free) VISIBLE else INVISIBLE
    }

    /** Cuts the entries off at the bar's ends, which Android doesn't do for them. */
    private fun cut() {
        for (view in entries) {
            val from = bar.scrollX - view.left
            val shown = Rect(from.coerceAtLeast(0), 0, (from + bar.width).coerceAtMost(view.width), view.height)
            view.visibility = if (shown.isEmpty) INVISIBLE else VISIBLE
            if (!shown.isEmpty) view.clipBounds = shown
        }
    }

    /** Pastes the copy just made, which the entries would otherwise hide. */
    private inner class PasteKey(context: Context) : View(context) {
        var copy: String? = null

        init {
            contentDescription = context.getString(R.string.paste)
            setOnClickListener { copy?.let(keyboard::paste) }
        }

        override fun onDraw(c: Canvas) = keyboard.drawClipboard(c, width / 2f, height / 2f)
    }
}
