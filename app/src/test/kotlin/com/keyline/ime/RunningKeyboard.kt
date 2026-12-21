package com.keyline.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.text.InputType
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import com.keyline.engine.Layout
import java.time.Duration
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The keyboard, running for a test: the real service and view, with a text
 * field of the test's own standing in for an app's, under Robolectric (set
 * up in robolectric.properties).
 *
 * Each test starts from nothing: no saved words, settings or clipboard, and
 * the dictionary loaded again.
 */
internal class RunningKeyboard {
    /**
     * A text field: what the keyboard writes goes into [text], with its cursor.
     * Keys sent to it act as in an app's text box (backspace, enter, the cursor
     * keys); any other key fails the test. Enter's actions (send, search and so
     * on) are kept in [actions], in order.
     */
    class Field(view: View) : BaseInputConnection(view, true) {
        val text = SpannableStringBuilder().also { Selection.setSelection(it, 0) }

        /** The editor actions asked for, such as [EditorInfo.IME_ACTION_SEND]. */
        val actions = mutableListOf<Int>()

        override fun getEditable() = text

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            // A selection made backwards ends before it starts: in order, as a text box takes it.
            val start = minOf(Selection.getSelectionStart(text), Selection.getSelectionEnd(text))
            val end = maxOf(Selection.getSelectionStart(text), Selection.getSelectionEnd(text))
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> when {
                    start != end -> text.delete(start, end)
                    // A whole character, as a text box does: an emoji is two (or more) chars.
                    start > 0 -> text.delete(previous(start), start)
                }
                KeyEvent.KEYCODE_ENTER -> {
                    text.replace(start, end, "\n")
                    Selection.setSelection(text, start + 1)
                }
                KeyEvent.KEYCODE_DPAD_LEFT ->
                    Selection.setSelection(text, if (start != end) start else if (start > 0) previous(start) else 0)
                KeyEvent.KEYCODE_DPAD_RIGHT ->
                    Selection.setSelection(text, if (start != end) end else if (end < text.length) next(end) else end)
                else -> throw AssertionError("A key a text box wouldn't expect: ${KeyEvent.keyCodeToString(event.keyCode)}")
            }
            return true
        }

        override fun performEditorAction(action: Int): Boolean {
            actions += action
            return true
        }

        /** Where each character starts, and the end. */
        private fun boundaries(): List<Int> {
            val characters = android.icu.text.BreakIterator.getCharacterInstance()
            characters.setText(text.toString())
            return generateSequence(characters.first()) { characters.next().takeIf { it != android.icu.text.BreakIterator.DONE } }.toList()
        }

        private fun previous(at: Int) = boundaries().last { it < at }

        private fun next(at: Int) = boundaries().first { it > at }

        override fun toString() = text.toString()
    }

    val app: Context = RuntimeEnvironment.getApplication()
    val clipboard = app.getSystemService(ClipboardManager::class.java)!!
    val service: KeylineService
    val frame: KeyboardFrame
    val view: KeylineView
    val engine: Engine

    init {
        RuntimeEnvironment.setQualifiers("w392dp-h850dp-night-xxhdpi")
        forgetAppState()
        service = Robolectric.buildService(KeylineService::class.java).create().get()
        frame = service.onCreateInputView() as KeyboardFrame
        view = frame.keyboard
        engine = Engine.get(app)
        waitFor { engine.decoder != null }
        shown()
    }

    /** Lets the main thread run (and its clock go on [ms]), as a phone would meanwhile. */
    fun idle(ms: Long = 0) {
        val looper = shadowOf(Looper.getMainLooper())
        if (ms > 0) looper.idleFor(Duration.ofMillis(ms)) else looper.idle()
    }

    /** Waits for work in the background (loading words) until [done]. */
    fun waitFor(done: () -> Boolean) {
        repeat(1200) {
            if (done()) return
            Thread.sleep(25)
            idle()
        }
        error("Timed out")
    }

    /**
     * Robolectric never shows the keyboard's window, and the keyboard rebuilds
     * its bar on its own only while shown: it is, as far as the service knows.
     */
    private fun shown() {
        for (name in listOf("mIsInputViewShown", "mDecorViewVisible", "mWindowVisible")) {
            runCatching { InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.setBoolean(service, true) }
        }
    }

    /**
     * Opens a new field of [type] (and [options], as apps set them) in the
     * layout the keyboard picks for it: the number pad, the full keyboard or
     * the strip. For what a kind of field does; returns the field.
     */
    fun open(type: Int = TEXT, pkg: String = "x", options: Int = 0): Field {
        view.shift = Shift.OFF
        val field = Field(View(app))
        val info = EditorInfo().apply {
            inputType = type
            imeOptions = options
            packageName = pkg
        }
        set(InputMethodService::class.java, "mInputConnection", field)
        set(InputMethodService::class.java, "mInputEditorInfo", info)
        service.onStartInput(info, false)
        service.onStartInputView(info, false)
        shown()
        idle()
        return field
    }

    /**
     * Opens a new field as [open] does, then shows the full keyboard or the
     * strip whatever the keyboard picked: for typing on one or the other.
     */
    fun field(type: Int = TEXT, full: Boolean = true, pkg: String = "x", options: Int = 0): Field {
        val field = open(type, pkg, options)
        view.setBase(if (full) Base.FULL else Base.STRIP)
        idle()
        return field
    }

    /** The layout showing: the number pad, the full keyboard or the strip. */
    fun layout(): Base = KeylineView::class.java.getDeclaredField("base").apply { isAccessible = true }.get(view) as Base

    /** Whether the suggestion bar is there at all (the number pad has none). */
    fun hasBar(): Boolean {
        layOut()
        return !(suggestionsField("area") as android.graphics.RectF).isEmpty
    }

    private fun set(type: Class<*>, name: String, value: Any?) =
        type.getDeclaredField(name).apply { isAccessible = true }.set(service, value)

    /** Types [text] on the full keyboard's keys: letters, space, and anything else as itself. */
    fun keys(text: String) {
        for (c in text) {
            when {
                c in 'a'..'z' || c == 'ñ' -> service.onKeyLetter(c)
                c == ' ' -> service.onSpace()
                else -> service.onText(c.toString())
            }
        }
    }

    /**
     * Types on keys: ^ shift (^^ caps lock), < backspace, _ space, letters on the
     * full keyboard's keys or the strip, as is showing.
     */
    fun type(keys: String) {
        var i = 0
        while (i < keys.length) {
            when (val c = keys[i]) {
                '^' -> {
                    lastShiftTap.setLong(view, -100_000L) // not a double tap by accident
                    service.onShift()
                    if (keys.getOrNull(i + 1) == '^') {
                        service.onShift()
                        i++
                    }
                }
                '<' -> service.onBackspace()
                '_' -> service.onSpace()
                else -> if (view.isFull) service.onKeyLetter(c) else service.onLetterTap(Layout.x(c - 'a'))
            }
            i++
        }
    }

    private val lastShiftTap = KeylineView::class.java.getDeclaredField("lastShiftTap").apply { isAccessible = true }

    /** Taps [word]'s letters on the strip, each [off] keys right of center. */
    fun strip(word: String, off: Float = 0f) {
        for (c in word) service.onLetterTap(Layout.x(c - 'a') + off)
    }

    /** Tells the keyboard where [field]'s cursor is now, as the app would. */
    fun synced(field: Field) {
        val t = field.text
        service.onUpdateSelection(
            -1, -1, Selection.getSelectionStart(t), Selection.getSelectionEnd(t),
            BaseInputConnection.getComposingSpanStart(t), BaseInputConnection.getComposingSpanEnd(t),
        )
    }

    private val suggestions get() = KeylineView::class.java.getDeclaredField("suggestions").apply { isAccessible = true }.get(view)

    private fun suggestionsField(name: String) = suggestions.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(suggestions)

    /** What the suggestion bar shows. */
    fun bar(): List<String> = (suggestionsField("items") as Array<*>).map { it.toString() }

    /** The bar's boxed choice (what space would take), or -1. */
    fun boxed(): Int = suggestionsField("highlighted") as Int

    /** The bar's icon (UNDO, CLIPBOARD and so on), or null. */
    fun barIcon(): String? = suggestionsField("icon")?.toString()

    /** Rebuilds the bar, as the keyboard does when shown again. */
    fun refresh() {
        KeylineService::class.java.getDeclaredMethod("refresh").apply { isAccessible = true }.invoke(service)
    }

    /** Copies [text] in another app; [sensitive] as a password manager marks its copies. */
    fun copy(text: String, sensitive: Boolean = false) {
        val clip = ClipData.newPlainText("", text)
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription_EXTRA_IS_SENSITIVE, true) }
        clipboard.setPrimaryClip(clip)
        idle()
    }

    /** Copies a picture in another app. */
    fun copyPicture() {
        clipboard.setPrimaryClip(ClipData.newRawUri("", android.net.Uri.parse("content://x/picture.png")))
        idle()
    }

    /** Clears the clipboard, as a password manager does. */
    fun clearClipboard() {
        clipboard.clearPrimaryClip()
        idle()
    }

    /** The clipboard history as kept, expired or not (the test's clock isn't the app's). */
    @Suppress("UNCHECKED_CAST")
    fun clips(): List<ClipHistory.Item> =
        ClipHistory::class.java.getDeclaredField("items").apply { isAccessible = true }.get(ClipHistory.get(app)) as List<ClipHistory.Item>

    /** A touch on the keyboard view at [x], [y]. */
    fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    /** Lays the keyboard out [width] pixels wide, for touches. */
    fun layOut(width: Int = 1176) {
        frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)
    }

    /** Starts over on learning: nothing learned, taps as if new, autocorrect on. */
    fun forgetLearning() {
        Prefs.setAutocorrect(app, true)
        engine.decoder!!.languageModel.clearUserData()
        engine.decoder!!.touchModel.reset()
    }

    companion object {
        /**
         * Forgets the app's one engine, clipboard history, shortcuts and emoji
         * tones: they belong to an earlier test's app, and its files.
         */
        fun forgetAppState() {
            for (type in listOf(Engine::class.java, ClipHistory::class.java, Shortcuts::class.java, EmojiTones::class.java)) {
                type.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
            }
        }

        /** A field asking for nothing to be remembered, as an incognito tab's does. */
        const val INCOGNITO = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

        const val TEXT = InputType.TYPE_CLASS_TEXT
        const val SENTENCES = TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        const val PASSWORD = TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        const val PIN = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        private const val ClipDescription_EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
