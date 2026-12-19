package com.keyline.ime

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.TextView
import com.keyline.R
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** A screen of the app in the keyboard's theme, and the pieces such screens are made of. */
internal abstract class Screen : Activity() {
    /** The colors now; on the way from one theme to another, some in between. */
    protected lateinit var palette: SetupColors
        private set
    private val fade = ColorFade()
    protected lateinit var regular: Typeface
    protected lateinit var semibold: Typeface
    protected lateinit var bold: Typeface

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        regular = bundledFont(this, 400, "sans-serif")
        semibold = bundledFont(this, 600, "sans-serif-medium")
        bold = bundledFont(this, 700, "sans-serif-medium")
        val colors = KeylineColors.of(this)
        palette = SetupColors.of(colors)
        styleFor(colors.isDark)
        styleWindow()
    }

    /**
     * Does [paint] to the view now, and again each time the colors or the settings
     * change: nothing is made anew for that, so nothing moves.
     */
    protected fun <V : View> V.painted(paint: V.() -> Unit): V = apply {
        paint()
        val others = tag as? Painter
        tag = Painter {
            others?.paint()
            paint()
        }
    }

    private fun interface Painter {
        fun paint()
    }

    protected fun repaint(view: View) {
        (view.tag as? Painter)?.paint()
        if (view is SetupView) view.invalidate()
        if (view is ViewGroup) for (i in 0 until view.childCount) repaint(view.getChildAt(i))
    }

    /** Shows the settings as they are now, fading to the theme if that has changed. */
    protected fun showChanges() {
        val from = palette
        val colors = KeylineColors.of(this)
        val to = SetupColors.of(colors)
        styleFor(colors.isDark)
        fade.start {
            palette = from.toward(to, it)
            styleWindow()
            repaint(findViewById(android.R.id.content))
        }
    }

    /** What isn't drawn here, light or dark: the dialogs, and the bars' icons. */
    private fun styleFor(dark: Boolean) {
        setTheme(
            if (dark) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar,
        )
        window.setDarkBarIcons(!dark, status = true)
    }

    /** The window and its bars in the screen's color. */
    @Suppress("DEPRECATION")
    private fun styleWindow() {
        window.setBackgroundDrawable(ColorDrawable(palette.bg))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = palette.bg
            window.navigationBarColor = palette.bg
        }
    }

    /**
     * [list], scrolling, edge to edge: it goes out of sight below the status bar,
     * which stays the plain background, but runs on under the navigation bar. [top]
     * stays above it.
     */
    @Suppress("DEPRECATION")
    protected fun edgeToEdge(list: ViewGroup, top: View? = null): View = vertical().apply {
        list.clipToPadding = false
        painted { fillWith(palette.bg) }
        if (top != null) addView(top)
        addView(list, LayoutParams(MATCH_PARENT, 0, 1f))
        setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(0, insets.systemWindowInsetTop, 0, 0)
            list.setPadding(0, 0, 0, insets.systemWindowInsetBottom)
            insets
        }
    }

    // ---------------------------------------------------------------- pieces

    protected fun dp(v: Float): Int = (v * resources.displayMetrics.density).roundToInt()

    protected fun dp(v: Int): Int = dp(v.toFloat())

    /** Sets the padding, in dp. */
    protected fun View.pad(left: Int, top: Int, right: Int, bottom: Int) =
        setPadding(dp(left), dp(top), dp(right), dp(bottom))

    protected fun label(s: String, sp: Int, face: Typeface, color: (SetupColors) -> Int) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp.toFloat())
        typeface = face
        painted { setTextColor(color(palette)) }
        includeFontPadding = false
    }

    protected fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    /** The width the other views in a row leave. */
    protected fun fill(height: Int = WRAP_CONTENT) = LayoutParams(0, height, 1f)

    /** Full width, less the 16dp margin at each side; margins above and below in dp. */
    protected fun inset(top: Int = 0, bottom: Int = 0) = LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        setMargins(dp(16), dp(top), dp(16), dp(bottom))
    }

    /** Fills the view's background, changing the one it has if it can. */
    protected fun View.fillWith(color: Int) {
        val had = background as? ColorDrawable
        if (had != null) had.color = color else background = ColorDrawable(color)
    }

    protected fun View.outline(color: Int) = shape().setStroke(max(1, dp(1.5f)), color)

    /** The view's background as a shape, made if it has none. */
    protected fun View.shape() = background as? GradientDrawable ?: GradientDrawable().also { background = it }

    protected fun header(title: Int): View =
        label(getString(title).uppercase(Locale.getDefault()), 12, bold) { it.accent }.apply {
            letterSpacing = 0.12f
            pad(22, 28, 22, 10)
        }

    /** A block of rows on the surface colour, a hairline between each. */
    protected fun group() = vertical().apply {
        val line = GradientDrawable().apply { setSize(1, max(1, dp(1))) }
        painted {
            fillWith(palette.surface)
            line.setColor(palette.line)
            invalidate()
        }
        dividerDrawable = line
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }

    protected fun row() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        pad(16, 14, 16, 14)
        painted { fillWith(palette.surface) }
        minimumHeight = dp(56)
    }

    protected fun titled(title: Int, sub: Int): View = vertical().apply {
        addView(label(getString(title), 16, semibold) { it.text })
        addView(label(getString(sub), 13, regular) { it.dim }.apply {
            pad(0, 3, 0, 0)
            setLineSpacing(dp(1).toFloat(), 1f)
        })
    }

    /** A row that leads somewhere. */
    protected fun link(title: Int, sub: Int, onClick: () -> Unit): View = row().apply {
        addView(titled(title, sub), fill())
        setOnClickListener { onClick() }
    }

    /** A screen's name, after an arrow back. */
    protected fun titleBar(title: Int): View = row().apply {
        painted { fillWith(palette.bg) }
        pad(8, 4, 16, 4)
        addView(iconButton(Glyph.BACK, getString(R.string.back)) { finish() })
        addView(label(getString(title), 20, bold) { it.text }.apply { pad(6, 0, 0, 0) }, fill())
    }

    protected fun iconButton(glyph: Glyph, name: String, onClick: () -> Unit): View =
        LineIcon(this, ::palette, glyph, { if (glyph == Glyph.REMOVE) it.dim else it.text }).apply {
            pad(9, 9, 9, 9)
            contentDescription = name
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            layoutParams = LayoutParams(dp(48), dp(48))
            setOnClickListener { onClick() }
        }

    /** A field to type in; [type] as for [TextView.setInputType], and at most [max] characters. */
    protected fun field(hint: Int, type: Int, max: Int = Int.MAX_VALUE) = EditText(this).apply {
        setHint(hint)
        inputType = type
        filters = arrayOf(InputFilter.LengthFilter(max))
        pad(16, 14, 16, 14)
        painted {
            fillWith(palette.field)
            setTextColor(palette.text)
            setHintTextColor(palette.dim)
            highlightColor = blend(palette.field, palette.accent, 0.4f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) textCursorDrawable?.setTint(palette.accent)
        }
        typeface = regular
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    }

    /** Told of each change to a field's text. */
    protected abstract class Changed : TextWatcher {
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
    }

    /** A line or two explaining what is, or isn't, there. */
    protected fun note(text: Int): View = label(getString(text), 14, regular) { it.dim }.apply {
        setLineSpacing(dp(2).toFloat(), 1f)
        pad(22, 8, 22, 16)
    }
}
