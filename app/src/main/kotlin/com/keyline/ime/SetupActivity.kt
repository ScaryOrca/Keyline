package com.keyline.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.ScrollView
import android.widget.TextView
import com.keyline.R
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The launcher screen, in the keyboard's own look: setup (turn it on, switch to
 * it) until done, a field to try it, the settings, what it has learned, the
 * main gestures, and credits. Light or dark with the phone.
 */
class SetupActivity : Activity() {
    private lateinit var palette: SetupColors
    private lateinit var regular: Typeface
    private lateinit var semibold: Typeface
    private lateinit var bold: Typeface

    private lateinit var setupSlot: FrameLayout
    private lateinit var stripTile: TileView
    private lateinit var compactTile: TileView

    /** What it has learned: the words known, the taps seen, and their spread. */
    private lateinit var stats: List<TextView>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        palette = if (dark) SetupColors.DARK else SetupColors.LIGHT
        regular = KeylineView.font(this, 400, "sans-serif")
        semibold = KeylineView.font(this, 600, "sans-serif-medium")
        bold = KeylineView.font(this, 700, "sans-serif-medium")
        styleWindow(dark)

        setupSlot = FrameLayout(this)
        val page = vertical().apply {
            addView(hero())
            addView(StripView(context, palette, regular), LayoutParams(MATCH_PARENT, dp(84)))
            addView(setupSlot, inset(top = 18))
            addView(tryField(), inset(top = 14))
            addView(header(R.string.setup_section_keyboard))
            addView(layoutTiles(), inset(bottom = 10))
            addView(keyboardSettings(), inset())
            addView(header(R.string.setup_section_typing))
            addView(typingSettings(), inset())
            addView(header(R.string.setup_section_learned))
            addView(learned(), inset())
            addView(forgetButton(), inset(top = 10))
            addView(header(R.string.setup_section_how))
            addView(gestures(), inset())
            addView(about())
        }
        setContentView(edgeToEdge(page))
    }

    /** The bars the screen's colour, their icons dark on light. */
    @Suppress("DEPRECATION")
    private fun styleWindow(dark: Boolean) {
        window.setBackgroundDrawable(ColorDrawable(palette.bg))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = palette.bg
            window.navigationBarColor = palette.bg
        }
        if (dark) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.decorView.windowInsetsController?.setSystemBarsAppearance(light, light)
        } else {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    /**
     * [page], scrolling, edge to edge: it goes out of sight below the status bar,
     * which stays the plain background, but runs on under the navigation bar.
     */
    @Suppress("DEPRECATION")
    private fun edgeToEdge(page: View): View {
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            addView(page)
        }
        return FrameLayout(this).apply {
            setBackgroundColor(palette.bg)
            addView(scroll)
            setOnApplyWindowInsetsListener { v, insets ->
                v.setPadding(0, insets.systemWindowInsetTop, 0, 0)
                scroll.setPadding(0, 0, 0, insets.systemWindowInsetBottom)
                insets
            }
        }
    }

    override fun onResume() {
        super.onResume()
        showSetup()
        showLayout()
        whenLoaded(::showStats)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Back from the keyboard picker (a dialog, so no onResume).
        if (hasFocus) {
            showSetup()
            whenLoaded(::showStats)
        }
    }

    private fun whenLoaded(action: () -> Unit) = Engine.get(this).whenReady(action)

    // -------------------------------------------------------------- sections

    /** The name; the strip goes below, as someone types "keyline" on it. */
    private fun hero(): View = vertical().apply {
        pad(22, 28, 22, 22)
        addView(label(getString(R.string.app_name), 40, bold, palette.text))
        addView(label(getString(R.string.setup_tagline), 16, regular, palette.dim))
    }

    /** Setup's two steps, ticked as they're done; once both are, one line saying so. */
    private fun showSetup() {
        setupSlot.removeAllViews()
        val enabled = isEnabled()
        setupSlot.addView(if (enabled && isCurrent()) readyRow() else setupSteps(enabled))
    }

    private fun readyRow(): View = row().apply {
        val dot = View(context).apply { background = ColorDrawable(palette.accent) }
        addView(dot, LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(14) })
        addView(titled(R.string.setup_ready, R.string.setup_ready_sub), fill())
        addView(label(getString(R.string.setup_switch_action), 14, semibold, palette.accent).apply {
            pad(12, 8, 0, 8)
            setOnClickListener { showPicker() }
        })
    }

    private fun setupSteps(enabled: Boolean): View = group().apply {
        addView(
            step(
                1, enabled, R.string.setup_enable_title, R.string.setup_enable_sub,
                R.string.setup_enable_action.takeUnless { enabled },
            ) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
        )
        addView(
            step(
                2, false, R.string.setup_switch_title, R.string.setup_switch_sub,
                R.string.setup_switch_action.takeIf { enabled },
            ) { showPicker() },
        )
    }

    private fun step(n: Int, done: Boolean, title: Int, sub: Int, action: Int?, onClick: () -> Unit): View =
        row().apply {
            val number = label(if (done) "✓" else "$n", 14, bold, if (done) palette.accentText else palette.dim)
            number.gravity = Gravity.CENTER
            number.background = if (done) ColorDrawable(palette.accent) else outline(palette.dim)
            addView(number, LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(14) })
            addView(titled(title, sub), fill())
            if (action != null) {
                val button = label(getString(action), 14, bold, palette.accentText)
                button.background = ColorDrawable(palette.accent)
                button.pad(14, 9, 14, 9)
                button.setOnClickListener { onClick() }
                addView(button, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(10) })
            }
        }

    private fun showPicker() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }

    private fun isEnabled(): Boolean =
        getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == packageName }

    /** Whether Keyline is the keyboard in use. */
    private fun isCurrent(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true

    private fun tryField(): View = EditText(this).apply {
        setHint(R.string.setup_try)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE
        minLines = 3
        gravity = Gravity.TOP
        background = ColorDrawable(palette.field)
        pad(16, 14, 16, 14)
        setTextColor(palette.text)
        setHintTextColor(palette.dim)
        typeface = regular
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    }

    /** The strip or compact, as pictures to choose from. */
    private fun layoutTiles(): View {
        stripTile = TileView(this, palette, compact = false)
        compactTile = TileView(this, palette, compact = true)
        return LinearLayout(this).apply {
            addView(
                tile(stripTile, R.string.setup_strip, R.string.setup_strip_sub),
                fill().apply { rightMargin = dp(5) },
            )
            addView(
                tile(compactTile, R.string.setup_compact, R.string.setup_compact_sub),
                fill().apply { leftMargin = dp(5) },
            )
        }
    }

    private fun tile(picture: TileView, name: Int, sub: Int): View = vertical().apply {
        pad(12, 12, 12, 12)
        addView(picture, LayoutParams(MATCH_PARENT, dp(74)))
        addView(label(getString(name), 15, semibold, palette.text).apply { pad(0, 10, 0, 2) })
        addView(label(getString(sub), 12, regular, palette.dim))
        setOnClickListener {
            Prefs.setCompact(context, picture.compact)
            showLayout()
        }
    }

    /** Frames the chosen layout's tile in the accent. */
    private fun showLayout() {
        val compact = Prefs.compact(this)
        for (picture in listOf(stripTile, compactTile)) {
            val chosen = picture.compact == compact
            (picture.parent as View).apply {
                background = GradientDrawable().apply {
                    setColor(palette.surface)
                    setStroke(dp(2), if (chosen) palette.accent else palette.surface)
                }
                isSelected = chosen
            }
        }
    }

    private fun keyboardSettings(): View = group().apply {
        addView(toggle(R.string.setup_number_row, R.string.setup_number_row_sub, Prefs.numberRow(context)) {
            Prefs.setNumberRow(context, it)
        })
        addView(toggle(R.string.setup_hide_comma, R.string.setup_hide_comma_sub, Prefs.hideComma(context)) {
            Prefs.setHideComma(context, it)
        })
    }

    private fun typingSettings(): View = group().apply {
        addView(toggle(R.string.setup_autocorrect, R.string.setup_autocorrect_sub, Prefs.autocorrect(context)) {
            Prefs.setAutocorrect(context, it)
        })
        addView(toggle(R.string.setup_enter_gesture, R.string.setup_enter_gesture_sub, Prefs.enterGesture(context)) {
            Prefs.setEnterGesture(context, it)
        })
        addView(toggle(R.string.setup_swipe_guide, R.string.setup_swipe_guide_sub, Prefs.swipeGuide(context)) {
            Prefs.setSwipeGuide(context, it)
        })
    }

    /** A setting: its name and what it does, and a square switch; the whole row toggles it. */
    private fun toggle(title: Int, sub: Int, on: Boolean, set: (Boolean) -> Unit): View = row().apply {
        val switch = SquareSwitch(context, palette, on)
        addView(titled(title, sub), fill())
        addView(switch, LayoutParams(dp(44), dp(24)).apply { leftMargin = dp(14) })
        contentDescription = getString(title)
        setOnClickListener {
            switch.on = !switch.on
            set(switch.on)
        }
    }

    /** What it has learned, as three numbers. */
    private fun learned(): View {
        stats = List(3) { label("–", 24, bold, palette.text) }
        val names = listOf(R.string.setup_stat_words, R.string.setup_stat_taps, R.string.setup_stat_spread)
        return LinearLayout(this).apply {
            for ((i, number) in stats.withIndex()) {
                val box = vertical().apply {
                    background = ColorDrawable(palette.surface)
                    pad(12, 14, 12, 14)
                    addView(number)
                    addView(label(getString(names[i]), 12, regular, palette.dim))
                }
                addView(box, LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) leftMargin = dp(10) })
            }
        }
    }

    private fun showStats() {
        val decoder = Engine.get(this).decoder ?: return
        val count = NumberFormat.getIntegerInstance()
        val (words, taps, spread) = stats
        words.text = count.format(decoder.languageModel.size)
        taps.text = count.format(decoder.touchModel.observations)
        spread.text = String.format(Locale.getDefault(), "%.2f", decoder.touchModel.sigma)
    }

    private fun forgetButton(): View = label(getString(R.string.setup_reset), 15, semibold, palette.danger).apply {
        gravity = Gravity.CENTER
        pad(0, 13, 0, 13)
        background = outline(palette.line)
        setOnClickListener {
            AlertDialog.Builder(context)
                .setMessage(R.string.setup_reset_confirm)
                .setPositiveButton(R.string.setup_reset) { _, _ ->
                    Engine.get(context).resetLearning()
                    whenLoaded(::showStats)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /** The main gestures, with the full list a tap away. */
    private fun gestures(): View {
        val all = label(getString(R.string.setup_gestures), 14, regular, palette.text).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            pad(16, 14, 16, 4)
            visibility = View.GONE
        }
        val more = label(getString(R.string.setup_all_gestures), 14, semibold, palette.accent).apply {
            pad(16, 14, 16, 14)
            setOnClickListener {
                val open = all.visibility != View.VISIBLE
                all.visibility = if (open) View.VISIBLE else View.GONE
                setText(if (open) R.string.setup_fewer_gestures else R.string.setup_all_gestures)
            }
        }
        return group().apply {
            addView(gesture(Gesture.TAP, R.string.setup_how_tap, R.string.setup_how_tap_sub))
            addView(gesture(Gesture.SPACE, R.string.setup_how_space, R.string.setup_how_space_sub))
            addView(gesture(Gesture.HOLD, R.string.setup_how_hold, R.string.setup_how_hold_sub))
            addView(gesture(Gesture.LEFT, R.string.setup_how_swipe, R.string.setup_how_swipe_sub))
            addView(all)
            addView(more)
        }
    }

    private fun gesture(icon: Gesture, title: Int, sub: Int): View = row().apply {
        gravity = Gravity.TOP
        pad(16, 13, 16, 13)
        addView(
            GestureIcon(context, palette, icon),
            LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(14) },
        )
        addView(titled(title, sub), fill())
    }

    /** Which build is installed, to tell an old install from a new one; and credits. */
    private fun about(): View {
        val text = buildString {
            try {
                val built = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
                append(getString(R.string.setup_installed, DateFormat.getDateTimeInstance().format(Date(built))))
                append('\n')
            } catch (_: PackageManager.NameNotFoundException) {
                // Our own package is always there.
            }
            append(getString(R.string.setup_credits))
        }
        return label(text, 12, regular, palette.dim).apply {
            setLineSpacing(dp(2).toFloat(), 1f)
            pad(22, 24, 22, 28)
        }
    }

    // ---------------------------------------------------------------- pieces

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun dp(v: Int): Int = dp(v.toFloat())

    /** Sets the padding, in dp. */
    private fun View.pad(left: Int, top: Int, right: Int, bottom: Int) =
        setPadding(dp(left), dp(top), dp(right), dp(bottom))

    private fun label(s: String, sp: Int, face: Typeface, color: Int) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp.toFloat())
        typeface = face
        setTextColor(color)
        includeFontPadding = false
    }

    private fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    /** The width the other views in a row leave. */
    private fun fill() = LayoutParams(0, WRAP_CONTENT, 1f)

    /** Full width, less the 16dp margin at each side; margins above and below in dp. */
    private fun inset(top: Int = 0, bottom: Int = 0) = LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        setMargins(dp(16), dp(top), dp(16), dp(bottom))
    }

    private fun outline(color: Int) = GradientDrawable().apply { setStroke(max(1, dp(1.5f)), color) }

    private fun header(title: Int): View =
        label(getString(title).uppercase(Locale.getDefault()), 12, bold, palette.accent).apply {
            letterSpacing = 0.12f
            pad(22, 28, 22, 10)
        }

    /** A block of rows on the surface colour, a hairline between each. */
    private fun group() = vertical().apply {
        background = ColorDrawable(palette.surface)
        dividerDrawable = GradientDrawable().apply {
            setColor(palette.line)
            setSize(1, max(1, dp(1)))
        }
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }

    private fun row() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        pad(16, 14, 16, 14)
        background = ColorDrawable(palette.surface)
        minimumHeight = dp(56)
    }

    private fun titled(title: Int, sub: Int): View = vertical().apply {
        addView(label(getString(title), 16, semibold, palette.text))
        addView(label(getString(sub), 13, regular, palette.dim).apply {
            pad(0, 3, 0, 0)
            setLineSpacing(dp(1).toFloat(), 1f)
        })
    }
}
