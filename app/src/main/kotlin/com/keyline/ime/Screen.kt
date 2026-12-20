package com.keyline.ime

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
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
import android.widget.ScrollView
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

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        // After each layout, so rows added later (a search, a list filling in) show presses too.
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnGlobalLayoutListener { showPresses(content) }
    }

    /**
     * Gives each view that can be tapped a shade over it while pressed: square,
     * as the keyboard's keys are, in the text color, faint.
     */
    private fun showPresses(view: View) {
        if (view.hasOnClickListeners() && view !is EditText) {
            val press = ColorStateList.valueOf(pressColor())
            val ripple = view.foreground as? RippleDrawable
            if (ripple == null) view.foreground = RippleDrawable(press, null, ColorDrawable(Color.WHITE)) else ripple.setColor(press)
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) showPresses(view.getChildAt(i))
    }

    private fun pressColor() = palette.text and 0xFFFFFF or (PRESS_ALPHA shl 24)

    override fun onStart() {
        super.onStart()
        // The theme and the settings may have been changed on another screen.
        val colors = KeylineColors.of(this)
        palette = SetupColors.of(colors)
        styleFor(colors.isDark)
        styleWindow()
        repaint(findViewById(android.R.id.content))
    }

    protected fun open(screen: Class<out Activity>) = startActivity(Intent(this, screen))

    protected fun whenLoaded(action: () -> Unit) = Engine.get(this).whenReady(action)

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
        (view.foreground as? RippleDrawable)?.setColor(ColorStateList.valueOf(pressColor()))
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
     * stays above it, and [bottom] below, over the navigation bar or the keyboard.
     */
    @Suppress("DEPRECATION")
    protected fun edgeToEdge(list: ViewGroup, top: View? = null, bottom: View? = null): View = vertical().apply {
        list.clipToPadding = false
        painted { fillWith(palette.bg) }
        if (top != null) addView(top)
        addView(list, LayoutParams(MATCH_PARENT, 0, 1f))
        if (bottom != null) addView(bottom)
        setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(0, insets.systemWindowInsetTop, 0, 0)
            (bottom ?: list).setPadding(0, 0, 0, insets.systemWindowInsetBottom)
            insets
        }
    }

    /** Shows a page under its [title], with a field to try the keyboard kept in sight below if [tryIt]. */
    protected fun show(title: Int, tryIt: Boolean = false, page: LinearLayout.() -> Unit) {
        val content = vertical().apply {
            pad(0, 4, 0, 20)
            page()
        }
        val list = ScrollView(this).apply { addView(content) }
        setContentView(edgeToEdge(list, titleBar(title), if (tryIt) tryBar() else null))
    }

    private fun tryBar(): View = vertical().apply {
        val line = View(context).painted { fillWith(palette.line) }
        addView(line, LayoutParams(MATCH_PARENT, max(1, dp(1))))
        addView(tryField(), inset(top = 10, bottom = 12))
    }

    protected fun tryField(): View = field(
        R.string.setup_try,
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
    ).apply { maxLines = 3 }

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

    /** A block of rows on the surface color, a hairline between each. */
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

    protected fun titled(title: Int, sub: Int): View = titled(getString(title)) { getString(sub) }

    /** A name, and below it what [sub] gives, asked again at each repaint. */
    protected fun titled(title: String, sub: () -> String): View = vertical().apply {
        addView(label(title, 16, semibold) { it.text })
        addView(label("", 13, regular) { it.dim }.apply {
            pad(0, 3, 0, 0)
            setLineSpacing(dp(1).toFloat(), 1f)
            painted { sub().let { if (!text.contentEquals(it)) text = it } }
        })
    }

    /** A row that leads somewhere. */
    protected fun link(title: Int, sub: Int, onClick: () -> Unit): View = row().apply {
        addView(titled(title, sub), fill())
        setOnClickListener { onClick() }
    }

    /** A setting that is one of a few: its name, and a button for each. */
    protected fun <T> choice(
        title: Int,
        values: List<T>,
        names: Map<T, Int>,
        get: (Context) -> T,
        set: View.(T) -> Unit,
    ): View = vertical().apply {
        pad(16, 14, 16, 16)
        addView(label(getString(title), 16, semibold) { it.text }.apply { pad(0, 0, 0, 10) })
        addView(segments(values, names, { get(context) }, set))
    }

    /** Buttons side by side, the one chosen in the accent. */
    private fun <T> segments(values: List<T>, names: Map<T, Int>, get: () -> T, set: View.(T) -> Unit): View =
        LinearLayout(this).apply {
            for (value in values) {
                val button = label(getString(names.getValue(value)), 13, semibold) {
                    if (value == get()) it.accentText else it.text
                }
                button.gravity = Gravity.CENTER
                button.maxLines = 1
                button.painted {
                    isSelected = value == get()
                    fillWith(if (isSelected) palette.accent else palette.segment)
                }
                button.setOnClickListener {
                    it.set(value)
                    repaint(this)
                }
                addView(button, fill(dp(44)))
            }
        }

    /** A setting: its name and what it does, and a square switch; the whole row toggles it. */
    protected fun toggle(title: Int, sub: Int, get: (Context) -> Boolean, set: (Context, Boolean) -> Unit) = row().apply {
        val switch = SquareSwitch(context, ::palette, get(context)).painted { on = get(context) }
        addView(titled(title, sub), fill())
        addView(switch, LayoutParams(dp(44), dp(24)).apply { leftMargin = dp(14) })
        contentDescription = getString(title)
        setOnClickListener {
            switch.on = !switch.on
            set(context, switch.on)
        }
    }

    /** A tile's background, with an accent frame if it is the one chosen. */
    protected fun View.frame(chosen: Boolean) {
        shape().apply {
            setColor(palette.surface)
            setStroke(dp(2), if (chosen) palette.accent else palette.surface)
        }
        isSelected = chosen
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

    private companion object {
        /** How strong the shade over a pressed row or button is, of 255. */
        const val PRESS_ALPHA = 0x2E
    }
}
