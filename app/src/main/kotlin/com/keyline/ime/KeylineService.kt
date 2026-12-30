package com.keyline.ime

import android.annotation.TargetApi
import android.content.ClipboardManager
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import com.keyline.R
import com.keyline.engine.Decoder
import com.keyline.engine.LanguageModel
import com.keyline.ime.Suggestion.Kind
import kotlin.concurrent.thread

/**
 * The keyboard. It collects strip taps for the current word, asks the decoder
 * what they mean after every tap, shows the best guess inline as composing
 * text, and commits it on space. Committed words feed back into the language
 * and touch models.
 */
class KeylineService :
    InputMethodService(),
    KeylineView.Listener,
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var engine: Engine
    private lateinit var prefs: SharedPreferences
    private var view: KeylineView? = null

    /** The field being typed in. */
    private var field = Field(EditorInfo())

    /** Space may swap a full-keyboard word that isn't one for the likeliest word it was meant as. */
    private var autocorrect = false

    // ---- the word being typed

    /** Empty between words. Replaced, not cleared, so that what was typed can be kept to carry on with. */
    private var typing = TypedWord()

    // ---- shift

    private var shift = Shift.OFF

    /** Shift was turned on by the user, not by auto-capitals at a sentence start. */
    private var shiftByUser = false

    /** The selection in the field, as the app last told it: start and end, or -1 if not known. */
    private var selStart = -1
    private var selEnd = -1

    // ---- the suggestion bar

    private var bar = Suggestions()

    /** A word the bar is asking whether to forget, after a long press on it. */
    private var pendingForget: String? = null

    // ---- what was just done

    /** A word just committed with a space, so backspace can reopen it. */
    private class Commit(
        /** The text put in, space and all. */
        val text: String,
        val word: String,
        val typing: TypedWord,
        val learned: Boolean,
        /** It was an autocorrection of what was typed. */
        val corrected: Boolean,
        /** What was before the cursor instead, for a shortcut that isn't a word. */
        val replaced: String? = null,
        /**
         * Its accents may be put right by what comes next: it was what space took, not
         * picked from the bar, and typed without accents.
         */
        val fixable: Boolean = false,
    )

    private var lastCommit: Commit? = null

    /** The word before the one being typed, if its accents may still be put right when this one is done. */
    private var accentsOpen: Commit? = null

    /** A word not finished yet, as shown in the field. */
    private class Unfinished(val text: String, val typing: TypedWord)

    /** Just deleted by swiping, and nothing done since: the bar offers to put it back. */
    private var deleted: Deleted<Unfinished>? = null

    /** A double space just turned "word " into "word. ". */
    private var periodJustAdded = false
    private var lastSpaceTime = 0L
    private var lastOwnEdit = 0L

    /** Taps of recently written words, by lower-case word, least recently used first. */
    private val tapHistory = object : LinkedHashMap<String, List<Decoder.Tap>>(TAP_HISTORY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Decoder.Tap>>) =
            size > TAP_HISTORY
    }

    private lateinit var shortcuts: Shortcuts

    // ---- the password manager's entries

    private val logins = Logins(this, ::showLogins)

    /** The view, and the entries over it. */
    private var frame: KeyboardFrame? = null

    /** The field has been typed in: entries make way for suggestions until it is empty again. */
    private var typedHere = false

    // ---- the clipboard

    /** What was copied, kept for an hour (pinned, longer). */
    private lateinit var clipHistory: ClipHistory
    private var clipboard: ClipboardManager? = null

    /** The copy just made, offered to paste. */
    private class Copy(val text: String, val sensitive: Boolean, val at: Long)

    private var newCopy: Copy? = null

    private val handler = Handler(Looper.getMainLooper())

    /** The letters of the language typed, and where they are on the strip. */
    private val layout get() = engine.language.layout
    /** The copy's minute is up: no longer offered, nor kept. */
    private val clipExpiry = Runnable { dropCopy() }

    /** Takes copies out of the history, and its file, as their hour runs out. */
    private val clipCleanup = Runnable {
        clipHistory.items(System.currentTimeMillis())
        view?.invalidate() // the symbols bar shows the latest copy
        refreshIfIdle() // and the suggestion bar may offer it
        scheduleClipCleanup()
    }
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { onClipChanged() }

    /** The keyboard in the theme now chosen, and the navigation bar with it. */
    private val recolorView = Runnable { view?.let { v -> v.recolor { styleNavigationBar(v) } } }

    /** The view again, in a new size; if it is showing, set up for the field as before. */
    private fun remakeView() {
        if (!typing.isEmpty) currentInputConnection?.finishComposingText()
        resetWord()
        val old = view
        setInputView(onCreateInputView())
        currentInputEditorInfo?.takeIf { isInputViewShown }?.let { onStartInputView(it, true) }
        if (old != null) view?.replace(old)
    }

    // ------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        engine = Engine.get(this)
        prefs = Prefs.prefs(this)
        prefs.registerOnSharedPreferenceChangeListener(this)
        clipHistory = ClipHistory.get(this)
        scheduleClipCleanup()
        shortcuts = Shortcuts.get(this)
        clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.addPrimaryClipChangedListener(clipListener)
        // Ready before the first emoji suggestion, off the main thread.
        thread(name = "emoji-tones") { EmojiTones.get(this) }
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
        val view = view ?: return
        when (key) {
            Prefs.COMPACT -> view.compact = Prefs.compact(this)
            Prefs.ENTER_GESTURE -> view.enterGesture = Prefs.enterGesture(this)
            Prefs.SWIPE_GUIDE -> view.swipeGuide = Prefs.swipeGuide(this)
            Prefs.NUMBER_ROW -> view.numberRow = Prefs.numberRow(this)
            Prefs.CLEAN_LINKS -> {
                view.cleanLinks = Prefs.cleanLinks(this)
                if (isInputViewShown) refresh()
            }
            Prefs.HIDE_COMMA -> view.hideComma = Prefs.hideComma(this)
            Prefs.RECENT_EMOJI -> view.reloadRecentEmoji()
            // Once, if both change together (an import).
            Prefs.THEME, Prefs.ACCENT -> {
                handler.removeCallbacks(recolorView)
                handler.post(recolorView)
            }
            Prefs.HEIGHT -> remakeView()
            Prefs.LANGUAGE -> {
                view.language = Prefs.language(this)
                // After the engine has heard of it too, and loaded the language's words.
                handler.post { engine.whenReady { if (isInputViewShown) refresh() } }
            }
        }
    }

    override fun onCreateInputView(): View {
        val v = KeylineView(this)
        view = v
        v.listener = this
        v.compact = Prefs.compact(this)
        v.enterGesture = Prefs.enterGesture(this)
        v.swipeGuide = Prefs.swipeGuide(this)
        v.numberRow = Prefs.numberRow(this)
        v.hideComma = Prefs.hideComma(this)
        v.cleanLinks = Prefs.cleanLinks(this)
        v.language = Prefs.language(this)
        v.clipHistory = clipHistory
        styleNavigationBar(v)
        return KeyboardFrame(v).also {
            frame = it
            showLogins()
        }
    }

    /** The navigation bar in the keyboard's color, with icons that show on it. */
    @Suppress("DEPRECATION")
    private fun styleNavigationBar(v: KeylineView) {
        val w = window?.window ?: return
        // From Android 15 the keyboard draws under the navigation bar itself (and pads for
        // it); before that the bar is separate, so color it to match.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) w.navigationBarColor = v.backgroundColor()
        w.setDarkBarIcons(!v.isDark, status = false)
    }

    /**
     * The view has a see-through band on top (for the magnifier's second row). The
     * app is laid out as if the keyboard began below it, and touches there go to
     * the app.
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val view = view ?: return
        if (!isInputViewShown || view.height == 0) return
        val (_, y) = IntArray(2).also(view::getLocationInWindow)
        val top = y + view.insetTop()
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(0, top, view.width, y + view.height)
    }

    /** The phone's back, in emoji search: out of the search, not the keyboard. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val goesBack = keyCode == KeyEvent.KEYCODE_BACK && isInputViewShown && view?.canGoBack() == true
        return goesBack || super.onKeyDown(keyCode, event) // acted on when let go
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        val wentBack = keyCode == KeyEvent.KEYCODE_BACK && isInputViewShown && view?.back() == true
        return wentBack || super.onKeyUp(keyCode, event)
    }

    /** Never the full-screen landscape editor: the keyboard is small enough not to need it. */
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        // Entries may come before the keyboard shows, but never before this.
        if (restarting) return
        typedHere = false
        logins.clear()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        logins.clear()
    }

    /** Android asks how the password manager's entries should look; null where there is no bar for them. */
    @TargetApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        val onNumberPad = currentInputEditorInfo?.let { Field(it).base } == Base.NUMBER
        return if (onNumberPad) null else Logins.request(this)
    }

    /** The password manager's entries for the field, or none if they no longer apply. */
    @TargetApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        logins.receive(response.inlineSuggestions)
        return true
    }

    /** Shows the password manager's entries, if there are any, over the suggestions until something is typed. */
    private fun showLogins() {
        val frame = frame ?: return
        if (logins.entries.isNotEmpty() && typedHere && isFieldEmpty()) typedHere = false
        // Text just deleted can be put back, even if that was all of it.
        val entries = if (typedHere || deleted != null) emptyList() else logins.entries
        frame.show(entries, offeredCopy()?.text)
    }

    private fun isFieldEmpty(): Boolean {
        val ic = currentInputConnection ?: return false
        return ic.getTextBeforeCursor(1, 0)?.isEmpty() == true && ic.getTextAfterCursor(1, 0)?.isEmpty() == true
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        resetWord()
        forgetLastEdit()
        deleted = null
        field = Field(info)
        selStart = info.initialSelStart
        selEnd = info.initialSelEnd
        autocorrect = Prefs.autocorrect(this) && field.suitsAutocorrect
        view?.let {
            it.setBase(field.base)
            it.setFieldKeys(field.altKey, field.numberKey)
            it.enterLabel = field.enterLabel
            it.incognito = field.incognito
        }
        shift = Shift.OFF
        autoCapitalize()
        engine.whenReady(::refresh)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (!typing.isEmpty) currentInputConnection?.finishComposingText()
        resetWord()
        deleted = null
        engine.save()
        scheduleClipCleanup() // a pin taken off in the clipboard panel starts its hour's end
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        clipboard?.removePrimaryClipChangedListener(clipListener)
        handler.removeCallbacksAndMessages(null)
        engine.save()
        super.onDestroy()
    }

    // ------------------------------------------------------------ the cursor

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selStart = newSelStart
        selEnd = newSelEnd
        // The cursor left the word being typed (the user tapped elsewhere): keep the text as it is.
        // Updates without a composing span are stale ones from before the current word's
        // composing text was set (for example, from reopening a word), so they are ignored.
        if (!typing.isEmpty && candidatesEnd >= 0 &&
            (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)
        ) {
            currentInputConnection?.finishComposingText()
            resetWord()
            forgetLastEdit()
            refresh()
        }
        // It moved away from where words were deleted: they no longer go there.
        if (deleted != null && (newSelStart != newSelEnd || !atDeleted())) {
            deleted = null
            refresh()
        }
        if (!typing.isEmpty || newSelStart != newSelEnd || candidatesStart >= 0) return
        // Nothing being typed and the cursor moved (a deletion the app has now
        // caught up with, or a tap elsewhere): a capital if the app wants one there,
        // unless the user set shift themselves.
        if (newSelStart != oldSelStart && !shiftByUser) autoCapitalize()
        // The user put the cursor at the end of a word: pick that word up again.
        if (SystemClock.uptimeMillis() - lastOwnEdit > OWN_EDIT_MS) resumeWordAtCursor(newSelStart)
    }

    /**
     * Reopens the word just before the cursor: its taps come back (the real ones
     * if it was written lately, else ones rebuilt from its letters), the bar shows
     * other readings, and typing carries on from it. The word itself stays as
     * written and is what space keeps.
     */
    private fun resumeWordAtCursor(cursor: Int) {
        val ic = currentInputConnection ?: return
        if (engine.decoder == null || !field.learning) return
        val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: return
        val after = ic.getTextAfterCursor(1, 0)
        if (!after.isNullOrEmpty() && isWordChar(after[0])) return // mid-word
        val word = before.takeLastWhile(::isWordChar).trimStart('\'')
        val key = LanguageModel.keyOf(word, layout) ?: return
        if (key.size > Decoder.MAX_TAPS || cursor < word.length) return

        val old = tapHistory[word.lowercase()]
        typing = TypedWord(
            prev = previousWordIn(before.dropLast(word.length)),
            shift = when {
                word.length > 1 && word == word.uppercase() -> Shift.LOCK
                word[0].isUpperCase() -> Shift.ONCE
                else -> Shift.OFF
            },
        ).apply {
            rebuilt = old == null || old.size != key.size
            taps += if (old != null && !rebuilt) old else key.map { Decoder.Tap.at(layout.x(it.toInt())) }
            word.filter { LanguageModel.letterOf(it, layout) >= 0 }.mapTo(capitals) { it.isUpperCase() }
            apostrophes += apostrophesOf(word)
            // Lower case if that loses nothing; "GitHub" stays as it is.
            resumed = if (shift == Shift.ONCE && !hasInnerCapitals(capitals)) word.lowercase() else word
        }
        if (shift != Shift.LOCK) setShift(Shift.OFF)
        forgetLastEdit()
        ic.setComposingRegion(cursor - word.length, cursor)
        refresh()
    }

    /**
     * The cursor one character left or right, from space held and slid. A word
     * being typed is kept as typed first.
     */
    override fun onCursor(dir: Int) {
        val ic = currentInputConnection ?: return
        noteOwnEdit() // not picking up words the cursor passes on its way
        if (!typing.isEmpty) {
            ic.finishComposingText()
            resetWord()
            forgetLastEdit()
            refresh()
        }
        sendDownUpKeyEvents(if (dir < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    /** The cursor where the finger let go: the word there, picked up to fix. */
    override fun onCursorDone() {
        val ic = currentInputConnection ?: return
        if (!typing.isEmpty) return
        val text = ic.getExtractedText(ExtractedTextRequest(), 0)
        if (text != null && text.selectionStart == text.selectionEnd && text.selectionStart >= 0) {
            resumeWordAtCursor(text.startOffset + text.selectionStart)
        }
        if (typing.isEmpty) {
            autoCapitalize()
            refresh()
        }
    }

    // --------------------------------------------------------- the clipboard

    /**
     * Something copied (the keyboard, as the default one, hears of every copy).
     * It is offered in the suggestion bar for a minute, and kept in the history
     * for an hour, unless marked sensitive (a password manager's) or copied
     * while typing in a password field or incognito. A copy is no longer offered
     * once something else is on the clipboard, or nothing (a password manager
     * clearing it).
     */
    private fun onClipChanged() {
        var unreadable = false
        val clip = try {
            clipboard?.primaryClip
        } catch (_: RuntimeException) {
            unreadable = true // not ours to read just now
            null
        }
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        // Cleared, or pictures and the like: nothing to offer, and the last copy no longer.
        if (text.isNullOrBlank()) {
            // What was copied is no longer on the clipboard: not brought back from the history either
            // (unless the clipboard just couldn't be read). If the last copy wasn't kept (a password
            // manager's), the history's newest was never on the clipboard just now: it stays.
            if (!unreadable && lastCopyKept) clipHistory.latest(System.currentTimeMillis())?.let { hideClip(it.text) }
            if (!unreadable) lastCopyKept = false
            return dropCopy()
        }
        val sensitive = clip.description?.extras?.getBoolean(EXTRA_IS_SENSITIVE, false) == true
        lastCopyKept = !sensitive && !field.incognito
        if (lastCopyKept) {
            clipHistory.add(text, System.currentTimeMillis())
            clipHistory.save()
            scheduleClipCleanup()
        }
        deleted = null // the copy is newer
        newCopy = Copy(text, sensitive, SystemClock.elapsedRealtime())
        handler.removeCallbacks(clipExpiry)
        handler.postDelayed(clipExpiry, CLIP_CHIP_MS)
        view?.let {
            it.invalidate() // the symbols bar shows the latest copy
            if (isInputViewShown && typing.isEmpty) refresh()
        }
    }

    /** Whether the last copy went into the history: then it is the history's newest. */
    private var lastCopyKept = true

    /** Keeps [text] from filling the suggestion bar, even after a restart, if it is in the history. */
    private fun hideClip(text: String) {
        if (clipHistory.hide(text)) clipHistory.save()
    }

    /** Stops offering the copy just made, and lets go of it. */
    private fun dropCopy() {
        handler.removeCallbacks(clipExpiry)
        newCopy = null
        refreshIfIdle()
    }

    /** Rebuilds the suggestion bar if it shows what isn't being typed, which may be a copy. */
    private fun refreshIfIdle() {
        if (view != null && isInputViewShown && typing.isEmpty) refresh()
    }

    /** Runs [clipCleanup] when the next copy expires, if one will. */
    private fun scheduleClipCleanup() {
        handler.removeCallbacks(clipCleanup)
        val at = clipHistory.nextExpiry() ?: return
        handler.postDelayed(clipCleanup, (at - System.currentTimeMillis()).coerceAtLeast(0) + CLEANUP_SLACK_MS)
    }

    /** The copy just made, if the bar should offer it: when not typing a word, for a minute. */
    private fun offeredCopy(): Copy? = newCopy?.takeIf {
        typing.isEmpty && !periodJustAdded && lastCommit == null &&
            SystemClock.elapsedRealtime() - it.at < CLIP_CHIP_MS
    }

    /**
     * A copy from the last hour to fill an otherwise empty bar: the history's
     * newest, unless just pasted or taken off the clipboard. Null if none.
     */
    private fun recentClip(): String? {
        val now = System.currentTimeMillis()
        return clipHistory.latest(now)
            ?.takeIf { now - it.time <= ClipHistory.LIFETIME_MS && !it.hidden } // a pin can be older
            ?.text
    }

    /** [text] as it is pasted: without the tracking in its links, if the user wants that. */
    private fun asPasted(text: String) = if (Prefs.cleanLinks(this)) Links.clean(text) else text

    /** Pastes [text]: a word being typed is kept as it stands first. */
    override fun onPaste(text: String) {
        val ic = currentInputConnection ?: return
        noteOwnEdit()
        if (!typing.isEmpty) {
            ic.finishComposingText()
            resetWord()
        }
        ic.commitText(asPasted(text), 1)
        newCopy = null // pasted: no longer offered
        hideClip(text)
        forgetLastEdit()
        autoCapitalize()
        refresh()
    }

    // ---------------------------------------------------------------- typing

    override fun onLetterTap(x: Float) {
        noteOwnEdit()
        addTap(Decoder.Tap.at(x))
    }

    override fun onExactLetter(letter: Char) {
        noteOwnEdit()
        val tap = Decoder.Tap.exactly(letter, layout) ?: return
        // After taps have a suggestion, a picked letter joins that word while the
        // taps keep suggesting alternatives. A picked letter spelling a new word
        // from nothing stays part of the taps, as an exact letter.
        if (!typing.isEmpty && typing.taps.any { !it.isExact }) {
            if (typing.manual.isEmpty()) typing.manualBase = typing.resumed ?: bar.typed ?: bar.best
            typing.manual += letter
            refresh()
            return
        }
        addTap(tap)
    }

    private fun addTap(tap: Decoder.Tap) {
        newCopy = null // typing: the copy is no longer offered
        if (typing.taps.size >= Decoder.MAX_TAPS) return
        if (typing.isEmpty) {
            typing = TypedWord(previousWord(), shift).apply {
                shiftBefore = ShiftState(this@KeylineService.shift, shiftByUser)
                capitalizedByUser = shift == Shift.ONCE && shiftByUser && !capsModeHere()
                asking = currentInputConnection?.getTextBeforeCursor(1, 0)?.toString() == "¿"
            }
            accentsOpen = lastCommit?.takeIf { it.fixable }
        } else {
            typing.manual = "" // a new tap decodes the taps afresh
            typing.manualBase = null
        }
        typing.capitals += shift != Shift.OFF && (typing.isEmpty || tap.near)
        typing.taps += tap
        if (typing.isOnKeys) typing.shift = caseOf(typing.capitals, shift == Shift.LOCK) else typing.apostrophes.clear()
        if (shift == Shift.ONCE) setShift(Shift.OFF) // for one letter
        typing.resumed = null
        forgetLastEdit()
        refresh()
    }

    /**
     * A letter from the full keyboard. It joins the word being typed, as a letter
     * picked exactly, so the bar can offer completions and fixes; space keeps what
     * was typed. It is typed as is in password fields, after other letters or
     * digits that aren't part of a word in progress ("abc1d"), and if its case is
     * at odds with a word not typed on these keys, whose letters share one.
     */
    override fun onKeyLetter(letter: Char) {
        noteOwnEdit()
        // An accented letter is typed as if picked by holding its plain key.
        val tap = Decoder.Tap.key(letter, layout) ?: return
        typeOnKeys(tap, letter)
    }

    private fun typeOnKeys(tap: Decoder.Tap, letter: Char) {
        val capital = shift != Shift.OFF
        resumeOnKeys()
        val fits = typing.isEmpty || typing.isOnKeys || capital == (typing.shift == Shift.LOCK)
        val full = typing.taps.size >= Decoder.MAX_TAPS // too long to decode: the rest as is
        if (!field.isPassword && fits && !full && (!typing.isEmpty || !wordCharBeforeCursor())) {
            addTap(tap)
            return
        }
        forgetLastEdit()
        commitLiteral(if (capital) letter.uppercase() else letter.toString())
    }

    /**
     * Takes the letters of the word reopened, if one is, as typed on these keys, so
     * that a letter more only adds to it: its own taps may be read as another word.
     */
    private fun resumeOnKeys() {
        val word = typing.resumed ?: return
        typing.taps.clear()
        word.mapNotNullTo(typing.taps) { Decoder.Tap.key(it, layout) }
        typing.rebuilt = true
    }

    /**
     * An apostrophe in a word typed on the full keyboard, which carries on: "don't".
     * False if there is no such word.
     */
    private fun addApostrophe(): Boolean {
        if (typing.isEmpty || view?.isFull != true) return false
        resumeOnKeys()
        if (!typing.isOnKeys) return false
        typing.apostrophes += typing.taps.size
        typing.resumed = null
        forgetLastEdit()
        refresh()
        return true
    }

    /** Whether a letter, digit or apostrophe is just before the cursor. */
    private fun wordCharBeforeCursor(): Boolean {
        val before = currentInputConnection?.getTextBeforeCursor(1, 0)
        return !before.isNullOrEmpty() && (before[0].isLetterOrDigit() || before[0] == '\'')
    }

    override fun onSpace() {
        noteOwnEdit()
        val ic = currentInputConnection ?: return
        if (!typing.isEmpty) {
            val best = bar.best
            if (best != null) commitWord(best, addSpace = true) else commitLiteral(" ")
            return
        }
        // Double space ends a sentence, whether the first space was typed or came with a word.
        val now = System.currentTimeMillis()
        val before = ic.getTextBeforeCursor(2, 0)
        val afterWord = before?.length == 2 && before[1] == ' ' &&
            (before[0].isLetterOrDigit() || before[0] == '\'')
        periodJustAdded = afterWord && now - lastSpaceTime < DOUBLE_SPACE_MS
        if (periodJustAdded) {
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            fixAccents(lastCommit, ". ", next = null, mark = ".")
            lastSpaceTime = 0
        } else {
            ic.commitText(" ", 1)
            lastSpaceTime = now
        }
        lastCommit = null
        autoCapitalize()
        refresh()
    }

    override fun onSpaceLongPress() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }

    override fun onText(text: String) {
        noteOwnEdit()
        val ic = currentInputConnection ?: return
        if (text == "'" && addApostrophe()) return
        // An accented letter, from holding a key: in the word like any other.
        val accented = text.singleOrNull()?.takeIf { view?.isFull == true }?.let { Decoder.Tap.key(it, layout) }
        if (accented?.accent != null) {
            typeOnKeys(accented, text[0])
            return
        }
        // In addresses, a mark never brings a space ("www.example.com", "a@b.org").
        val endsWord = !field.exact && text.length == 1 && text in SENTENCE_PUNCTUATION
        // Mid-word, sentence punctuation ends the word ("word, "); other marks join it ("well-").
        // A letter not on the keys carries on the word as typed: it is kept, not
        // accepted and learned as a word of its own.
        val letter = text.codePointCount(0, text.length) == 1 && Character.isLetter(text.codePointAt(0))
        val best = bar.best
        // So does a mark that may be part of a shortcut ("w/o").
        val joins = letter || (!typing.isEmpty && shortcuts.mayBecome(beforeCursor() + text))
        if (!typing.isEmpty && best != null && !joins) commitWord(best, addSpace = endsWord)
        // "word ." becomes "word. ": punctuation goes before the space we added.
        if (endsWord && lastCommit != null && ic.getTextBeforeCursor(1, 0)?.toString() == " ") {
            ic.deleteSurroundingText(1, 0)
            ic.commitText("$text ", 1)
            fixAccents(lastCommit, "$text ", next = null, mark = text)
            forgetLastEdit()
            autoCapitalize()
            refresh()
            return
        }
        forgetLastEdit()
        commitLiteral(text)
    }

    override fun onEmoji(emoji: String) {
        noteOwnEdit()
        if (currentInputConnection == null) return
        // A word in progress is finished with a space first: "word 😀".
        finishWord()
        forgetLastEdit()
        commitLiteral(emoji)
    }

    override fun onEnter() {
        noteOwnEdit()
        val ic = currentInputConnection ?: return
        if (!typing.isEmpty) {
            val best = bar.best
            if (best != null) {
                // Enter ends what was written, as a period would.
                commitWord(endingWith(best), addSpace = false)
            } else {
                ic.finishComposingText()
                resetWord()
                refresh()
            }
        }
        forgetLastEdit()
        val action = currentInputEditorInfo?.let { Field(it).enterAction }
        if (action == null) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) else ic.performEditorAction(action)
        autoCapitalize()
        refresh()
    }

    // ------------------------------------------------------------- deleting

    override fun onBackspace() {
        noteOwnEdit()
        val ic = currentInputConnection ?: return
        if (!typing.isEmpty) {
            if (typing.manual.isNotEmpty()) {
                typing.manual = typing.manual.dropLast(1)
                if (typing.manual.isEmpty()) typing.manualBase = null
                if (typing.resumed != null) ic.setComposingText(applyCase(typing.resumed!!, typing.shift), 1)
                refresh()
                return
            }
            if (typing.apostrophes.lastOrNull() == typing.taps.size) {
                typing.apostrophes.removeAt(typing.apostrophes.lastIndex)
            } else {
                typing.taps.removeAt(typing.taps.lastIndex)
                typing.capitals.removeAt(typing.capitals.lastIndex)
                if (typing.resumed == null && typing.isOnKeys) typing.shift = caseOf(typing.capitals, shift == Shift.LOCK)
            }
            // A reopened word loses its last letter, as written, not re-read from its taps.
            val left = typing.resumed?.dropLast(1)
            if (typing.isEmpty || left?.isEmpty() == true) {
                ic.commitText("", 1) // clears the composing text
                restoreShiftBeforeWord()
            } else if (left != null) {
                typing.resumed = left
                ic.setComposingText(applyCase(left, typing.shift), 1)
            }
            refresh()
            return
        }
        periodJustAdded = false
        if (reopenLastCommit(ic)) return
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        autoCapitalize()
        refresh()
    }

    /**
     * Right after a word is committed with space, backspace takes it back and
     * restores its taps, so the user can pick another reading of them.
     */
    private fun reopenLastCommit(ic: InputConnection): Boolean {
        val commit = lastCommit ?: return false
        lastCommit = null
        if (ic.getTextBeforeCursor(commit.text.length, 0)?.toString() != commit.text) return false
        ic.deleteSurroundingText(commit.text.length, 0)
        if (commit.learned) {
            engine.decoder?.let { unlearnWords(it.languageModel, commit.word, commit.typing.prev) }
            engine.noteChange() // taken back: saved like learning, or a save before would keep it
        }
        commit.replaced?.let { ic.commitText(it, 1) }
        typing = TypedWord(commit.typing.prev, commit.typing.shift).apply {
            taps += commit.typing.taps
            capitals += commit.typing.capitals
            apostrophes += commit.typing.apostrophes
            manual = commit.typing.manual
            manualBase = commit.typing.manualBase
            // An autocorrection taken back: what was typed, as typed, the correction offered second.
            keepTyped = commit.corrected
        }
        refresh()
        return true
    }

    override fun onDeleteWord() {
        val earlier = deleted
        noteOwnEdit()
        val ic = currentInputConnection ?: return
        forgetLastEdit()
        val before = ic.getTextBeforeCursor(Deleted.REACH, 0)?.toString()
        if (!typing.isEmpty) {
            val text = textShown()
            if (before?.endsWith(text) == true) {
                deleted = Deleted.from(before, before.dropLast(text.length), Unfinished(text, typing))
            }
            ic.commitText("", 1)
            resetWord()
            refresh()
            return
        }
        if (before.isNullOrEmpty()) {
            deleted = earlier // held on past the start
            return
        }
        val kept = withoutLastWord(before)
        // Not over a selection, which putting the text back would replace.
        if (ic.getSelectedText(0).isNullOrEmpty()) {
            val now = Deleted.from<Unfinished>(before, kept)
            deleted = if (earlier?.isAt(before) == true) earlier.after(now) else now.takeIf { it.text.isNotBlank() }
        }
        ic.deleteSurroundingText(before.length - kept.length, 0)
        autoCapitalize()
        refresh()
    }

    /** Whether the cursor is still where words were just deleted. */
    private fun atDeleted(): Boolean {
        val before = currentInputConnection?.getTextBeforeCursor(Deleted.REACH, 0) ?: return false
        return deleted?.isAt(before.toString()) == true
    }

    /** Puts back what was deleted; a word that was being typed is again. */
    private fun putBack(text: Deleted<Unfinished>) {
        val ic = currentInputConnection ?: return
        val word = text.word
        val finished = text.text.dropLast(word?.text?.length ?: 0)
        if (finished.isNotEmpty()) ic.commitText(finished, 1)
        if (word == null) {
            autoCapitalize()
            refresh()
            return
        }
        ic.setComposingText(word.text, 1)
        typing = word.typing
        if (shift != Shift.LOCK) setShift(Shift.OFF)
        refresh()
    }

    // ---------------------------------------------------------------- shift

    override fun onShift() {
        if (typing.isEmpty && changeCaseOfSelection()) return
        val double = view?.isDoubleShiftTap() == true
        // Mid-word on the strip, shift cycles the case of that word: as typed, Capitalized,
        // UPPER. On the full keyboard it is for the next letter, as at any other time.
        if (!typing.isEmpty && view?.isFull != true) {
            typing.shift = typing.shift.next()
            for (i in typing.capitals.indices) {
                typing.capitals[i] = typing.shift == Shift.LOCK || (typing.shift == Shift.ONCE && i == 0)
            }
            typing.capitalizedByUser = typing.shift == Shift.ONCE && typing.prev != null
            refresh()
            return
        }
        setShift(
            when {
                shift == Shift.OFF -> Shift.ONCE
                shift == Shift.ONCE && double -> Shift.LOCK
                else -> Shift.OFF
            },
        )
        shiftByUser = true
    }

    /**
     * With text selected, the next case for it: lower case, Capitalized words,
     * UPPER, and round again; it stays selected. False if nothing is selected.
     */
    private fun changeCaseOfSelection(): Boolean {
        val ic = currentInputConnection ?: return false
        if (selStart < 0 || selEnd <= selStart) return false
        val selected = ic.getSelectedText(0)?.toString()
        if (selected.isNullOrEmpty() || selected.length != selEnd - selStart) return false
        val changed = nextCase(selected)
        if (changed != selected) {
            val start = selStart
            ic.beginBatchEdit()
            ic.commitText(changed, 1)
            ic.setSelection(start, start + changed.length)
            ic.endBatchEdit()
        }
        return true
    }

    /**
     * The word is gone: shift as it was before its first letter (a capital at a
     * sentence start, say), not asked of the app, which may not have caught up
     * with the deletion yet.
     */
    private fun restoreShiftBeforeWord() {
        val before = typing.shiftBefore
        resetWord()
        if (before == null) {
            autoCapitalize()
        } else {
            shiftByUser = before.byUser
            setShift(before.shift)
        }
    }

    private fun autoCapitalize() {
        if (shift == Shift.LOCK) return
        shiftByUser = false
        setShift(if (capsModeHere()) Shift.ONCE else Shift.OFF)
    }

    /** Whether the app wants a capital at the cursor (a sentence start, say). */
    private fun capsModeHere(): Boolean {
        val ic = currentInputConnection ?: return false
        val type = currentInputEditorInfo?.inputType ?: return false
        if (type == InputType.TYPE_NULL) return false
        // "¿" and "¡" open a sentence, but apps don't know them: a capital after them if before them.
        val before = ic.getTextBeforeCursor(CONTEXT_LENGTH, 0)
        if (!before.isNullOrEmpty() && before.last() in OPENING_MARKS) {
            val start = before.trimEnd { it in OPENING_MARKS }
            return TextUtils.getCapsMode(start, start.length, type) != 0
        }
        return ic.getCursorCapsMode(type) != 0
    }

    private fun setShift(state: Shift) {
        shift = state
        view?.shift = state
    }

    // ------------------------------------------------------- the suggestions

    override fun onSuggestion(slot: Int) {
        val undo = deleted?.takeIf { slot == 0 && pendingForget == null }
        val inPlace = undo != null && atDeleted()
        noteOwnEdit()
        if (undo != null) {
            if (inPlace) putBack(undo) else refresh() // the app has changed the text since
            return
        }
        pendingForget?.let { word ->
            // The bar is asking "Forget "word"?": slot 0 forgets, anything else keeps it.
            pendingForget = null
            if (slot == 0 && engine.decoder?.languageModel?.forget(word) == true) engine.noteChange()
            refresh()
            return
        }
        val picked = bar.items.getOrNull(slot) ?: return
        when (picked.kind) {
            Kind.WORD -> commitWord(picked.text, addSpace = !field.exact, picked = true) // no space after part of an address
            Kind.EMOJI -> {
                // The word as it stands, a space, then the emoji: "pizza 🍕".
                finishWord()
                forgetLastEdit()
                commitLiteral(picked.text + " ")
            }
            Kind.NEXT -> commitPrediction(picked.text)
            Kind.MARK -> pickPunctuation(picked.text)
            Kind.SHORTCUT -> expand(picked)
            Kind.COPY -> onPaste(picked.full)
            Kind.UNDO -> {} // done above
        }
    }

    private fun pickPunctuation(mark: String) {
        val ic = currentInputConnection ?: return
        if (periodJustAdded) {
            // Swap the period the double space typed for the mark picked.
            periodJustAdded = false
            if (ic.getTextBeforeCursor(2, 0)?.toString() == ". ") {
                ic.deleteSurroundingText(2, 0)
                ic.commitText("$mark ", 1)
                autoCapitalize()
                refresh()
                return
            }
        }
        onText(mark)
    }

    /** Asks whether to forget a word held down in the bar, if it is a known one. */
    override fun onSuggestionLongPress(slot: Int) {
        val view = view ?: return
        val held = bar.items.getOrNull(slot) ?: return
        if (pendingForget != null || held.kind != Kind.WORD && held.kind != Kind.NEXT) return
        val words = engine.decoder?.languageModel ?: return
        if (!words.knows(held.text)) return // nothing to forget
        pendingForget = held.text
        view.setSuggestions(arrayOf(getString(R.string.forget_word, held.text), getString(R.string.keep_word)), 0, 2)
    }

    /**
     * Decodes the current taps and updates the composing text and suggestion bar.
     * With no word in progress, the bar offers a new copy, next words, punctuation
     * right after a word or a sentence end, or else a recent copy.
     */
    private fun refresh() {
        pendingForget = null // any other input dismisses the question
        if (typing.isEmpty) {
            bar = between()
        } else {
            bar = readings()
            // A reopened word stays exactly as written until the user changes it.
            // An autocorrected word shows as typed until space swaps it.
            if (typing.resumed == null || typing.manual.isNotEmpty()) {
                currentInputConnection?.setComposingText(textShown(), 1)
            }
            (shortcutTyped() ?: shortcutBeforeCursor())?.let { bar = bar.withNext(it) }
        }

        val view = view ?: return
        val shown = bar.items.map {
            when (it.kind) {
                Kind.WORD -> applyCase(it.text, typing.shift)
                Kind.NEXT -> applyCase(it.text, shift)
                else -> it.text
            }
        }
        val icon = when (bar.items.firstOrNull()?.kind) {
            Kind.COPY -> SuggestionBar.Icon.CLIPBOARD
            Kind.UNDO -> SuggestionBar.Icon.UNDO
            else -> null
        }
        view.setSuggestions(shown.toTypedArray(), bar.boxed, bar.room, icon)
        view.setTapMarks(typing.taps.map { it.x })
        showLogins()
    }

    /** What to offer with no word being typed. */
    private fun between(): Suggestions {
        // Words just deleted: to put back, then the likely next words.
        deleted?.let { undo ->
            val next = nextWords().filter { !it.text.equals(undo.text.trim(), ignoreCase = true) }
            val back = Suggestion(preview(undo.text, sensitive = field.isPassword), Kind.UNDO)
            return Suggestions(listOf(back) + next, room = if (next.isEmpty()) 1 else 3)
        }
        shortcutBeforeCursor()?.let { return alone(it) }
        offeredCopy()?.let { return alone(toPaste(it.text, it.sensitive)) }
        if (periodJustAdded) return Suggestions(PUNCTUATION, boxed = PERIOD, room = PUNCTUATION.size)
        // After a word and a space: the likely next words, then (right after a
        // committed word) the punctuation marks.
        val next = nextWords()
        val marks = if (lastCommit != null) PUNCTUATION else emptyList()
        if (next.isEmpty() && marks.isEmpty()) {
            // At a sentence start in Spanish: "¿" and "¡", which are far off on the keys.
            if (atSentenceStart()) {
                val opening = engine.language.openingMarks.map { Suggestion(it, Kind.MARK) }
                if (opening.isNotEmpty()) return Suggestions(opening, room = PUNCTUATION.size)
            }
            // Nothing else to offer: the latest copy (from the last hour), to paste.
            recentClip()?.let { return alone(toPaste(it, sensitive = false)) }
        }
        return Suggestions(next + marks, room = if (next.isNotEmpty() && marks.isEmpty()) 3 else PUNCTUATION.size)
    }

    private fun alone(item: Suggestion) = Suggestions(listOf(item), room = 1)

    /** Whether a sentence starts at the cursor, and not after a mark that opens one. */
    private fun atSentenceStart(): Boolean {
        if (field.exact || field.isPassword || !capsModeHere()) return false
        val before = currentInputConnection?.getTextBeforeCursor(1, 0)
        return before.isNullOrEmpty() || before[0] !in OPENING_MARKS
    }

    private fun toPaste(copy: String, sensitive: Boolean) = Suggestion(preview(asPasted(copy), sensitive), Kind.COPY, full = copy)

    /** The word being typed as the field shows it. */
    private fun textShown(): String {
        val shown = if (typing.manual.isEmpty()) typing.resumed else null
        return applyCase(shown ?: bar.typed ?: bar.best.orEmpty(), typing.shift)
    }

    /** What the taps may mean. */
    private fun readings(): Suggestions {
        val decoder = engine.decoder
        if (decoder == null) {
            // Still loading: the nearest letters.
            val letters = typing.taps.map { layout.char(if (it.isExact) it.exact else layout.nearest(it.x)) }
            return Suggestions(listOf(Suggestion(letters.joinToString(""), Kind.WORD)), boxed = 0)
        }
        val asking = if (typing.asking) engine.language.questionWords else emptySet()
        return readings(typing, decoder, autocorrect && shortcutTyped() == null, asking) { if (field.exact) emptyList() else emojiFor(it) }
    }

    /** The shortcut the word being typed spells, to offer. */
    private fun shortcutTyped(): Suggestion? {
        if (field.isPassword || typing.apostrophes.isNotEmpty() || shortcuts.items.isEmpty()) return null
        val decoder = engine.decoder ?: return null
        return shortcuts.spelled(typing.taps, decoder.touchModel, decoder.languageModel.layout)?.let { offer(it, null, capital = typing.shift != Shift.OFF) }
    }

    /** The shortcut before the cursor, for one with marks or digits in it: "@@". */
    private fun shortcutBeforeCursor(): Suggestion? {
        if (field.isPassword || shortcuts.items.isEmpty()) return null
        val typed = beforeCursor()
        return shortcuts.find(typed)?.let { offer(it, typed, capital = typed[0].isUpperCase()) }
    }

    /** What is right before the cursor, from the last space or so. */
    private fun beforeCursor(): String =
        currentInputConnection?.getTextBeforeCursor(CONTEXT_LENGTH, 0)?.toString()?.takeLastWhile { !it.isWhitespace() }.orEmpty()

    /** [capital]: typed with one, as at a sentence start, so its text starts with one too, if with a word. */
    private fun offer(item: Shortcuts.Item, typed: String?, capital: Boolean): Suggestion {
        val plain = item.text.takeWhile { !it.isWhitespace() }.all { it.isLetter() || it == '\'' || it in SENTENCE_PUNCTUATION }
        val text = if (capital && plain) applyCase(item.text, Shift.ONCE) else item.text
        return Suggestion(preview(text, sensitive = false), Kind.SHORTCUT, full = text, typed = typed)
    }

    /** Puts in a shortcut's text. Backspace straight after brings back what was typed. */
    private fun expand(offer: Suggestion) {
        val ic = currentInputConnection ?: return
        if (offer.typed != null) {
            ic.finishComposingText()
            if (!ic.getTextBeforeCursor(offer.typed.length, 0).contentEquals(offer.typed)) return refresh()
            ic.deleteSurroundingText(offer.typed.length, 0)
            resetWord()
        }
        val addSpace = !field.exact && !offer.full.last().isWhitespace()
        val text = offer.full + if (addSpace) " " else ""
        ic.commitText(text, 1)
        lastCommit = if (addSpace) {
            Commit(text, offer.full, typing, learned = false, corrected = false, replaced = offer.typed)
        } else {
            null
        }
        lastSpaceTime = if (addSpace) System.currentTimeMillis() else 0
        periodJustAdded = false
        resetWord()
        refresh()
        autoCapitalize()
    }

    /** Emoji for a word, in the user's chosen skin tone. */
    private fun emojiFor(word: String): List<String> {
        val tones = EmojiTones.get(this)
        return engine.emojiFor(word).map(tones::toned)
    }

    /** The words likely to come next, when the cursor follows a word and a space; none otherwise. */
    private fun nextWords(): List<Suggestion> {
        if (field.isPassword) return emptyList()
        val decoder = engine.decoder ?: return emptyList()
        val before = currentInputConnection?.getTextBeforeCursor(CONTEXT_LENGTH, 0)?.toString()
        if (before == null || before.length < 2 || !before.endsWith(' ')) return emptyList()
        val prev = previousWordIn(before) ?: return emptyList()
        return decoder.languageModel.predict(prev, MAX_PREDICTIONS).map { Suggestion(it, Kind.NEXT) }
    }

    // ------------------------------------------------------------ committing

    /** Accepts the word being typed, if any, with a space. */
    private fun finishWord() {
        val best = bar.best
        if (!typing.isEmpty && best != null) commitWord(best, addSpace = true)
    }

    private fun commitWord(word: String, addSpace: Boolean, picked: Boolean = false) {
        val ic = currentInputConnection ?: return
        val text = applyCase(word, typing.shift) + if (addSpace) " " else ""
        ic.commitText(text, 1)
        // Now that this word is known, the one before may want other accents.
        if (typing.resumed == null) fixAccents(accentsOpen, " $text", next = word)?.let { typing.prev = it }
        accentsOpen = null

        val learned = field.learning && word != typing.resumed && learn(word)
        if (!typing.rebuilt && typing.manual.isEmpty() && !field.incognito) {
            tapHistory[word.lowercase()] = typing.taps.toList()
        }
        val fixable = !picked && typing.resumed == null && ' ' !in word && typing.taps.none { it.accent != null }
        lastCommit = if (addSpace) {
            Commit(text, word, typing, learned, corrected = bar.typed != null && word != bar.typed, fixable = fixable)
        } else {
            null
        }
        // The space that comes with a word counts as the first of a double space.
        lastSpaceTime = if (addSpace) System.currentTimeMillis() else 0

        resetWord()
        refresh()
        autoCapitalize()
    }

    /**
     * Puts right the accents of [commit]'s word, now that what follows it is known:
     * the word [next], or (if null) the punctuation [mark]. "el" before "." is
     * "él". [after] is what has been written since the word, to check it is all
     * still there as written. Returns the word as it now is, or null if unchanged.
     */
    private fun fixAccents(commit: Commit?, after: String, next: String?, mark: String? = null): String? {
        if (commit == null || !commit.fixable) return null
        val ic = currentInputConnection ?: return null
        val words = engine.decoder?.languageModel ?: return null
        val asks = if (mark == "?") engine.language.questionWords else emptySet()
        val better = words.withAccentsFor(commit.word, commit.typing.prev, next, asks)
        if (better == commit.word) return null
        val written = applyCase(commit.word, commit.typing.shift) + after
        if (ic.getTextBeforeCursor(written.length, 0)?.toString() != written) return null
        ic.beginBatchEdit()
        ic.deleteSurroundingText(written.length, 0)
        ic.commitText(applyCase(better, commit.typing.shift) + after, 1)
        ic.endBatchEdit()
        if (commit.learned) {
            unlearnWords(words, commit.word, commit.typing.prev)
            learnWords(words, better, commit.typing.prev)
            engine.noteChange()
        }
        return better
    }

    /** [word], as typed with nothing after it: with the accents a word at the end of a sentence has. */
    private fun endingWith(word: String): String {
        val words = engine.decoder?.languageModel ?: return word
        if (typing.resumed != null || ' ' in word || typing.taps.any { it.accent != null }) return word
        return words.withAccentsFor(word, typing.prev, next = null)
    }

    /** Learns from the word being typed, accepted as [word]. Returns whether it was one to learn. */
    private fun learn(word: String): Boolean {
        val decoder = engine.decoder ?: return false
        val learned = learnWords(decoder.languageModel, word, typing.prev)
        // A name capitalized by hand mid-sentence keeps its capital from now on.
        val name = withoutPossessive(word, decoder.languageModel::contains)
        if (typing.capitalizedByUser && typing.shift == Shift.ONCE && ' ' !in name && name == name.lowercase()) {
            decoder.languageModel.setForm(applyCase(name, Shift.ONCE))
        }
        val layout = decoder.languageModel.layout
        val key = LanguageModel.keyOf(word, layout)
        if (key != null && key.size == typing.taps.size && !typing.rebuilt) {
            for ((tap, letter) in typing.taps.zip(key.asIterable())) {
                if (!tap.isExact) decoder.touchModel.observe(tap.x, letter.toInt(), layout)
            }
        }
        engine.noteChange()
        return learned
    }

    /** Types a predicted word and a space, as if it had been typed and accepted. */
    private fun commitPrediction(word: String) {
        val ic = currentInputConnection ?: return
        val prev = previousWord()
        val text = applyCase(word, shift) + " "
        ic.commitText(text, 1)
        val words = engine.decoder?.languageModel
        var learned = false
        if (field.learning && words != null) {
            learned = words.learn(word, prev)
            engine.noteChange()
        }
        // Backspace straight after takes the whole word back out (no taps to reopen).
        lastCommit = Commit(text, word, TypedWord(prev, shift), learned, corrected = false)
        lastSpaceTime = System.currentTimeMillis()
        periodJustAdded = false
        refresh()
        autoCapitalize()
    }

    private fun commitLiteral(text: String) {
        val ic = currentInputConnection ?: return
        if (!typing.isEmpty) {
            ic.finishComposingText()
            resetWord()
        }
        ic.commitText(text, 1)
        refresh()
        autoCapitalize()
    }

    private fun resetWord() {
        typing = TypedWord()
    }

    /** Something else has happened since the last word or sentence end: nothing to reopen or swap. */
    private fun forgetLastEdit() {
        lastCommit = null
        periodJustAdded = false
    }

    private fun noteOwnEdit() {
        deleted = null
        typedHere = true
        lastOwnEdit = SystemClock.uptimeMillis()
    }

    /** The word before the cursor, or null at the start of a sentence. */
    private fun previousWord(): String? =
        currentInputConnection?.getTextBeforeCursor(CONTEXT_LENGTH, 0)?.let { previousWordIn(it.toString()) }

    private companion object {
        const val SENTENCE_PUNCTUATION = ".,!?:;"

        /** What opens a question or exclamation, in Spanish. */
        const val OPENING_MARKS = "¿¡"

        /** Offered in the suggestion bar right after a word or a sentence end. */
        val PUNCTUATION = listOf(",", ".", "?", "!", ":").map { Suggestion(it, Kind.MARK) }
        const val PERIOD = 1

        const val MAX_PREDICTIONS = 3

        /** Two spaces this close together end a sentence. */
        const val DOUBLE_SPACE_MS = 800L

        /**
         * A cursor move this soon after the keyboard's own edit is taken to come from
         * that edit, not from the user tapping in the text, and doesn't reopen a word.
         */
        const val OWN_EDIT_MS = 300L

        /** How many recently written words keep their taps, to reopen them later. */
        const val TAP_HISTORY = 64

        /** How long after a copy expires it is taken out: enough to be past the hour, whatever the rounding. */
        const val CLEANUP_SLACK_MS = 1_000L

        /** How long a copy is offered in the suggestion bar. */
        const val CLIP_CHIP_MS = 60_000L

        /** ClipDescription.EXTRA_IS_SENSITIVE, which is newer than the oldest Android supported. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

        /** How much text before the cursor is read to find the previous word. */
        const val CONTEXT_LENGTH = 48
    }
}
