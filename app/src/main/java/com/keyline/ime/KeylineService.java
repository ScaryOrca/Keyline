package com.keyline.ime;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import com.keyline.R;
import com.keyline.engine.Decoder;
import com.keyline.engine.LanguageModel;
import com.keyline.engine.Layout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The keyboard. It collects strip taps for the current word, asks the decoder
 * what they mean after every tap, shows the best guess inline as composing
 * text, and commits it on space. Committed words feed back into the language
 * and touch models.
 */
public final class KeylineService extends InputMethodService
        implements KeylineView.Listener, SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String SENTENCE_PUNCTUATION = ".,!?:;";
    /** Offered in the suggestion bar right after a word or a sentence end. */
    private static final String[] PUNCTUATION = {",", ".", "?", "!", ":"};
    private static final int PERIOD_SLOT = 1;
    /** Most suggestions shown for a word; the bar scrolls past the first few. */
    private static final int MAX_SUGGESTIONS = 8;
    /** Two spaces this close together end a sentence. */
    private static final long DOUBLE_SPACE_MS = 800;
    /**
     * A cursor move this soon after the keyboard's own edit is taken to come from
     * that edit, not from the user tapping in the text, and doesn't reopen a word.
     */
    private static final long OWN_EDIT_MS = 300;
    /** How many recently written words keep their taps, to reopen them later. */
    private static final int TAP_HISTORY = 64;

    private Engine engine;
    private KeylineView view;

    /** Taps of the word being typed. */
    private final List<Decoder.Tap> taps = new ArrayList<>();
    /** The word before the one being typed, fixed at its first tap. */
    private String prevWord;
    /** Case for the word being typed, fixed at its first tap. */
    private int wordShift = KeylineView.SHIFT_OFF;
    private int shift = KeylineView.SHIFT_OFF;
    /** Shift was turned on by the user, not by auto-capitals at a sentence start. */
    private boolean shiftByUser;
    /**
     * Shift as it was before the word being typed took its first letter (-1 if
     * not known, as for a reopened word), and whether the user set it: deleting
     * the word's last letter puts it back, so a capital comes back at once.
     */
    private int shiftBeforeWord = -1;
    private boolean byUserBeforeWord;
    /**
     * The word in progress was capitalized by the user away from a sentence
     * start: a sign it's a name, whose capitals are then learned.
     */
    private boolean wordCapitalizedByUser;
    private Decoder.Result result;
    /** Suggestion bar contents, as decoded (before case is applied). */
    private String[] slots = new String[0];
    /** Which slots hold an emoji for the word being typed, rather than a word. */
    private boolean[] slotIsEmoji = new boolean[0];
    /** With slotsArePunctuation: how many slots, from the first, are predicted next words. */
    private int predictionCount;
    private static final int MAX_PREDICTIONS = 3;
    /** A word the bar is asking whether to forget, after a long press on it. */
    private String pendingForget;
    private boolean slotsArePunctuation;
    /** A double space just turned "word " into "word. ". */
    private boolean periodJustAdded;
    private SharedPreferences prefs;

    /** The last word committed by space or a suggestion, so backspace can reopen it. */
    private String lastCommitText;
    private String lastCommitWord;
    private String lastCommitPrev;
    private List<Decoder.Tap> lastCommitTaps;
    private int lastCommitShift;
    private boolean lastCommitLearned;
    /** The last word committed was an autocorrection of what was typed. */
    private boolean lastCommitCorrected;
    /**
     * The word being typed came back by backspace from an autocorrection: it
     * stays as typed (space keeps it, and so learns it) instead of being corrected again.
     */
    private boolean keepTyped;

    /** Taps of recently written words, by lower-case word, oldest first. */
    private final java.util.LinkedHashMap<String, List<Decoder.Tap>> tapHistory =
            new java.util.LinkedHashMap<String, List<Decoder.Tap>>(TAP_HISTORY, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, List<Decoder.Tap>> e) {
                    return size() > TAP_HISTORY;
                }
            };
    /** A word the cursor was put back on, as written; null while typing a new one. */
    private String resumedWord;
    /** The letters as typed, while the bar's first word is an autocorrection of them. */
    private String typed;
    /** The current taps were rebuilt from a word's letters, not really tapped. */
    private boolean tapsRebuilt;
    private long lastOwnEdit;

    private boolean learning = true;
    /**
     * The app asked for nothing to be remembered (an incognito tab, which sets
     * the no-personalized-learning flag), or it's a password: nothing from this
     * field is kept at all, not even in memory: no learning, no taps for
     * reopening words, no recent emoji or skin tone.
     */
    private boolean incognito;
    /** A password field: nothing typed on the full keyboard is shown in the bar or composed. */
    private boolean privateField;
    /** Web addresses and email: typed as is, punctuation without spaces, no emoji. */
    private boolean exactField;
    /** Space may swap a full-keyboard word that isn't one for the likeliest word it was meant as. */
    private boolean autocorrect;
    private long lastSpaceTime;

    /** What was copied, kept for an hour (pinned, longer); and the copy just made, offered to paste. */
    private ClipHistory clipHistory;
    private ClipboardManager clipboard;
    private String clipText;
    private boolean clipSensitive;
    private long clipAt;
    /** The suggestion bar offering a copy to paste in its first slot, and that copy. */
    private boolean clipShown;
    private String clipShownText;
    /** The copy last pasted: not offered again until something else is copied. */
    private String clipPasted;
    /** How long a copy is offered in the suggestion bar. */
    private static final long CLIP_CHIP_MS = 60_000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clipExpiry = () -> {
        if (view != null && isInputViewShown() && taps.isEmpty()) refresh();
    };
    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = this::onClipChanged;

    @Override
    public void onCreate() {
        super.onCreate();
        engine = Engine.get(this);
        prefs = Prefs.prefs(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        clipHistory = ClipHistory.load(getNoBackupFilesDir());
        clipboard = getSystemService(ClipboardManager.class);
        if (clipboard != null) clipboard.addPrimaryClipChangedListener(clipListener);
        // Ready before the first emoji suggestion, off the main thread.
        new Thread(() -> EmojiTones.get(this), "emoji-tones").start();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (view == null) return;
        if (Prefs.COMPACT.equals(key)) view.setCompact(Prefs.compact(this));
        if (Prefs.ENTER_GESTURE.equals(key)) view.setEnterGesture(Prefs.enterGesture(this));
        if (Prefs.SWIPE_GUIDE.equals(key)) view.setSwipeGuide(Prefs.swipeGuide(this));
        if (Prefs.NUMBER_ROW.equals(key)) view.setNumberRow(Prefs.numberRow(this));
        if (Prefs.HIDE_COMMA.equals(key)) view.setHideComma(Prefs.hideComma(this));
    }

    @Override
    public View onCreateInputView() {
        view = new KeylineView(this);
        view.setListener(this);
        view.setCompact(Prefs.compact(this));
        view.setEnterGesture(Prefs.enterGesture(this));
        view.setSwipeGuide(Prefs.swipeGuide(this));
        view.setNumberRow(Prefs.numberRow(this));
        view.setHideComma(Prefs.hideComma(this));
        view.setClipHistory(clipHistory);
        // From Android 15 the keyboard draws under the navigation bar itself (and pads for
        // it); before that the bar is separate, so colour it to match.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM && getWindow().getWindow() != null) {
            getWindow().getWindow().setNavigationBarColor(view.backgroundColour());
        }
        return view;
    }

    /**
     * The view has a see-through band on top (for the magnifier's second row). The
     * app is laid out as if the keyboard began below it, and touches there go to
     * the app.
     */
    @Override
    public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        if (view == null || !isInputViewShown() || view.getHeight() == 0) return;
        int[] loc = new int[2];
        view.getLocationInWindow(loc);
        int top = loc[1] + view.insetTop();
        int bottom = loc[1] + view.getHeight();
        outInsets.contentTopInsets = top;
        outInsets.visibleTopInsets = top;
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
        outInsets.touchableRegion.set(0, top, view.getWidth(), bottom);
    }

    /** The phone's back, in emoji search: out of the search, not the keyboard. */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && isInputViewShown() && view != null && view.canGoBack()) {
            return true; // acted on when let go
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && isInputViewShown() && view != null && view.back()) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    /** Never the full-screen landscape editor: the keyboard is small enough not to need it. */
    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        resetWord();
        lastCommitText = null;
        periodJustAdded = false;
        int cls = info.inputType & InputType.TYPE_MASK_CLASS;
        int variation = info.inputType & InputType.TYPE_MASK_VARIATION;
        boolean password = cls == InputType.TYPE_CLASS_TEXT
                && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD);
        privateField = password;
        exactField = password || variation == InputType.TYPE_TEXT_VARIATION_URI || isEmail(cls, variation);
        // Addresses aren't prose: learning them would only clutter the dictionary.
        incognito = password || (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
        learning = !exactField && !incognito;
        autocorrect = Prefs.autocorrect(this) && autocorrectSuits(info, cls, variation);
        if (view != null) {
            view.setBase(baseFor(cls, variation));
            view.setFieldKeys(
                    variation == InputType.TYPE_TEXT_VARIATION_URI ? "/"
                            : isEmail(cls, variation) ? "@" : ",",
                    cls == InputType.TYPE_CLASS_PHONE ? "+" : "-");
            view.setEnterLabel(enterLabel(info));
            view.setIncognito(incognito);
        }
        shift = KeylineView.SHIFT_OFF;
        autoCapitalize();
        engine.whenReady(this::refresh);
    }

    /**
     * The number pad for numbers, phones and dates; the full keyboard for web
     * addresses, email and passwords, which want exact typing; the strip for the rest.
     */
    private static int baseFor(int cls, int variation) {
        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
                || cls == InputType.TYPE_CLASS_DATETIME) {
            return KeylineView.BASE_NUMBER;
        }
        if (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_URI
                || isEmail(cls, variation)
                || variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            return KeylineView.BASE_FULL;
        }
        return KeylineView.BASE_STRIP;
    }

    private static boolean isEmail(int cls, int variation) {
        return cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS);
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && !taps.isEmpty()) ic.finishComposingText();
        resetWord();
        engine.save();
    }

    @Override
    public void onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        if (clipboard != null) clipboard.removePrimaryClipChangedListener(clipListener);
        handler.removeCallbacksAndMessages(null);
        engine.save();
        super.onDestroy();
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        // The cursor left the word being typed (the user tapped elsewhere): keep the text as it is.
        // Updates without a composing span are stale ones from before the current word's
        // composing text was set (for example, from reopening a word), so they are ignored.
        if (!taps.isEmpty() && candidatesEnd >= 0
                && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            InputConnection ic = getCurrentInputConnection();
            if (ic != null) ic.finishComposingText();
            resetWord();
            lastCommitText = null;
            periodJustAdded = false;
            refresh();
        }
        // Nothing being typed and the cursor moved (a deletion the app has now
        // caught up with, or a tap elsewhere): a capital if the app wants one there,
        // unless the user set shift themselves.
        if (taps.isEmpty() && candidatesStart < 0 && newSelStart == newSelEnd
                && newSelStart != oldSelStart && !shiftByUser) {
            autoCapitalize();
        }
        // The user put the cursor at the end of a word: pick that word up again.
        if (taps.isEmpty() && newSelStart == newSelEnd && candidatesStart < 0
                && android.os.SystemClock.uptimeMillis() - lastOwnEdit > OWN_EDIT_MS) {
            resumeWordAtCursor(newSelStart);
        }
    }

    /**
     * Reopens the word just before the cursor: its taps come back (the real ones
     * if it was written lately, else ones rebuilt from its letters), the bar shows
     * other readings, and typing carries on from it. The word itself stays as
     * written and is what space keeps.
     */
    private void resumeWordAtCursor(int cursor) {
        InputConnection ic = getCurrentInputConnection();
        Decoder d = engine.decoder();
        if (ic == null || d == null || !learning) return;
        CharSequence beforeCs = ic.getTextBeforeCursor(64, 0);
        CharSequence after = ic.getTextAfterCursor(1, 0);
        if (beforeCs == null) return;
        if (after != null && after.length() > 0 && isWordChar(after.charAt(0))) return; // mid-word
        String before = beforeCs.toString();
        int start = before.length();
        while (start > 0 && isWordChar(before.charAt(start - 1))) start--;
        String word = before.substring(start);
        while (word.startsWith("'")) word = word.substring(1);
        byte[] key = LanguageModel.keyOf(word);
        if (word.isEmpty() || key == null || key.length > Decoder.MAX_TAPS) return;
        int length = word.length();
        if (cursor < length) return;

        List<Decoder.Tap> old = tapHistory.get(word.toLowerCase(Locale.ROOT));
        taps.clear();
        if (old != null && old.size() == key.length) {
            taps.addAll(old);
            tapsRebuilt = false;
        } else {
            for (byte l : key) taps.add(Decoder.Tap.at(Layout.x(l)));
            tapsRebuilt = true;
        }
        prevWord = previousWordIn(before.substring(0, before.length() - word.length()));
        boolean allCaps = word.length() > 1 && word.equals(word.toUpperCase(Locale.ROOT));
        wordShift = allCaps ? KeylineView.SHIFT_LOCK
                : Character.isUpperCase(word.charAt(0)) ? KeylineView.SHIFT_ONCE : KeylineView.SHIFT_OFF;
        if (wordShift == KeylineView.SHIFT_ONCE) word = word.toLowerCase(Locale.ROOT);
        resumedWord = word;
        if (shift != KeylineView.SHIFT_LOCK) setShift(KeylineView.SHIFT_OFF);
        lastCommitText = null;
        periodJustAdded = false;
        ic.setComposingRegion(cursor - length, cursor);
        refresh();
    }

    private static boolean isWordChar(char c) {
        return Character.isLetter(c) || c == '\'';
    }

    // ------------------------------------------------------------ the strip

    @Override
    public void onLetterTap(float x) {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        addTap(Decoder.Tap.at(x));
    }

    @Override
    public void onExactLetter(int letter) {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        addTap(Decoder.Tap.exactly(letter));
    }

    /**
     * Something copied (the keyboard, as the default one, hears of every copy).
     * It is offered in the suggestion bar for a minute, and kept in the history
     * for an hour, unless marked sensitive (a password manager's) or copied
     * while typing in a password field or incognito.
     */
    private void onClipChanged() {
        ClipData clip;
        try {
            clip = clipboard.getPrimaryClip();
        } catch (RuntimeException e) {
            return; // not ours to read just now
        }
        if (clip == null || clip.getItemCount() == 0) return;
        CharSequence t = clip.getItemAt(0).getText();
        if (t == null || t.toString().trim().isEmpty()) return; // pictures and the like: not offered
        ClipDescription d = clip.getDescription();
        boolean sensitive = d != null && d.getExtras() != null
                && d.getExtras().getBoolean("android.content.extra.IS_SENSITIVE", false);
        String text = t.toString();
        if (!sensitive && !incognito) {
            clipHistory.add(text, System.currentTimeMillis());
            clipHistory.save();
        }
        clipText = text;
        clipPasted = null;
        clipSensitive = sensitive;
        clipAt = SystemClock.elapsedRealtime();
        handler.removeCallbacks(clipExpiry);
        handler.postDelayed(clipExpiry, CLIP_CHIP_MS);
        if (view != null) {
            view.invalidate(); // the symbols bar shows the latest copy
            if (isInputViewShown() && taps.isEmpty()) refresh();
        }
    }

    /** Whether the bar should offer the copy just made: when not typing a word, for a minute. */
    private boolean clipOffered() {
        return clipText != null && taps.isEmpty() && !periodJustAdded && lastCommitText == null
                && SystemClock.elapsedRealtime() - clipAt < CLIP_CHIP_MS;
    }

    /**
     * A copy from the last hour to fill an otherwise empty bar: the history's
     * newest, unless just pasted. Null if none.
     */
    private String recentClip() {
        long now = System.currentTimeMillis();
        ClipHistory.Item latest = clipHistory.latest(now);
        if (latest == null || now - latest.time > ClipHistory.LIFETIME_MS) return null;
        return latest.text.equals(clipPasted) ? null : latest.text;
    }

    /** The copy as the bar shows it: on one line, or dots if it is a password. */
    private String clipPreview(String text, boolean sensitive) {
        if (sensitive) return "••••••";
        String s = text.trim().replaceAll("\\s+", " ");
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    /** Pastes {@code text}: a word being typed is kept as it stands first. */
    @Override
    public void onPaste(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || text == null) return;
        lastOwnEdit = SystemClock.uptimeMillis();
        if (!taps.isEmpty()) {
            ic.finishComposingText();
            resetWord();
        }
        ic.commitText(text, 1);
        clipText = null; // pasted: no longer offered
        clipPasted = text;
        lastCommitText = null;
        periodJustAdded = false;
        autoCapitalize();
        refresh();
    }

    private void addTap(Decoder.Tap tap) {
        clipText = null; // typing: the copy is no longer offered
        if (taps.size() >= Decoder.MAX_TAPS) return;
        if (taps.isEmpty()) {
            prevWord = previousWord();
            shiftBeforeWord = shift;
            byUserBeforeWord = shiftByUser;
            wordShift = shift;
            wordCapitalizedByUser = shift == KeylineView.SHIFT_ONCE && shiftByUser && !capsModeHere();
            if (shift == KeylineView.SHIFT_ONCE) setShift(KeylineView.SHIFT_OFF);
        }
        taps.add(tap);
        resumedWord = null;
        lastCommitText = null;
        periodJustAdded = false;
        refresh();
    }

    @Override
    public void onSuggestion(int slot) {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        if (pendingForget != null) {
            // The bar is asking "Forget "word"?": slot 0 forgets, anything else keeps it.
            String w = pendingForget;
            pendingForget = null;
            Decoder d = engine.decoder();
            if (slot == 0 && d != null && d.languageModel().forget(w)) engine.noteChange();
            refresh();
            return;
        }
        if (clipShown && slot == 0) {
            onPaste(clipShownText);
            return;
        }
        if (slot >= slots.length || slots[slot].isEmpty()) return;
        if (slotsArePunctuation && slot < predictionCount) {
            commitPrediction(slots[slot]);
            return;
        }
        if (slot < slotIsEmoji.length && slotIsEmoji[slot]) {
            // The word as it stands, a space, then the emoji: "pizza 🍕".
            String e = slots[slot];
            if (!taps.isEmpty() && currentBest() != null) commitWord(currentBest(), true);
            lastCommitText = null;
            periodJustAdded = false;
            commitLiteral(e + " ");
            return;
        }
        if (!slotsArePunctuation) {
            commitWord(slots[slot], !exactField); // no space after part of an address
            return;
        }
        String mark = slots[slot];
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (periodJustAdded) {
            // Swap the period the double space typed for the mark picked.
            periodJustAdded = false;
            CharSequence before = ic.getTextBeforeCursor(2, 0);
            if (before != null && before.toString().equals(". ")) {
                ic.deleteSurroundingText(2, 0);
                ic.commitText(mark + " ", 1);
                autoCapitalize();
                refresh();
                return;
            }
        }
        onText(mark);
    }

    @Override
    public void onSpace() {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (!taps.isEmpty()) {
            String best = currentBest();
            if (best != null) commitWord(best, true);
            else commitLiteral(" ");
            return;
        }
        // Double space ends a sentence, whether the first space was typed or came with a word.
        long now = System.currentTimeMillis();
        CharSequence before = ic.getTextBeforeCursor(2, 0);
        boolean afterWord = before != null && before.length() == 2 && before.charAt(1) == ' '
                && (Character.isLetterOrDigit(before.charAt(0)) || before.charAt(0) == '\'');
        if (now - lastSpaceTime < DOUBLE_SPACE_MS && afterWord) {
            ic.deleteSurroundingText(1, 0);
            ic.commitText(". ", 1);
            lastSpaceTime = 0;
            periodJustAdded = true;
        } else {
            ic.commitText(" ", 1);
            lastSpaceTime = now;
            periodJustAdded = false;
        }
        lastCommitText = null;
        autoCapitalize();
        refresh();
    }

    /**
     * The cursor one character left or right, from space held and slid. A word
     * being typed is kept as typed first.
     */
    @Override
    public void onCursor(int dir) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        // Not picking up words the cursor passes on its way.
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        if (!taps.isEmpty()) {
            ic.finishComposingText();
            resetWord();
            lastCommitText = null;
            periodJustAdded = false;
            refresh();
        }
        sendDownUpKeyEvents(dir < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
    }

    /** The cursor where the finger let go: the word there, picked up to fix. */
    @Override
    public void onCursorDone() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || !taps.isEmpty()) return;
        android.view.inputmethod.ExtractedText et =
                ic.getExtractedText(new android.view.inputmethod.ExtractedTextRequest(), 0);
        if (et != null && et.selectionStart == et.selectionEnd && et.selectionStart >= 0) {
            resumeWordAtCursor(et.startOffset + et.selectionStart);
        }
        if (taps.isEmpty()) {
            autoCapitalize();
            refresh();
        }
    }

    @Override
    public void onSpaceLongPress() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.showInputMethodPicker();
    }

    @Override
    public void onBackspace() {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (!taps.isEmpty() && resumedWord != null) {
            // A reopened word loses its last letter, as written, not re-read from its taps.
            String w = resumedWord.substring(0, resumedWord.length() - 1);
            while (w.endsWith("'")) w = w.substring(0, w.length() - 1);
            taps.remove(taps.size() - 1);
            if (taps.isEmpty() || w.isEmpty()) {
                ic.commitText("", 1);
                restoreShiftBeforeWord();
            } else {
                resumedWord = w;
                ic.setComposingText(applyCase(w, wordShift), 1);
            }
            refresh();
            return;
        }
        if (!taps.isEmpty()) {
            taps.remove(taps.size() - 1);
            if (taps.isEmpty()) {
                ic.commitText("", 1); // clears the composing text
                restoreShiftBeforeWord();
            }
            refresh();
            return;
        }
        periodJustAdded = false;
        if (reopenLastCommit(ic)) return;
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
        autoCapitalize();
        refresh();
    }

    /**
     * Right after a word is committed with space, backspace takes it back and
     * restores its taps, so the user can pick another reading of them.
     */
    private boolean reopenLastCommit(InputConnection ic) {
        String text = lastCommitText;
        lastCommitText = null;
        if (text == null) return false;
        CharSequence before = ic.getTextBeforeCursor(text.length(), 0);
        if (before == null || !before.toString().equals(text)) return false;
        ic.deleteSurroundingText(text.length(), 0);
        if (lastCommitLearned) {
            unlearnWords(engine.decoder().languageModel(), lastCommitWord, lastCommitPrev);
        }
        taps.clear();
        taps.addAll(lastCommitTaps);
        prevWord = lastCommitPrev;
        wordShift = lastCommitShift;
        // An autocorrection taken back: what was typed, as typed, the correction offered second.
        keepTyped = lastCommitCorrected;
        refresh();
        return true;
    }

    @Override
    public void onDeleteWord() {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        lastCommitText = null;
        periodJustAdded = false;
        if (!taps.isEmpty()) {
            ic.commitText("", 1);
            resetWord();
            refresh();
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(64, 0);
        if (before == null || before.length() == 0) return;
        int end = before.length();
        int i = end;
        while (i > 0 && Character.isWhitespace(before.charAt(i - 1))) i--;
        while (i > 0 && !Character.isWhitespace(before.charAt(i - 1))) i--;
        ic.deleteSurroundingText(end - i, 0);
        autoCapitalize();
        refresh();
    }

    @Override
    public void onEnter() {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (!taps.isEmpty()) {
            if (currentBest() != null) {
                commitWord(currentBest(), false);
            } else {
                ic.finishComposingText();
                resetWord();
                refresh();
            }
        }
        lastCommitText = null;
        EditorInfo info = getCurrentInputEditorInfo();
        int action = info == null ? EditorInfo.IME_ACTION_NONE : info.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean noAction = info == null || (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
                || action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED;
        periodJustAdded = false;
        if (noAction) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        else ic.performEditorAction(action);
        autoCapitalize();
        refresh();
    }

    @Override
    public void onShift() {
        boolean dbl = view != null && view.isDoubleShiftTap();
        // Mid-word, shift cycles the case of that word: as typed, Capitalized, UPPER.
        if (!taps.isEmpty()) {
            wordShift = (wordShift + 1) % 3;
            wordCapitalizedByUser = wordShift == KeylineView.SHIFT_ONCE && prevWord != null;
            refresh();
            return;
        }
        if (shift == KeylineView.SHIFT_ONCE && dbl) setShift(KeylineView.SHIFT_LOCK);
        else if (shift != KeylineView.SHIFT_OFF) setShift(KeylineView.SHIFT_OFF);
        else setShift(KeylineView.SHIFT_ONCE);
        shiftByUser = true;
    }

    /**
     * A letter from the full keyboard. It joins the word being typed, as a letter
     * picked exactly, so the bar can offer completions and fixes; space keeps what
     * was typed. It is typed as is in password fields, after other letters or
     * digits that aren't part of a word in progress ("abc1d"), and for a capital
     * in the middle of a word ("McD").
     */
    @Override
    public void onKeyLetter(char letter) {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        boolean midWordCapital = !taps.isEmpty() && shift == KeylineView.SHIFT_ONCE;
        boolean full = taps.size() >= Decoder.MAX_TAPS; // too long to decode: the rest as is
        if (!privateField && !midWordCapital && !full && (!taps.isEmpty() || !wordCharBeforeCursor())) {
            addTap(Decoder.Tap.key(letter - 'a'));
            return;
        }
        lastCommitText = null;
        periodJustAdded = false;
        String t = String.valueOf(letter);
        boolean upper = shift != KeylineView.SHIFT_OFF;
        commitLiteral(upper ? t.toUpperCase(java.util.Locale.ROOT) : t);
    }

    /** Whether a letter, digit or apostrophe is just before the cursor. */
    private boolean wordCharBeforeCursor() {
        InputConnection ic = getCurrentInputConnection();
        CharSequence before = ic == null ? null : ic.getTextBeforeCursor(1, 0);
        if (before == null || before.length() == 0) return false;
        char c = before.charAt(0);
        return Character.isLetterOrDigit(c) || c == '\'';
    }

    @Override
    public void onEmoji(String emoji) {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        // A word in progress is finished with a space first: "word 😀".
        if (!taps.isEmpty() && currentBest() != null) commitWord(currentBest(), true);
        lastCommitText = null;
        periodJustAdded = false;
        commitLiteral(emoji);
    }

    @Override
    public void onText(String text) {
        lastOwnEdit = android.os.SystemClock.uptimeMillis();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        // In addresses, a mark never brings a space ("www.example.com", "a@b.org").
        boolean sentencePunct = !exactField && text.length() == 1 && SENTENCE_PUNCTUATION.contains(text);
        // Mid-word, sentence punctuation ends the word ("word, "); other marks join it ("well-").
        // An accented letter ("é" in "café") carries on the word as typed: it is
        // kept, not accepted and learned as a word of its own.
        boolean letter = text.codePointCount(0, text.length()) == 1 && Character.isLetter(text.codePointAt(0));
        if (!taps.isEmpty() && currentBest() != null && !letter) commitWord(currentBest(), sentencePunct);
        // "word ." becomes "word. ": punctuation goes before the space we added.
        if (sentencePunct && lastCommitText != null) {
            CharSequence before = ic.getTextBeforeCursor(1, 0);
            if (before != null && before.length() == 1 && before.charAt(0) == ' ') {
                ic.deleteSurroundingText(1, 0);
                ic.commitText(text + " ", 1);
                lastCommitText = null;
                periodJustAdded = false;
                autoCapitalize();
                refresh();
                return;
            }
        }
        lastCommitText = null;
        periodJustAdded = false;
        commitLiteral(text);
    }

    // ------------------------------------------------------------ helpers

    /**
     * Predicted next words for the word before the cursor, when the cursor follows
     * a word and a space; none otherwise.
     */
    private List<String> predictionsAtCursor(Decoder d, InputConnection ic) {
        if (d == null || ic == null) return new ArrayList<>();
        CharSequence before = ic.getTextBeforeCursor(48, 0);
        if (before == null || before.length() < 2 || before.charAt(before.length() - 1) != ' ') {
            return new ArrayList<>();
        }
        String prev = previousWordIn(before.toString());
        if (prev == null) return new ArrayList<>();
        return d.languageModel().predict(prev, MAX_PREDICTIONS);
    }

    /**
     * Learns what was accepted: one word, or two (a missed space, "of the"), the
     * second after the first.
     */
    private static boolean learnWords(LanguageModel lm, String text, String prev) {
        int space = text.indexOf(' ');
        if (space < 0) return lm.learn(text, prev);
        String first = text.substring(0, space), second = text.substring(space + 1);
        boolean a = lm.learn(first, prev);
        boolean b = lm.learn(second, first);
        return a || b;
    }

    /** Takes back {@link #learnWords}. */
    private static void unlearnWords(LanguageModel lm, String text, String prev) {
        int space = text.indexOf(' ');
        if (space < 0) {
            lm.unlearn(text, prev);
            return;
        }
        String first = text.substring(0, space);
        lm.unlearn(first, prev);
        lm.unlearn(text.substring(space + 1), first);
    }

    /** Types a predicted word and a space, as if it had been typed and accepted. */
    private void commitPrediction(String word) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        String prev = previousWord();
        String text = applyCase(word, shift) + " ";
        ic.commitText(text, 1);
        Decoder d = engine.decoder();
        boolean learned = false;
        if (learning && d != null) {
            learned = d.languageModel().learn(word, prev);
            engine.noteChange();
        }
        // Backspace straight after takes the whole word back out (no taps to reopen).
        lastCommitText = text;
        lastCommitWord = word;
        lastCommitPrev = prev;
        lastCommitTaps = new ArrayList<>();
        lastCommitShift = shift;
        lastCommitLearned = learned;
        lastCommitCorrected = false;
        lastSpaceTime = System.currentTimeMillis();
        periodJustAdded = false;
        refresh();
        autoCapitalize();
    }

    private void commitWord(String word, boolean addSpace) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        String shown = applyCase(word, wordShift);
        String text = addSpace ? shown + " " : shown;
        ic.commitText(text, 1);

        Decoder d = engine.decoder();
        boolean learned = false;
        boolean unchanged = word.equals(resumedWord);
        if (learning && d != null && !unchanged) {
            learned = learnWords(d.languageModel(), word, prevWord);
            // A name capitalized by hand mid-sentence keeps its capital from now on.
            if (wordCapitalizedByUser && wordShift == KeylineView.SHIFT_ONCE && word.indexOf(' ') < 0
                    && word.equals(word.toLowerCase(Locale.ROOT))) {
                d.languageModel().setForm(applyCase(word, KeylineView.SHIFT_ONCE));
            }
            byte[] key = LanguageModel.keyOf(word);
            if (key != null && key.length == taps.size() && !tapsRebuilt) {
                for (int i = 0; i < key.length; i++) {
                    Decoder.Tap t = taps.get(i);
                    if (!t.isExact()) d.touchModel().observe(t.x, key[i]);
                }
            }
            engine.noteChange();
        }
        if (!tapsRebuilt && !incognito) tapHistory.put(word.toLowerCase(Locale.ROOT), new ArrayList<>(taps));
        lastCommitText = addSpace ? text : null;
        lastCommitWord = word;
        lastCommitPrev = prevWord;
        lastCommitTaps = new ArrayList<>(taps);
        lastCommitShift = wordShift;
        lastCommitLearned = learned;
        lastCommitCorrected = typed != null && !word.equals(typed);
        // The space that comes with a word counts as the first of a double space.
        lastSpaceTime = addSpace ? System.currentTimeMillis() : 0;

        resetWord();
        refresh();
        autoCapitalize();
    }

    private void commitLiteral(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (!taps.isEmpty()) {
            ic.finishComposingText();
            resetWord();
        }
        ic.commitText(text, 1);
        refresh();
        autoCapitalize();
    }

    private void resetWord() {
        taps.clear();
        resumedWord = null;
        tapsRebuilt = false;
        result = null;
        prevWord = null;
        wordShift = KeylineView.SHIFT_OFF;
        wordCapitalizedByUser = false;
        shiftBeforeWord = -1;
        keepTyped = false;
    }

    /**
     * Decodes the current taps and updates the composing text and suggestion bar.
     * With no word in progress, the bar offers punctuation right after a word or
     * a sentence end, and is empty otherwise.
     */
    @Override
    public void onSuggestionLongPress(int slot) {
        boolean emojiSlot = slot < slotIsEmoji.length && slotIsEmoji[slot];
        boolean mark = slotsArePunctuation && slot >= predictionCount; // predictions can be forgotten
        if (emojiSlot || pendingForget != null || mark || slot >= slots.length
                || slots[slot].isEmpty() || view == null) {
            return;
        }
        String w = slots[slot];
        Decoder d = engine.decoder();
        if (d == null || d.languageModel().find(w) < 0) return; // not a known word: nothing to forget
        pendingForget = w;
        view.setSuggestions(new String[]{getString(R.string.forget_word, w), getString(R.string.keep_word)}, 0, 2);
    }

    private void refresh() {
        pendingForget = null; // any other input dismisses the question
        slotIsEmoji = new boolean[0]; // set again below if emoji are offered
        Decoder d = engine.decoder();
        InputConnection ic = getCurrentInputConnection();
        List<Float> marks = new ArrayList<>(taps.size());
        for (Decoder.Tap t : taps) marks.add(t.x);
        int highlight = -1;

        int visibleSlots = 3;
        typed = null;
        clipShown = false;
        if (!taps.isEmpty()) {
            slotsArePunctuation = false;
            highlight = 0;
            if (d != null) {
                result = d.decode(taps, prevWord, 6, 4);
                // Letters all picked exactly (the full keyboard, the magnifier) stay as
                // typed; the bar still offers completions and fixes.
                boolean allExact = true;
                for (Decoder.Tap t : taps) allExact &= t.isExact();
                boolean allKeys = true;
                for (Decoder.Tap t : taps) allKeys &= t.near;
                // Autocorrect: the full keyboard's letters, not a word, likely meant as one.
                Decoder.Candidate fix = autocorrect && allKeys && resumedWord == null && !keepTyped
                        ? Decoder.autocorrection(result) : null;
                String first = resumedWord != null ? resumedWord
                        : fix != null ? fix.word
                        : allExact && !result.literal.isEmpty() ? result.literal : null;
                slots = suggestionsFor(result, first);
                if (!exactField) slots = withEmoji(slots, toned(engine.emojiFor(slots[0])));
                if (fix != null) slots = typedSecond(slots, result.literal);
                typed = fix != null ? result.literal : null;
            } else {
                result = null;
                StringBuilder sb = new StringBuilder();
                for (Decoder.Tap t : taps) sb.append((char) ('a' + (t.isExact() ? t.exact : Layout.nearest(t.x))));
                slots = new String[]{sb.toString()};
            }
            // A reopened word stays exactly as written until the user changes it.
            // An autocorrected word shows as typed until space swaps it.
            if (ic != null && resumedWord == null) {
                ic.setComposingText(applyCase(typed != null ? typed : slots[0], wordShift), 1);
            }
        } else if (clipOffered()) {
            // Just copied: offered to paste, alone in the bar.
            slots = new String[]{clipPreview(clipText, clipSensitive)};
            slotsArePunctuation = true;
            predictionCount = 0;
            visibleSlots = 1;
            clipShown = true;
            clipShownText = clipText;
        } else if (periodJustAdded) {
            slots = PUNCTUATION;
            slotsArePunctuation = true;
            visibleSlots = PUNCTUATION.length;
            highlight = PERIOD_SLOT;
        } else {
            // After a word and a space: the likely next words, then (right after a
            // committed word) the punctuation marks.
            List<String> next = privateField ? new ArrayList<>() : predictionsAtCursor(d, ic);
            predictionCount = next.size();
            List<String> all = new ArrayList<>(next);
            if (lastCommitText != null) all.addAll(java.util.Arrays.asList(PUNCTUATION));
            slots = all.toArray(new String[0]);
            slotsArePunctuation = true;
            String recent = all.isEmpty() ? recentClip() : null;
            if (recent != null) {
                // Nothing else to offer: the latest copy (from the last hour), to paste.
                slots = new String[]{clipPreview(recent, false)};
                predictionCount = 0;
                clipShown = true;
                clipShownText = recent;
            }
            visibleSlots = clipShown ? 1 : next.isEmpty() ? PUNCTUATION.length : lastCommitText != null ? 5 : 3;
        }
        if (!slotsArePunctuation || periodJustAdded) predictionCount = 0;
        if (slotIsEmoji.length != slots.length) slotIsEmoji = new boolean[slots.length];
        if (view != null) {
            String[] shown = new String[slots.length];
            for (int i = 0; i < slots.length; i++) {
                shown[i] = i < predictionCount ? applyCase(slots[i], shift)
                        : slotsArePunctuation ? slots[i] : applyCase(slots[i], wordShift);
            }
            view.setSuggestions(shown, highlight, visibleSlots, clipShown ? 0 : -1);
            view.setTapMarks(marks);
        }
    }

    /**
     * The best reading first (what space types), or {@code first} if given (a
     * reopened word), then the other readings and completions by score, without
     * repeats.
     */
    /**
     * The word suggestions with emoji for the best one added: the first emoji
     * right after it, so it shows without scrolling, and the others at the end.
     * Marks which slots are emoji.
     */
    private String[] withEmoji(String[] words, String[] emoji) {
        if (emoji.length == 0 || words.length == 0) {
            slotIsEmoji = new boolean[words.length];
            return words;
        }
        List<String> out = new ArrayList<>();
        List<Boolean> isEmoji = new ArrayList<>();
        for (int i = 0; i < words.length; i++) {
            out.add(words[i]);
            isEmoji.add(false);
            if (i == 0) {
                out.add(emoji[0]);
                isEmoji.add(true);
            }
        }
        for (int i = 1; i < emoji.length; i++) {
            out.add(emoji[i]);
            isEmoji.add(true);
        }
        slotIsEmoji = new boolean[out.size()];
        for (int i = 0; i < slotIsEmoji.length; i++) slotIsEmoji[i] = isEmoji.get(i);
        return out.toArray(new String[0]);
    }

    /** The letters as typed, moved to just after the autocorrection, so a tap keeps them. */
    private String[] typedSecond(String[] in, String literal) {
        List<String> out = new ArrayList<>();
        List<Boolean> emoji = new ArrayList<>();
        for (int i = 0; i < in.length; i++) {
            if (in[i].equals(literal)) continue;
            out.add(in[i]);
            emoji.add(i < slotIsEmoji.length && slotIsEmoji[i]);
            if (i == 0) {
                out.add(literal);
                emoji.add(false);
            }
        }
        slotIsEmoji = new boolean[out.size()];
        for (int i = 0; i < slotIsEmoji.length; i++) slotIsEmoji[i] = emoji.get(i);
        return out.toArray(new String[0]);
    }

    /**
     * Whether autocorrect suits a field: prose, not addresses, passwords, filters
     * or fields asking for no suggestions (as Android's own keyboard decides).
     */
    private boolean autocorrectSuits(EditorInfo info, int cls, int variation) {
        if (cls != InputType.TYPE_CLASS_TEXT || exactField) return false;
        int flags = info.inputType;
        if ((flags & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) return false;
        if (variation == InputType.TYPE_TEXT_VARIATION_FILTER) return false;
        // Web text boxes say whether they want it.
        if (variation == InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
                && (flags & InputType.TYPE_TEXT_FLAG_AUTO_CORRECT) == 0) return false;
        return true;
    }

    /** Emoji in the user's chosen skin tone. */
    private String[] toned(String[] emoji) {
        EmojiTones tones = EmojiTones.get(this);
        String[] out = emoji.clone();
        for (int i = 0; i < out.length; i++) out[i] = tones.toned(out[i]);
        return out;
    }

    private static String[] suggestionsFor(Decoder.Result r, String first) {
        List<Decoder.Candidate> rest = new ArrayList<>();
        String best = first != null ? first : r.words.isEmpty() ? r.literal : r.words.get(0).word;
        for (int i = first != null ? 0 : 1; i < r.words.size(); i++) rest.add(r.words.get(i));
        rest.addAll(r.completions);
        rest.sort((a, b) -> Double.compare(b.score, a.score));
        List<String> out = new ArrayList<>();
        out.add(best);
        for (Decoder.Candidate c : rest) {
            if (out.size() >= MAX_SUGGESTIONS) break;
            boolean dup = false;
            for (String w : out) dup |= w.equalsIgnoreCase(c.word);
            if (!dup) out.add(c.word);
        }
        return out.toArray(new String[0]);
    }

    /** The first suggestion: what space, enter or punctuation will commit. */
    private String currentBest() {
        if (slotsArePunctuation || slots.length == 0 || slots[0].isEmpty()) return null;
        return slots[0];
    }

    /** The word before the cursor, or null at the start of a sentence. */
    private String previousWord() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return null;
        CharSequence before = ic.getTextBeforeCursor(48, 0);
        return before == null ? null : previousWordIn(before.toString());
    }

    /** The last word of {@code s}, ignoring trailing spaces; null after punctuation. */
    private static String previousWordIn(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == ' ') end--;
        int start = end;
        while (start > 0 && (Character.isLetter(s.charAt(start - 1)) || s.charAt(start - 1) == '\'')) start--;
        if (start == end) return null; // punctuation, newline or nothing: a fresh sentence
        return s.substring(start, end);
    }

    /**
     * The word is gone: shift as it was before its first letter (a capital at a
     * sentence start, say), not asked of the app, which may not have caught up
     * with the deletion yet.
     */
    private void restoreShiftBeforeWord() {
        int before = shiftBeforeWord;
        boolean byUser = byUserBeforeWord;
        resetWord();
        if (before < 0) {
            autoCapitalize();
        } else {
            shiftByUser = byUser;
            setShift(before);
        }
    }

    private void autoCapitalize() {
        if (shift == KeylineView.SHIFT_LOCK) return;
        shiftByUser = false;
        setShift(capsModeHere() ? KeylineView.SHIFT_ONCE : KeylineView.SHIFT_OFF);
    }

    /** Whether the app wants a capital at the cursor (a sentence start, say). */
    private boolean capsModeHere() {
        InputConnection ic = getCurrentInputConnection();
        EditorInfo info = getCurrentInputEditorInfo();
        return ic != null && info != null && info.inputType != InputType.TYPE_NULL
                && ic.getCursorCapsMode(info.inputType) != 0;
    }

    private void setShift(int state) {
        shift = state;
        if (view != null) view.setShift(state);
    }

    private static String applyCase(String word, int shiftState) {
        if (TextUtils.isEmpty(word)) return word;
        if (shiftState == KeylineView.SHIFT_LOCK) return word.toUpperCase(Locale.getDefault());
        if (shiftState == KeylineView.SHIFT_ONCE) {
            return word.substring(0, 1).toUpperCase(Locale.getDefault()) + word.substring(1);
        }
        return word;
    }

    private static String enterLabel(EditorInfo info) {
        if ((info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) return "⏎";
        switch (info.imeOptions & EditorInfo.IME_MASK_ACTION) {
            case EditorInfo.IME_ACTION_GO: return KeylineView.GO;
            case EditorInfo.IME_ACTION_SEARCH: return KeylineView.SEARCH;
            case EditorInfo.IME_ACTION_SEND: return KeylineView.SEND;
            case EditorInfo.IME_ACTION_NEXT: return KeylineView.NEXT;
            case EditorInfo.IME_ACTION_PREVIOUS: return KeylineView.PREVIOUS;
            case EditorInfo.IME_ACTION_DONE: return KeylineView.DONE;
            default: return "⏎";
        }
    }
}
