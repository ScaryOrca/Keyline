package com.keyline.ime

import android.annotation.SuppressLint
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
import com.keyline.engine.Layout
import java.util.Locale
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

    private val taps = ArrayList<Decoder.Tap>()

    /** Which of the [taps] were typed as capitals: each letter's own on the full keyboard, else only the first's. */
    private val capitals = ArrayList<Boolean>()

    /** Where the word being typed has apostrophes, as how many of the [taps] come before each; only on the full keyboard. */
    private val apostrophes = ArrayList<Int>()

    /** The word before the one being typed, fixed at its first tap. */
    private var prevWord: String? = null

    /** Case for the word being typed: fixed at its first tap, or on the full keyboard by its [capitals]. */
    private var wordShift = KeylineView.SHIFT_OFF

    /**
     * The word in progress was capitalized by the user away from a sentence
     * start: a sign it's a name, whose capitals are then learned.
     */
    private var wordCapitalizedByUser = false

    /** A word the cursor was put back on, as written; null while typing a new one. */
    private var resumedWord: String? = null

    /** The current taps were rebuilt from a word's letters, not really tapped. */
    private var tapsRebuilt = false

    /** The letters as typed, while space would type an autocorrection of them. */
    private var typed: String? = null

    /**
     * The word being typed came back by backspace from an autocorrection: it
     * stays as typed (space keeps it, and so learns it) instead of being corrected again.
     */
    private var keepTyped = false

    // ---- shift

    private var shift = KeylineView.SHIFT_OFF

    /** Shift was turned on by the user, not by auto-capitals at a sentence start. */
    private var shiftByUser = false

    private class ShiftState(val shift: Int, val byUser: Boolean)

    /**
     * Shift as it was before the word being typed took its first letter (null if
     * not known, as for a reopened word): deleting the word's last letter puts it
     * back, so a capital comes back at once.
     */
    private var shiftBeforeWord: ShiftState? = null

    // ---- the suggestion bar

    /** A place in the suggestion bar, as decoded (before case is applied). */
    private class Slot(val text: String, val isEmoji: Boolean = false, val shortcut: Offer? = null)

    /** A shortcut's text to put in, instead of [typed] before the cursor, or of the word being typed if null. */
    private class Offer(val text: String, val typed: String?)

    private var slots: List<Slot> = emptyList()

    /** The slot space takes while a word is typed: the second, if the letters as typed are to its left. */
    private var bestSlot = 0

    /** The slots offer next words, punctuation or a copy, not readings of a word being typed. */
    private var slotsArePunctuation = false

    /** With [slotsArePunctuation]: the slots that are predicted next words. */
    private var predictions = IntRange.EMPTY

    /** A word the bar is asking whether to forget, after a long press on it. */
    private var pendingForget: String? = null

    // ---- what was just done

    /** A word just committed with a space, so backspace can reopen it. */
    private class Commit(
        /** The text put in, space and all. */
        val text: String,
        val word: String,
        val prev: String?,
        val taps: List<Decoder.Tap>,
        val capitals: List<Boolean>,
        val apostrophes: List<Int>,
        val shift: Int,
        val learned: Boolean,
        /** It was an autocorrection of what was typed. */
        val corrected: Boolean,
        /** What was before the cursor instead, for a shortcut that isn't a word. */
        val replaced: String? = null,
    )

    private var lastCommit: Commit? = null

    /** The word being typed as it was, to carry on with. */
    private class Word(
        /** As shown in the field. */
        val text: String,
        val taps: List<Decoder.Tap>,
        val capitals: List<Boolean>,
        val apostrophes: List<Int>,
        val prev: String?,
        val shift: Int,
        val capitalizedByUser: Boolean,
        val resumed: String?,
        val rebuilt: Boolean,
        val keepTyped: Boolean,
        val shiftBefore: ShiftState?,
    )

    /** Just deleted by swiping, and nothing done since: the bar offers to put it back. */
    private var deleted: Deleted<Word>? = null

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

    /** The copy in the suggestion bar's first slot, if it is offering one. */
    private var clipShown: String? = null

    /** The copy last pasted: not offered again until something else is copied. */
    private var clipPasted: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val clipExpiry = Runnable { if (view != null && isInputViewShown && taps.isEmpty()) refresh() }
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { onClipChanged() }

    /** The keyboard in the theme now chosen, and the navigation bar with it. */
    private val recolorView = Runnable { view?.let { v -> v.recolor { styleNavigationBar(v) } } }

    /** The view again, in a new size; if it is showing, set up for the field as before. */
    private fun remakeView() {
        if (taps.isNotEmpty()) currentInputConnection?.finishComposingText()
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
        v.clipHistory = clipHistory
        styleNavigationBar(v)
        return KeyboardFrame(v).also {
            frame = it
            showLogins()
        }
    }

    /** The navigation bar in the keyboard's colour, with icons that show on it. */
    @Suppress("DEPRECATION")
    private fun styleNavigationBar(v: KeylineView) {
        val w = window?.window ?: return
        // From Android 15 the keyboard draws under the navigation bar itself (and pads for
        // it); before that the bar is separate, so colour it to match.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) w.navigationBarColor = v.backgroundColour()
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
    @SuppressLint("UseRequiresApi") // that one is in AndroidX
    @TargetApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        val onNumberPad = currentInputEditorInfo?.let { Field(it).base } == KeylineView.BASE_NUMBER
        return if (onNumberPad) null else Logins.request(this)
    }

    /** The password manager's entries for the field, or none if they no longer apply. */
    @SuppressLint("UseRequiresApi") // that one is in AndroidX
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
        autocorrect = Prefs.autocorrect(this) && field.suitsAutocorrect
        view?.let {
            it.setBase(field.base)
            it.setFieldKeys(field.altKey, field.numberKey)
            it.enterLabel = field.enterLabel
            it.incognito = field.incognito
        }
        shift = KeylineView.SHIFT_OFF
        autoCapitalize()
        engine.whenReady(::refresh)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (taps.isNotEmpty()) currentInputConnection?.finishComposingText()
        resetWord()
        deleted = null
        engine.save()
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
        // The cursor left the word being typed (the user tapped elsewhere): keep the text as it is.
        // Updates without a composing span are stale ones from before the current word's
        // composing text was set (for example, from reopening a word), so they are ignored.
        if (taps.isNotEmpty() && candidatesEnd >= 0 &&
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
        if (taps.isNotEmpty() || newSelStart != newSelEnd || candidatesStart >= 0) return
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
        val key = LanguageModel.keyOf(word) ?: return
        if (key.size > Decoder.MAX_TAPS || cursor < word.length) return

        val old = tapHistory[word.lowercase()]
        tapsRebuilt = old == null || old.size != key.size
        taps.clear()
        taps += if (old != null && !tapsRebuilt) old else key.map { Decoder.Tap.at(Layout.x(it.toInt())) }
        prevWord = previousWordIn(before.dropLast(word.length))
        wordShift = when {
            word.length > 1 && word == word.uppercase() -> KeylineView.SHIFT_LOCK
            word[0].isUpperCase() -> KeylineView.SHIFT_ONCE
            else -> KeylineView.SHIFT_OFF
        }
        capitals.clear()
        word.filter { LanguageModel.letterOf(it) >= 0 }.mapTo(capitals) { it.isUpperCase() }
        apostrophes.clear()
        apostrophes += apostrophesOf(word)
        // Lower case if that loses nothing; "GitHub" stays as it is.
        resumedWord = if (wordShift == KeylineView.SHIFT_ONCE && !hasInnerCapitals(capitals)) word.lowercase() else word
        if (shift != KeylineView.SHIFT_LOCK) setShift(KeylineView.SHIFT_OFF)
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
        if (taps.isNotEmpty()) {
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
        if (taps.isNotEmpty()) return
        val text = ic.getExtractedText(ExtractedTextRequest(), 0)
        if (text != null && text.selectionStart == text.selectionEnd && text.selectionStart >= 0) {
            resumeWordAtCursor(text.startOffset + text.selectionStart)
        }
        if (taps.isEmpty()) {
            autoCapitalize()
            refresh()
        }
    }

    // --------------------------------------------------------- the clipboard

    /**
     * Something copied (the keyboard, as the default one, hears of every copy).
     * It is offered in the suggestion bar for a minute, and kept in the history
     * for an hour, unless marked sensitive (a password manager's) or copied
     * while typing in a password field or incognito.
     */
    private fun onClipChanged() {
        val clip = try {
            clipboard?.primaryClip
        } catch (_: RuntimeException) {
            null // not ours to read just now
        }
        if (clip == null || clip.itemCount == 0) return
        val text = clip.getItemAt(0).text?.toString()
        if (text.isNullOrBlank()) return // pictures and the like: not offered
        val sensitive = clip.description?.extras?.getBoolean(EXTRA_IS_SENSITIVE, false) == true
        if (!sensitive && !field.incognito) {
            clipHistory.add(text, System.currentTimeMillis())
            clipHistory.save()
        }
        deleted = null // the copy is newer
        newCopy = Copy(text, sensitive, SystemClock.elapsedRealtime())
        clipPasted = null
        handler.removeCallbacks(clipExpiry)
        handler.postDelayed(clipExpiry, CLIP_CHIP_MS)
        view?.let {
            it.invalidate() // the symbols bar shows the latest copy
            if (isInputViewShown && taps.isEmpty()) refresh()
        }
    }

    /** The copy just made, if the bar should offer it: when not typing a word, for a minute. */
    private fun offeredCopy(): Copy? = newCopy?.takeIf {
        taps.isEmpty() && !periodJustAdded && lastCommit == null &&
            SystemClock.elapsedRealtime() - it.at < CLIP_CHIP_MS
    }

    /**
     * A copy from the last hour to fill an otherwise empty bar: the history's
     * newest, unless just pasted. Null if none.
     */
    private fun recentClip(): String? {
        val now = System.currentTimeMillis()
        return clipHistory.latest(now)
            ?.takeIf { now - it.time <= ClipHistory.LIFETIME_MS && it.text != clipPasted } // a pin can be older
            ?.text
    }

    /** [text] as it is pasted: without the tracking in its links, if the user wants that. */
    private fun asPasted(text: String) = if (Prefs.cleanLinks(this)) Links.clean(text) else text

    /** Pastes [text]: a word being typed is kept as it stands first. */
    override fun onPaste(text: String) {
        val ic = currentInputConnection ?: return
        noteOwnEdit()
        if (taps.isNotEmpty()) {
            ic.finishComposingText()
            resetWord()
        }
        ic.commitText(asPasted(text), 1)
        newCopy = null // pasted: no longer offered
        clipPasted = text
        forgetLastEdit()
        autoCapitalize()
        refresh()
    }

    // ---------------------------------------------------------------- typing

    override fun onLetterTap(x: Float) {
        noteOwnEdit()
        addTap(Decoder.Tap.at(x))
    }

    override fun onExactLetter(letter: Int) {
        noteOwnEdit()
        addTap(Decoder.Tap.exactly(letter))
    }

    private fun addTap(tap: Decoder.Tap) {
        newCopy = null // typing: the copy is no longer offered
        if (taps.size >= Decoder.MAX_TAPS) return
        if (taps.isEmpty()) {
            prevWord = previousWord()
            shiftBeforeWord = ShiftState(shift, shiftByUser)
            wordShift = shift
            wordCapitalizedByUser = shift == KeylineView.SHIFT_ONCE && shiftByUser && !capsModeHere()
        }
        capitals += shift != KeylineView.SHIFT_OFF && (taps.isEmpty() || tap.near)
        taps += tap
        if (typedOnKeys()) wordShift = caseOf(capitals, shift == KeylineView.SHIFT_LOCK) else apostrophes.clear()
        if (shift == KeylineView.SHIFT_ONCE) setShift(KeylineView.SHIFT_OFF) // for one letter
        resumedWord = null
        forgetLastEdit()
        refresh()
    }

    /** Whether all of the word being typed is from the full keyboard, so that each letter has its own case. */
    private fun typedOnKeys() = taps.all { it.near }

    /**
     * A letter from the full keyboard. It joins the word being typed, as a letter
     * picked exactly, so the bar can offer completions and fixes; space keeps what
     * was typed. It is typed as is in password fields, after other letters or
     * digits that aren't part of a word in progress ("abc1d"), and if its case is
     * at odds with a word not typed on these keys, whose letters share one.
     */
    override fun onKeyLetter(letter: Char) {
        noteOwnEdit()
        typeOnKeys(Decoder.Tap.key(letter - 'a'), letter)
    }

    private fun typeOnKeys(tap: Decoder.Tap, letter: Char) {
        val capital = shift != KeylineView.SHIFT_OFF
        resumeOnKeys()
        val fits = taps.isEmpty() || typedOnKeys() || capital == (wordShift == KeylineView.SHIFT_LOCK)
        val full = taps.size >= Decoder.MAX_TAPS // too long to decode: the rest as is
        if (!field.isPassword && fits && !full && (taps.isNotEmpty() || !wordCharBeforeCursor())) {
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
        val word = resumedWord ?: return
        taps.clear()
        word.mapNotNullTo(taps) { Decoder.Tap.key(it) }
        tapsRebuilt = true
    }

    /**
     * An apostrophe in a word typed on the full keyboard, which carries on: "don't".
     * False if there is no such word.
     */
    private fun addApostrophe(): Boolean {
        if (taps.isEmpty() || view?.isFull != true) return false
        resumeOnKeys()
        if (!typedOnKeys()) return false
        apostrophes += taps.size
        resumedWord = null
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
        if (taps.isNotEmpty()) {
            val best = currentBest()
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
        val accented = text.singleOrNull()?.takeIf { view?.isFull == true }?.let { Decoder.Tap.key(it) }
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
        val best = currentBest()
        // So does a mark that may be part of a shortcut ("w/o").
        val joins = letter || (taps.isNotEmpty() && shortcuts.mayBecome(beforeCursor() + text))
        if (taps.isNotEmpty() && best != null && !joins) commitWord(best, addSpace = endsWord)
        // "word ." becomes "word. ": punctuation goes before the space we added.
        if (endsWord && lastCommit != null && ic.getTextBeforeCursor(1, 0)?.toString() == " ") {
            ic.deleteSurroundingText(1, 0)
            ic.commitText("$text ", 1)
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
        if (taps.isNotEmpty()) {
            val best = currentBest()
            if (best != null) {
                commitWord(best, addSpace = false)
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
        if (taps.isNotEmpty()) {
            if (apostrophes.lastOrNull() == taps.size) {
                apostrophes.removeAt(apostrophes.lastIndex)
            } else {
                taps.removeAt(taps.lastIndex)
                capitals.removeAt(capitals.lastIndex)
                if (resumedWord == null && typedOnKeys()) wordShift = caseOf(capitals, shift == KeylineView.SHIFT_LOCK)
            }
            // A reopened word loses its last letter, as written, not re-read from its taps.
            val left = resumedWord?.dropLast(1)
            if (taps.isEmpty() || left?.isEmpty() == true) {
                ic.commitText("", 1) // clears the composing text
                restoreShiftBeforeWord()
            } else if (left != null) {
                resumedWord = left
                ic.setComposingText(applyCase(left, wordShift), 1)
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
        if (commit.learned) engine.decoder?.let { unlearnWords(it.languageModel, commit.word, commit.prev) }
        taps.clear()
        taps += commit.taps
        capitals.clear()
        capitals += commit.capitals
        apostrophes.clear()
        apostrophes += commit.apostrophes
        commit.replaced?.let { ic.commitText(it, 1) }
        prevWord = commit.prev
        wordShift = commit.shift
        // An autocorrection taken back: what was typed, as typed, the correction offered second.
        keepTyped = commit.corrected
        refresh()
        return true
    }

    override fun onDeleteWord() {
        val earlier = deleted
        noteOwnEdit()
        val ic = currentInputConnection ?: return
        forgetLastEdit()
        val before = ic.getTextBeforeCursor(Deleted.REACH, 0)?.toString()
        if (taps.isNotEmpty()) {
            val word = wordBeingTyped()
            if (before?.endsWith(word.text) == true) {
                deleted = Deleted.from(before, before.dropLast(word.text.length), word)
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
            val now = Deleted.from<Word>(before, kept)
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
    private fun putBack(text: Deleted<Word>) {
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
        carryOnWith(word)
        if (shift != KeylineView.SHIFT_LOCK) setShift(KeylineView.SHIFT_OFF)
        refresh()
    }

    private fun wordBeingTyped() = Word(
        textShown(), taps.toList(), capitals.toList(), apostrophes.toList(), prevWord, wordShift,
        wordCapitalizedByUser, resumedWord, tapsRebuilt, keepTyped, shiftBeforeWord,
    )

    private fun carryOnWith(word: Word) {
        resetWord()
        taps += word.taps
        capitals += word.capitals
        apostrophes += word.apostrophes
        prevWord = word.prev
        wordShift = word.shift
        wordCapitalizedByUser = word.capitalizedByUser
        resumedWord = word.resumed
        tapsRebuilt = word.rebuilt
        keepTyped = word.keepTyped
        shiftBeforeWord = word.shiftBefore
    }

    // ---------------------------------------------------------------- shift

    override fun onShift() {
        val double = view?.isDoubleShiftTap() == true
        // Mid-word on the strip, shift cycles the case of that word: as typed, Capitalized,
        // UPPER. On the full keyboard it is for the next letter, as at any other time.
        if (taps.isNotEmpty() && view?.isFull != true) {
            wordShift = (wordShift + 1) % 3
            for (i in capitals.indices) {
                capitals[i] = wordShift == KeylineView.SHIFT_LOCK || (wordShift == KeylineView.SHIFT_ONCE && i == 0)
            }
            wordCapitalizedByUser = wordShift == KeylineView.SHIFT_ONCE && prevWord != null
            refresh()
            return
        }
        setShift(
            when {
                shift == KeylineView.SHIFT_OFF -> KeylineView.SHIFT_ONCE
                shift == KeylineView.SHIFT_ONCE && double -> KeylineView.SHIFT_LOCK
                else -> KeylineView.SHIFT_OFF
            },
        )
        shiftByUser = true
    }

    /**
     * The word is gone: shift as it was before its first letter (a capital at a
     * sentence start, say), not asked of the app, which may not have caught up
     * with the deletion yet.
     */
    private fun restoreShiftBeforeWord() {
        val before = shiftBeforeWord
        resetWord()
        if (before == null) {
            autoCapitalize()
        } else {
            shiftByUser = before.byUser
            setShift(before.shift)
        }
    }

    private fun autoCapitalize() {
        if (shift == KeylineView.SHIFT_LOCK) return
        shiftByUser = false
        setShift(if (capsModeHere()) KeylineView.SHIFT_ONCE else KeylineView.SHIFT_OFF)
    }

    /** Whether the app wants a capital at the cursor (a sentence start, say). */
    private fun capsModeHere(): Boolean {
        val ic = currentInputConnection ?: return false
        val type = currentInputEditorInfo?.inputType ?: return false
        return type != InputType.TYPE_NULL && ic.getCursorCapsMode(type) != 0
    }

    private fun setShift(state: Int) {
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
        clipShown?.takeIf { slot == 0 }?.let {
            onPaste(it)
            return
        }
        val picked = slots.getOrNull(slot) ?: return
        when {
            picked.text.isEmpty() -> return
            picked.shortcut != null -> expand(picked.shortcut)
            slotsArePunctuation && slot in predictions -> commitPrediction(picked.text)
            picked.isEmoji -> {
                // The word as it stands, a space, then the emoji: "pizza 🍕".
                finishWord()
                forgetLastEdit()
                commitLiteral(picked.text + " ")
            }
            slotsArePunctuation -> pickPunctuation(picked.text)
            else -> commitWord(picked.text, addSpace = !field.exact) // no space after part of an address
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
        val held = slots.getOrNull(slot) ?: return
        val mark = slotsArePunctuation && slot !in predictions // predictions can be forgotten
        if (held.isEmoji || held.shortcut != null || held.text.isEmpty() || mark || pendingForget != null) return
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
        typed = null
        clipShown = null
        predictions = IntRange.EMPTY
        slotsArePunctuation = taps.isEmpty()
        bestSlot = 0

        var highlight = -1
        var visibleSlots = 3
        val undo = deleted
        val copy = offeredCopy()
        val shortcut = if (taps.isEmpty()) shortcutBeforeCursor() else null
        if (taps.isNotEmpty()) {
            slots = readings()
            highlight = bestSlot
            // A reopened word stays exactly as written until the user changes it.
            // An autocorrected word shows as typed until space swaps it.
            if (resumedWord == null) {
                currentInputConnection?.setComposingText(textShown(), 1)
            }
            val offered = shortcutTyped() ?: shortcutBeforeCursor()
            if (offered != null) slots = slots.toMutableList().apply { add(bestSlot + 1, offered) }
        } else if (undo != null) {
            // Words just deleted: to put back, then the likely next words.
            val next = if (field.isPassword) emptyList()
            else predictionsAtCursor().filter { !it.equals(undo.text.trim(), ignoreCase = true) }
            slots = (listOf(preview(undo.text, sensitive = field.isPassword)) + next).map { Slot(it) }
            predictions = 1..next.size
            if (next.isEmpty()) visibleSlots = 1
        } else if (shortcut != null) {
            slots = listOf(shortcut)
            visibleSlots = 1
        } else if (copy != null) {
            // Just copied: offered to paste, alone in the bar.
            clipShown = copy.text
            slots = listOf(Slot(preview(asPasted(copy.text), copy.sensitive)))
            visibleSlots = 1
        } else if (periodJustAdded) {
            slots = PUNCTUATION
            visibleSlots = PUNCTUATION.size
            highlight = PERIOD_SLOT
        } else {
            // After a word and a space: the likely next words, then (right after a
            // committed word) the punctuation marks.
            val next = if (field.isPassword) emptyList() else predictionsAtCursor()
            val marks = if (lastCommit != null) PUNCTUATION else emptyList()
            predictions = next.indices
            slots = next.map { Slot(it) } + marks
            visibleSlots = if (next.isNotEmpty() && marks.isEmpty()) 3 else PUNCTUATION.size
            // Nothing else to offer: the latest copy (from the last hour), to paste.
            val recent = if (slots.isEmpty()) recentClip() else null
            if (recent != null) {
                clipShown = recent
                slots = listOf(Slot(preview(asPasted(recent), sensitive = false)))
                visibleSlots = 1
            }
        }

        val view = view ?: return
        val shown = Array(slots.size) { i ->
            when {
                i in predictions -> applyCase(slots[i].text, shift)
                slotsArePunctuation || slots[i].shortcut != null -> slots[i].text
                else -> applyCase(slots[i].text, wordShift)
            }
        }
        val icon = when {
            clipShown != null -> SuggestionBar.Icon.CLIPBOARD
            taps.isEmpty() && undo != null -> SuggestionBar.Icon.UNDO
            else -> null
        }
        view.setSuggestions(shown, highlight, visibleSlots, icon)
        view.setTapMarks(taps.map { it.x })
        showLogins()
    }

    /** The word being typed as the field shows it. */
    private fun textShown() = applyCase(resumedWord ?: typed ?: slots[bestSlot].text, wordShift)

    /**
     * What the taps may mean, with emoji for the likeliest: the letters as typed,
     * then what space takes ([bestSlot]), unless that is the same, then the others.
     */
    private fun readings(): List<Slot> {
        val decoder = engine.decoder
        if (decoder == null) {
            // Still loading: the nearest letters.
            val letters = taps.map { 'a' + if (it.isExact) it.exact else Layout.nearest(it.x) }
            return listOf(Slot(letters.joinToString("")))
        }
        val result = decoder.decode(taps, prevWord, 6, 4)
        // Autocorrect: the full keyboard's letters, not a word, likely meant as one, or
        // a word with capitals of its own ("github", "london").
        // Not if it has capitals inside: those were put there on purpose.
        val exact = taps.all { it.isExact }
        val ownCapitals = exact && hasInnerCapitals(capitals)
        val correctable = autocorrect && resumedWord == null && typedOnKeys() && !ownCapitals && shortcutTyped() == null
        val literal = withApostrophes(if (ownCapitals) withCapitals(result.literal, capitals) else result.literal, apostrophes)
        val spelled = when {
            !correctable -> null
            apostrophes.isEmpty() -> ownSpelling(decoder.languageModel, literal)
            else -> withApostropheFixed(decoder, result, literal)
        }
        val slip = if (apostrophes.isEmpty()) Decoder.autocorrection(result)?.word else null
        val fix = if (correctable && !keepTyped) slip ?: spelled else null
        // Letters all picked exactly (the full keyboard, the magnifier) stay as
        // typed; the bar still offers completions and fixes.
        val first = resumedWord ?: fix
            ?: literal.takeIf { it.isNotEmpty() && exact }
        var words = suggestionsFor(result, first)
        // "café" right after "cafe", and the other way round; also if "cafe" is only the letters tapped.
        val accents = listOf(words[0], result.literal).flatMap(decoder.languageModel::otherAccents).take(MAX_OTHER_ACCENTS)
        if (accents.isNotEmpty()) words = (words.take(1) + accents + words.drop(1)).distinctBy { it.lowercase() }
        // After "don'", "don't" before the rest; and not the letters without the apostrophe.
        if (apostrophes.isNotEmpty()) {
            words = words.take(1) + words.drop(1).filter { it != result.literal }
                .sortedByDescending { it.startsWith(literal, ignoreCase = true) }
        }
        val emoji = if (field.exact) emptyList() else emojiFor(words[0])
        // At a sentence start "london" is already London: nothing to take back.
        if (fix != null && applyCase(fix, wordShift) != applyCase(literal, wordShift)) typed = literal
        // The letters as typed (on the strip, those nearest the taps), so a tap keeps them.
        val raw = typed ?: literal.takeIf { resumedWord == null && !exact && !it.equals(words[0], ignoreCase = true) }
        bestSlot = if (raw != null) 1 else 0
        return buildList {
            raw?.let { add(Slot(it)) }
            add(Slot(words[0]))
            // Capitals taken back by backspace: still offered.
            val offered = spelled.takeIf { keepTyped }
            offered?.let { add(Slot(it)) }
            // The first emoji near the front, to show without scrolling, the others at the end.
            emoji.take(1).mapTo(this) { Slot(it, isEmoji = true) }
            words.drop(1).filter { !it.equals(raw, ignoreCase = true) && it != offered }.mapTo(this) { Slot(it) }
            emoji.drop(1).mapTo(this) { Slot(it, isEmoji = true) }
        }
    }

    /** The spelling of [word] with the accents the user gives it, or the dictionary's capitals, if it has others. */
    private fun ownSpelling(words: LanguageModel, word: String): String? {
        words.preferredAccents(word)?.let { return it }
        val i = words.find(word)
        return if (i < 0 || words.isBlocked(i)) null else words.word(i).takeIf { it != word }
    }

    /**
     * What a word typed as [typed], apostrophe and all, was likely meant as, if not
     * that: the same ending on a word with its own slip or capitals ("wuoldn't",
     * "john's"). Null to keep it, as for "don'", which may become "don't".
     */
    private fun withApostropheFixed(decoder: Decoder, result: Decoder.Result, typed: String): String? {
        val words = decoder.languageModel
        ownSpelling(words, typed)?.let { return it }
        if (words.knows(typed)) return null
        if ((result.words + result.completions).any { it.word.startsWith(typed, ignoreCase = true) }) return null
        val ending = typed.substring(typed.lastIndexOf('\''))
        fun fits(word: String) = ' ' !in word && word.endsWith(ending) && word.count { it == '\'' } == apostrophes.size
        Decoder.autocorrection(result)?.word?.takeIf(::fits)?.let { return it }
        // Possessives, and a closing quote, go on any word.
        if (apostrophes.size > 1 || ending !in listOf("'", "'s")) return null
        val start = decoder.decode(taps.take(apostrophes[0]), prevWord, 6, 0)
        val word = Decoder.autocorrection(start)?.word ?: ownSpelling(words, start.literal)
        return word?.takeIf { ' ' !in it && '\'' !in it }?.plus(ending)
    }

    /** The shortcut the word being typed spells, to offer. */
    private fun shortcutTyped(): Slot? {
        if (field.isPassword || apostrophes.isNotEmpty() || shortcuts.items.isEmpty()) return null
        val touch = engine.decoder?.touchModel ?: return null
        return shortcuts.spelled(taps, touch)?.let { offer(it, null, capital = wordShift != KeylineView.SHIFT_OFF) }
    }

    /** The shortcut before the cursor, for one with marks or digits in it: "@@". */
    private fun shortcutBeforeCursor(): Slot? {
        if (field.isPassword || shortcuts.items.isEmpty()) return null
        val typed = beforeCursor()
        return shortcuts.find(typed)?.let { offer(it, typed, capital = typed[0].isUpperCase()) }
    }

    /** What is right before the cursor, from the last space or so. */
    private fun beforeCursor(): String =
        currentInputConnection?.getTextBeforeCursor(CONTEXT_LENGTH, 0)?.toString()?.takeLastWhile { !it.isWhitespace() }.orEmpty()

    /** [capital]: typed with one, as at a sentence start, so its text starts with one too, if with a word. */
    private fun offer(item: Shortcuts.Item, typed: String?, capital: Boolean): Slot {
        val plain = item.text.takeWhile { !it.isWhitespace() }.all { it.isLetter() || it == '\'' || it in SENTENCE_PUNCTUATION }
        val text = if (capital && plain) applyCase(item.text, KeylineView.SHIFT_ONCE) else item.text
        return Slot(preview(text, sensitive = false), shortcut = Offer(text, typed))
    }

    /** Puts in a shortcut's text. Backspace straight after brings back what was typed. */
    private fun expand(offer: Offer) {
        val ic = currentInputConnection ?: return
        if (offer.typed != null) {
            ic.finishComposingText()
            if (!ic.getTextBeforeCursor(offer.typed.length, 0).contentEquals(offer.typed)) return refresh()
            ic.deleteSurroundingText(offer.typed.length, 0)
            resetWord()
        }
        val addSpace = !field.exact && !offer.text.last().isWhitespace()
        val text = offer.text + if (addSpace) " " else ""
        ic.commitText(text, 1)
        lastCommit = if (addSpace) {
            Commit(
                text, offer.text, prevWord, taps.toList(), capitals.toList(), emptyList(), wordShift,
                learned = false, corrected = false, replaced = offer.typed,
            )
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

    /**
     * Predicted next words for the word before the cursor, when the cursor follows
     * a word and a space; none otherwise.
     */
    private fun predictionsAtCursor(): List<String> {
        val decoder = engine.decoder ?: return emptyList()
        val before = currentInputConnection?.getTextBeforeCursor(CONTEXT_LENGTH, 0)?.toString()
        if (before == null || before.length < 2 || !before.endsWith(' ')) return emptyList()
        val prev = previousWordIn(before) ?: return emptyList()
        return decoder.languageModel.predict(prev, MAX_PREDICTIONS)
    }

    /** The boxed suggestion: what space, enter or punctuation will commit. */
    private fun currentBest(): String? =
        if (slotsArePunctuation) null else slots.getOrNull(bestSlot)?.text?.ifEmpty { null }

    // ------------------------------------------------------------ committing

    /** Accepts the word being typed, if any, with a space. */
    private fun finishWord() {
        val best = currentBest()
        if (taps.isNotEmpty() && best != null) commitWord(best, addSpace = true)
    }

    private fun commitWord(word: String, addSpace: Boolean) {
        val ic = currentInputConnection ?: return
        val text = applyCase(word, wordShift) + if (addSpace) " " else ""
        ic.commitText(text, 1)

        val learned = field.learning && word != resumedWord && learn(word)
        if (!tapsRebuilt && !field.incognito) tapHistory[word.lowercase()] = taps.toList()
        lastCommit = if (addSpace) {
            Commit(
                text, word, prevWord, taps.toList(), capitals.toList(), apostrophes.toList(), wordShift, learned,
                corrected = typed != null && word != typed,
            )
        } else {
            null
        }
        // The space that comes with a word counts as the first of a double space.
        lastSpaceTime = if (addSpace) System.currentTimeMillis() else 0

        resetWord()
        refresh()
        autoCapitalize()
    }

    /** Learns from the word being typed, accepted as [word]. Returns whether it was one to learn. */
    private fun learn(word: String): Boolean {
        val decoder = engine.decoder ?: return false
        val learned = learnWords(decoder.languageModel, word, prevWord)
        // A name capitalized by hand mid-sentence keeps its capital from now on.
        val name = withoutPossessive(word, decoder.languageModel::contains)
        if (wordCapitalizedByUser && wordShift == KeylineView.SHIFT_ONCE && ' ' !in name && name == name.lowercase()) {
            decoder.languageModel.setForm(applyCase(name, KeylineView.SHIFT_ONCE))
        }
        val key = LanguageModel.keyOf(word)
        if (key != null && key.size == taps.size && !tapsRebuilt) {
            for ((tap, letter) in taps.zip(key.asIterable())) {
                if (!tap.isExact) decoder.touchModel.observe(tap.x, letter.toInt())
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
        lastCommit = Commit(text, word, prev, emptyList(), emptyList(), emptyList(), shift, learned, corrected = false)
        lastSpaceTime = System.currentTimeMillis()
        periodJustAdded = false
        refresh()
        autoCapitalize()
    }

    private fun commitLiteral(text: String) {
        val ic = currentInputConnection ?: return
        if (taps.isNotEmpty()) {
            ic.finishComposingText()
            resetWord()
        }
        ic.commitText(text, 1)
        refresh()
        autoCapitalize()
    }

    private fun resetWord() {
        taps.clear()
        capitals.clear()
        apostrophes.clear()
        resumedWord = null
        tapsRebuilt = false
        prevWord = null
        wordShift = KeylineView.SHIFT_OFF
        wordCapitalizedByUser = false
        shiftBeforeWord = null
        keepTyped = false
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

        /** Offered in the suggestion bar right after a word or a sentence end. */
        val PUNCTUATION = listOf(",", ".", "?", "!", ":").map { Slot(it) }
        const val PERIOD_SLOT = 1

        /** Most suggestions shown for a word; the bar scrolls past the first few. */
        const val MAX_SUGGESTIONS = 8
        const val MAX_PREDICTIONS = 3

        /** Most spellings of a word with other accents offered. */
        const val MAX_OTHER_ACCENTS = 2

        /** Two spaces this close together end a sentence. */
        const val DOUBLE_SPACE_MS = 800L

        /**
         * A cursor move this soon after the keyboard's own edit is taken to come from
         * that edit, not from the user tapping in the text, and doesn't reopen a word.
         */
        const val OWN_EDIT_MS = 300L

        /** How many recently written words keep their taps, to reopen them later. */
        const val TAP_HISTORY = 64

        /** How long a copy is offered in the suggestion bar. */
        const val CLIP_CHIP_MS = 60_000L

        /** ClipDescription.EXTRA_IS_SENSITIVE, which is newer than the oldest Android supported. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

        /** How much text before the cursor is read to find the previous word. */
        const val CONTEXT_LENGTH = 48

        fun isWordChar(c: Char) = c.isLetter() || c == '\''

        /** The last word of [s], ignoring trailing spaces; null after punctuation, or at a fresh sentence. */
        fun previousWordIn(s: String): String? = s.trimEnd(' ').takeLastWhile(::isWordChar).ifEmpty { null }

        /** A copy as the bar shows it: on one line, or dots if it is a password. */
        fun preview(text: String, sensitive: Boolean): String {
            if (sensitive) return "••••••"
            val line = text.trim().replace(Regex("\\s+"), " ")
            return if (line.length > 40) line.take(40) + "…" else line
        }

        /**
         * The best reading first (what space types), or [first] if given, then the
         * other readings and completions by score, without repeats.
         */
        fun suggestionsFor(r: Decoder.Result, first: String?): List<String> {
            val best = first ?: r.words.firstOrNull()?.word ?: r.literal
            val others = (r.words + r.completions).sortedByDescending { it.score }.map { it.word }
            return (listOf(best) + others).distinctBy { it.lowercase() }.take(MAX_SUGGESTIONS)
        }

        /**
         * Learns what was accepted: one word, or two (a missed space, "of the"), the
         * second after the first.
         */
        fun learnWords(words: LanguageModel, text: String, prev: String?): Boolean {
            if (' ' !in text) return words.learn(withoutPossessive(text, words::contains), prev)
            val first = text.substringBefore(' ')
            val a = words.learn(first, prev)
            val b = words.learn(text.substringAfter(' '), first)
            return a || b
        }

        /** Takes back [learnWords]. */
        fun unlearnWords(words: LanguageModel, text: String, prev: String?) {
            val first = text.substringBefore(' ')
            words.unlearn(withoutPossessive(first, words::contains), prev)
            if (' ' in text) words.unlearn(text.substringAfter(' '), first)
        }

        fun applyCase(word: String, shift: Int): String = when (shift) {
            KeylineView.SHIFT_LOCK -> word.uppercase(Locale.getDefault())
            // "iPhone" starts a sentence as it is.
            KeylineView.SHIFT_ONCE if word.drop(1).any { it.isUpperCase() } -> word
            KeylineView.SHIFT_ONCE -> word.take(1).uppercase(Locale.getDefault()) + word.drop(1)
            else -> word
        }
    }
}
