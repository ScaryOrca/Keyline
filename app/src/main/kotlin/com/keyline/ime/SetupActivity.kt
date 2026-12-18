package com.keyline.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.keyline.R
import java.io.IOException
import java.text.DateFormat
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The launcher screen, in the keyboard's own look: setup (turn it on, switch to
 * it) until done, a field to try it, the settings, what it has learned, the
 * main gestures, and credits. In the keyboard's theme.
 */
class SetupActivity : Activity() {
    private lateinit var palette: SetupColors
    private lateinit var regular: Typeface
    private lateinit var semibold: Typeface
    private lateinit var bold: Typeface

    private lateinit var setupSlot: FrameLayout
    private lateinit var stripTile: TileView
    private lateinit var compactTile: TileView
    private lateinit var tryField: EditText
    private lateinit var scroll: ScrollView

    /** The keyboard as it will look; and whether that is the full one. */
    private lateinit var preview: KeyboardPreview
    private var previewFull = false

    /** What it has learned: the words known, the taps seen, and their spread. */
    private lateinit var stats: List<TextView>

    /** Whether the export being saved takes the pinned clips along. */
    private var exportClips = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportClips = savedInstanceState?.getBoolean(EXPORT_CLIPS) ?: false
        previewFull = savedInstanceState?.getBoolean(PREVIEW_FULL) ?: false
        regular = bundledFont(this, 400, "sans-serif")
        semibold = bundledFont(this, 600, "sans-serif-medium")
        bold = bundledFont(this, 700, "sans-serif-medium")
        build()
    }

    /** Makes the whole screen, in the theme chosen. */
    private fun build() {
        val colors = KeylineColors.of(this)
        palette = SetupColors.of(colors)
        // For the dialogs and the text field's handles.
        setTheme(
            if (colors.isDark) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar,
        )
        styleWindow(colors.isDark)

        setupSlot = FrameLayout(this)
        tryField = tryField()
        preview = KeyboardPreview(this)
        val page = vertical().apply {
            addView(hero())
            addView(StripView(context, palette, regular), LayoutParams(MATCH_PARENT, dp(84)))
            addView(setupSlot, inset(top = 18))
            addView(tryField, inset(top = 14))
            addView(header(R.string.setup_section_look))
            addView(themeTiles(), inset())
            addView(if (wallpaperColors()) wallpaperNote() else accents(), inset(top = 10, bottom = 10))
            addView(feelSettings(), inset(bottom = 10))
            addView(previewChoice(), inset())
            addView(preview, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(header(R.string.setup_section_keyboard))
            addView(layoutTiles(), inset(bottom = 10))
            addView(keyboardSettings(), inset())
            addView(header(R.string.setup_section_typing))
            addView(typingSettings(), inset())
            addView(header(R.string.setup_section_learned))
            addView(learned(), inset())
            addView(backupRows(), inset(top = 10))
            addView(forgetButton(), inset(top = 10))
            addView(header(R.string.setup_section_how))
            addView(gestures(), inset())
            addView(about())
        }
        setContentView(edgeToEdge(page))
        showPreview()
    }

    /** Makes the screen again after a change of colors, as far down and with the same text. */
    private fun rebuild() {
        val y = scroll.scrollY
        val text = tryField.text.toString()
        val cursor = tryField.selectionStart.takeIf { tryField.hasFocus() }
        build()
        tryField.setText(text)
        if (cursor != null) {
            tryField.requestFocus()
            tryField.setSelection(cursor)
        }
        showAll()
        scroll.post { scroll.scrollTo(0, y) }
    }

    /** Everything that can change while the screen is away. */
    private fun showAll() {
        showSetup()
        showLayout()
        whenLoaded(::showStats)
    }

    /** The bars the screen's colour, their icons dark on light. */
    @Suppress("DEPRECATION")
    private fun styleWindow(dark: Boolean) {
        window.setBackgroundDrawable(ColorDrawable(palette.bg))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = palette.bg
            window.navigationBarColor = palette.bg
        }
        window.setDarkBarIcons(!dark, status = true)
    }

    /**
     * [page], scrolling, edge to edge: it goes out of sight below the status bar,
     * which stays the plain background, but runs on under the navigation bar.
     */
    @Suppress("DEPRECATION")
    private fun edgeToEdge(page: View): View {
        scroll = ScrollView(this).apply {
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
        showAll()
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

    private fun tryField() = EditText(this).apply {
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

    // --------------------------------------------------------- look and feel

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
        val accent = Prefs.accent(context)
        fun of(theme: Theme) = SetupColors.of(KeylineColors.of(context, theme, accent))
        val picture = if (theme == Theme.AUTO) {
            TileView(context, of(Theme.DARK), compact = false, others = of(Theme.LIGHT))
        } else {
            TileView(context, of(theme), compact = false)
        }
        pad(10, 10, 10, 10)
        addView(picture, LayoutParams(MATCH_PARENT, dp(46)))
        addView(label(getString(THEME_NAMES.getValue(theme)), 13, semibold, palette.text).apply { pad(0, 9, 0, 0) })
        frame(theme == Prefs.theme(context))
        setOnClickListener {
            if (theme == Prefs.theme(context)) return@setOnClickListener
            Prefs.setTheme(context, theme)
            rebuild()
        }
    }

    /** Whether the theme takes its colors, accent and all, from the wallpaper. */
    private fun wallpaperColors() = Prefs.theme(this).let { it == Theme.WALLPAPER && it in Theme.available }

    private fun wallpaperNote(): View = label(getString(R.string.setup_wallpaper_note), 13, regular, palette.dim).apply {
        background = ColorDrawable(palette.surface)
        pad(16, 14, 16, 14)
    }

    private fun accents(): View = LinearLayout(this).apply {
        background = ColorDrawable(palette.surface)
        pad(6, 4, 6, 4)
        val isDark = KeylineColors.of(context).isDark
        for (accent in Accent.entries) {
            val chosen = accent == Prefs.accent(context)
            val swatch = Swatch(context, palette, if (isDark) accent.onDark else accent.onLight, chosen)
            swatch.contentDescription = getString(ACCENT_NAMES.getValue(accent))
            swatch.isSelected = chosen
            swatch.setOnClickListener {
                if (accent == Prefs.accent(context)) return@setOnClickListener
                Prefs.setAccent(context, accent)
                rebuild()
            }
            addView(swatch, fill(dp(48)))
        }
    }

    private fun feelSettings(): View = group().apply {
        addView(choice(R.string.setup_height, KeyHeight.entries, HEIGHT_NAMES, Prefs::height) {
            Prefs.setHeight(context, it)
            showPreview()
        })
        addView(choice(R.string.setup_vibration, Vibration.entries, VIBRATION_NAMES, Prefs::vibration) {
            Prefs.setVibration(context, it)
            click() // how it feels
        })
    }

    /** A setting that is one of a few: its name, and a button for each. */
    private fun <T> choice(
        title: Int,
        values: List<T>,
        names: Map<T, Int>,
        get: (Context) -> T,
        set: View.(T) -> Unit,
    ): View = vertical().apply {
        pad(16, 14, 16, 16)
        addView(label(getString(title), 16, semibold, palette.text).apply { pad(0, 0, 0, 10) })
        addView(segments(values, names, { get(context) }, set))
    }

    /** Buttons side by side, the one chosen in the accent. */
    private fun <T> segments(values: List<T>, names: Map<T, Int>, get: () -> T, set: View.(T) -> Unit): View {
        val buttons = values.map { value ->
            label(getString(names.getValue(value)), 13, semibold, palette.text).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            }
        }
        fun show() {
            for ((button, value) in buttons.zip(values)) {
                val chosen = value == get()
                button.background = ColorDrawable(if (chosen) palette.accent else palette.segment)
                button.setTextColor(if (chosen) palette.accentText else palette.text)
                button.isSelected = chosen
            }
        }
        show()
        return LinearLayout(this).apply {
            for ((button, value) in buttons.zip(values)) {
                button.setOnClickListener {
                    button.set(value)
                    show()
                }
                addView(button, fill(dp(44)))
            }
        }
    }

    private fun previewChoice(): View = segments(
        listOf(false, true),
        mapOf(false to R.string.setup_strip, true to R.string.setup_preview_full),
        { previewFull },
    ) {
        previewFull = it
        showPreview()
    }

    private fun showPreview() = preview.show(previewFull)

    // -------------------------------------------------------------- settings

    /** The strip or compact, as pictures to choose from. */
    private fun layoutTiles(): View {
        stripTile = TileView(this, palette, compact = false)
        compactTile = TileView(this, palette, compact = true)
        return LinearLayout(this).apply {
            addView(
                tile(stripTile, R.string.setup_strip, R.string.setup_strip_sub),
                fill(MATCH_PARENT).apply { rightMargin = dp(5) },
            )
            addView(
                tile(compactTile, R.string.setup_compact, R.string.setup_compact_sub),
                fill(MATCH_PARENT).apply { leftMargin = dp(5) },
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
            showPreview()
        }
    }

    /** Frames the chosen layout's tile in the accent. */
    private fun showLayout() {
        val compact = Prefs.compact(this)
        for (picture in listOf(stripTile, compactTile)) {
            (picture.parent as View).frame(picture.compact == compact)
        }
    }

    /** A tile's background, with an accent frame if it is the one chosen. */
    private fun View.frame(chosen: Boolean) {
        background = GradientDrawable().apply {
            setColor(palette.surface)
            setStroke(dp(2), if (chosen) palette.accent else palette.surface)
        }
        isSelected = chosen
    }

    private fun keyboardSettings(): View = group().apply {
        addView(toggle(R.string.setup_number_row, R.string.setup_number_row_sub, Prefs::numberRow, Prefs::setNumberRow))
        addView(toggle(R.string.setup_hide_comma, R.string.setup_hide_comma_sub, Prefs::hideComma, Prefs::setHideComma))
    }

    private fun typingSettings(): View = group().apply {
        addView(toggle(R.string.setup_autocorrect, R.string.setup_autocorrect_sub, Prefs::autocorrect, Prefs::setAutocorrect))
        addView(toggle(R.string.setup_enter_gesture, R.string.setup_enter_gesture_sub, Prefs::enterGesture, Prefs::setEnterGesture))
        addView(toggle(R.string.setup_swipe_guide, R.string.setup_swipe_guide_sub, Prefs::swipeGuide, Prefs::setSwipeGuide))
    }

    /** A setting: its name and what it does, and a square switch; the whole row toggles it. */
    private fun toggle(title: Int, sub: Int, get: (Context) -> Boolean, set: (Context, Boolean) -> Unit) = row().apply {
        val switch = SquareSwitch(context, palette, get(context))
        addView(titled(title, sub), fill())
        addView(switch, LayoutParams(dp(44), dp(24)).apply { leftMargin = dp(14) })
        contentDescription = getString(title)
        setOnClickListener {
            switch.on = !switch.on
            set(context, switch.on)
            showPreview()
        }
    }

    /** What it has learned, as three numbers. */
    private fun learned(): View {
        stats = List(3) { label("–", 22, bold, palette.text).apply { maxLines = 1 } }
        val names = listOf(R.string.setup_stat_words, R.string.setup_stat_taps, R.string.setup_stat_spread)
        return LinearLayout(this).apply {
            for ((i, number) in stats.withIndex()) {
                val box = vertical().apply {
                    background = ColorDrawable(palette.surface)
                    pad(10, 14, 10, 14)
                    addView(number)
                    addView(label(getString(names[i]), 12, regular, palette.dim))
                }
                addView(box, fill(MATCH_PARENT).apply { if (i > 0) leftMargin = dp(10) })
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

    // ------------------------------------------------------- export and import

    private fun backupRows(): View = group().apply {
        addView(row().apply {
            addView(titled(R.string.setup_export, R.string.setup_export_sub), fill())
            setOnClickListener { askToExport() }
        })
        addView(row().apply {
            addView(titled(R.string.setup_import, R.string.setup_import_sub), fill())
            setOnClickListener {
                // Any type: a file that has been sent around may have lost its own.
                pickFile(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT)
            }
        })
    }

    /** Says that the file can be read by anyone, and offers to take the pinned clips (if any) along. */
    private fun askToExport() {
        val clips = CheckBox(this).apply { setText(R.string.setup_export_clips) }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.setup_export)
            .setMessage(R.string.setup_export_confirm)
            .setPositiveButton(R.string.setup_export_action) { _, _ ->
                exportClips = clips.isChecked
                val create = Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                    .putExtra(Intent.EXTRA_TITLE, "keyline-${LocalDate.now()}.txt")
                pickFile(create, EXPORT)
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (ClipHistory.get(this).pinned.isNotEmpty()) {
            dialog.setView(FrameLayout(this).apply {
                pad(18, 8, 18, 0)
                addView(clips)
            })
        }
        dialog.show()
    }

    @Suppress("DEPRECATION") // its replacement needs AndroidX
    private fun pickFile(intent: Intent, request: Int) {
        try {
            startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request)
        } catch (_: ActivityNotFoundException) {
            say(R.string.setup_no_files)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(EXPORT_CLIPS, exportClips)
        outState.putBoolean(PREVIEW_FULL, previewFull)
    }

    @Deprecated("Its replacement needs AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val file = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            EXPORT -> whenLoaded { export(file) }
            IMPORT -> readBackup(file)
        }
    }

    private fun export(file: Uri) {
        val (words, touch) = Engine.get(this).learned() ?: return
        val clips = if (exportClips) ClipHistory.get(this).pinned else emptyList()
        val text = Backup(Prefs.export(this), touch, words, clips).write()
        thread(name = "export") {
            val saved = withFile {
                // "wt": the file may be an older, longer one being replaced.
                val out = contentResolver.openOutputStream(file, "wt") ?: throw IOException("no file")
                out.bufferedWriter().use { it.write(text) }
            }
            runOnUiThread { say(if (saved != null) R.string.setup_exported else R.string.setup_export_failed) }
        }
    }

    /** Reads all of the backup before asking whether to use it. */
    private fun readBackup(file: Uri) {
        thread(name = "import") {
            val backup = withFile {
                contentResolver.openInputStream(file)?.bufferedReader()?.use { reader ->
                    // The heading first, so as not to read through some huge other file.
                    val heading = CharArray(Backup.HEADING.length)
                    var n = 0
                    while (n < heading.size) {
                        val read = reader.read(heading, n, heading.size - n)
                        if (read < 0) break
                        n += read
                    }
                    val start = String(heading, 0, n)
                    if (start == Backup.HEADING) Backup.read(start + reader.readText()) else null
                }
            }
            runOnUiThread {
                when {
                    isFinishing || isDestroyed -> {}
                    backup == null -> say(R.string.setup_import_failed)
                    else -> askToImport(backup)
                }
            }
        }
    }

    private fun askToImport(backup: Backup) {
        AlertDialog.Builder(this)
            .setTitle(R.string.setup_import)
            .setMessage(R.string.setup_import_confirm)
            .setPositiveButton(R.string.setup_import_action) { _, _ -> import(backup) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun import(backup: Backup) {
        Prefs.restore(this, backup.settings)
        ClipHistory.get(this).apply {
            restore(backup.clips)
            save()
        }
        Engine.get(this).replaceLearned(backup.words, backup.touch)
        rebuild()
        whenLoaded { say(R.string.setup_imported) }
    }

    /** What [use] gives, or null if the file can't be read or written: other apps provide them, and fail in their own ways. */
    private fun <T> withFile(use: () -> T): T? = try {
        use()
    } catch (e: IOException) {
        Log.w(TAG, "Could not use the file", e)
        null
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not use the file", e)
        null
    }

    private fun say(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------- how to and about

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
    private fun fill(height: Int = WRAP_CONTENT) = LayoutParams(0, height, 1f)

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

    private companion object {
        const val TAG = "Keyline"
        const val EXPORT = 1
        const val IMPORT = 2
        const val EXPORT_CLIPS = "export_clips"
        const val PREVIEW_FULL = "preview_full"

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
        val VIBRATION_NAMES = mapOf(
            Vibration.OFF to R.string.vibration_off,
            Vibration.PHONE to R.string.vibration_phone,
            Vibration.LIGHT to R.string.vibration_light,
            Vibration.STRONG to R.string.vibration_strong,
        )
    }
}
