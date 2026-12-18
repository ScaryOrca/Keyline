package com.keyline.ime;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

import com.keyline.engine.Layout;

import java.util.ArrayList;
import java.util.List;

/**
 * The whole keyboard, drawn on one canvas. The standard layout:
 *
 * <pre>
 *   [ BEST | suggestion | suggestion … ]  scrolls sideways; while holding the strip, the magnifier
 *   [ q a z w s x e d c r f v t g b … ]  one line of letters (or the symbol grid)
 *   [ ?123  ⇧  ,  ───space───  .  ⌫  ⏎ ]
 * </pre>
 *
 * The compact layout drops the bottom row and moves its keys into the top bar:
 *
 * <pre>
 *   [⇧][?123] [ BEST | suggestion … ] [⏎][⌫]
 *   [ q a z w s x e d c r f v t g b … ]
 * </pre>
 *
 * On the strip: tap to type, hold to magnify and slide to pick an exact letter,
 * swipe left to delete a word, swipe right for space, swipe up for shift.
 *
 * The full keyboard, for web addresses, email and passwords, or a swipe up on
 * the strip (a swipe down goes back). It types exactly what is pressed:
 *
 * <pre>
 *   [ 1 2 3 4 5 6 7 8 9 0 ]
 *   [ q w e r t y u i o p ]
 *   [  a s d f g h j k l  ]
 *   [ ⇧  z x c v b n m  ⌫ ]
 *   [ ?123 ☺ , ─space─ . ⏎ ]
 * </pre>
 *
 * The number pad, for number, phone and date fields:
 *
 * <pre>
 *   [ 1 ][ 2 ][ 3 ][ - ]
 *   [ 4 ][ 5 ][ 6 ][ ␣ ]
 *   [ 7 ][ 8 ][ 9 ][ ⌫ ]
 *   [?123][ 0 ][ . ][ ⏎ ]
 * </pre>
 *
 * The emoji panel, opened from the last option of the magnifier's marks row:
 *
 * <pre>
 *   [ recent | smileys | people | … ]  tabs
 *   [ grid of emoji ]                  scrolls up and down
 *   [ ABC | ───space─── | ⌫ ]
 * </pre>
 */
public final class KeylineView extends View {

    public interface Listener {
        /** A tap on the strip at {@code x}, in key widths (0 to {@link Layout#WIDTH}). */
        void onLetterTap(float x);

        void onExactLetter(int letter);

        void onSuggestion(int slot);

        /** A suggestion held down: offer to forget it. */
        void onSuggestionLongPress(int slot);

        void onSpace();

        void onSpaceLongPress();

        void onBackspace();

        void onDeleteWord();

        void onEnter();

        void onShift();

        void onText(String text);

        /** An emoji picked in the emoji panel. */
        void onEmoji(String emoji);

        /** A letter key on the full keyboard, typed exactly, in the case shift gives. */
        void onKeyLetter(char letter);

        /** Space held, then slid: the cursor one character left (-1) or right (1). */
        void onCursor(int dir);

        /** The finger that was moving the cursor let go. */
        void onCursorDone();

        /** Text from the clipboard, to paste. */
        void onPaste(String text);
    }

    /** The keyboard a field starts on; symbols and emoji open over it, and return to it. */
    public static final int BASE_STRIP = 0;
    public static final int BASE_FULL = 1;
    public static final int BASE_NUMBER = 2;

    private static final String NUMBER_ROW = "1234567890", TOP_ROW = "qwertyuiop";
    private static final String[] FULL_ROWS = {NUMBER_ROW, TOP_ROW, "asdfghjkl", "zxcvbnm"};
    private static final String[] LETTER_ROWS = {TOP_ROW, "asdfghjkl", "zxcvbnm"};
    private static final long FULL_ANIMATION_MS = 200;

    public static final int SHIFT_OFF = 0;
    public static final int SHIFT_ONCE = 1;
    public static final int SHIFT_LOCK = 2;

    /**
     * Symbols, on two pages as Gboard has them. Each page's last row sits between
     * the key to the other page and backspace.
     */
    private static final String[][][] SYMBOL_PAGES = {{
            {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"},
            {"@", "#", "$", "_", "&", "-", "+", "(", ")", "/"},
            {"*", "\"", "'", ":", ";", "!", "?"},
    }, {
            {"~", "`", "|", "•", "√", "π", "÷", "×", "¶", "∆"},
            {"£", "¢", "€", "¥", "^", "°", "=", "{", "}", "\\"},
            {"%", "©", "®", "™", "✓", "[", "]"},
    }};
    /** The second page's bottom row has these where the first has , and . */
    private static final String[] SYMBOL_PAGE_2_ENDS = {"<", ">"};

    /** Swaps between the two pages of symbols. */
    private static final String PAGE = "page";
    private static final String MODE = "mode", SHIFT = "shift", SPACE = "space", DEL = "del", ENTER = "enter";
    /** Back to letters from the emoji panel. */
    private static final String LETTERS = "letters";
    /** Opens the emoji panel, on the full keyboard. */
    private static final String EMOJI_KEY = "emoji";
    /** In emoji search: show the results in the panel's grid. */
    private static final String SEARCH_GO = "search";
    /** The enter label that means search, drawn as an icon. */
    public static final String SEARCH = "⌕";
    /** The enter labels for the other actions, each drawn as an icon, as on Gboard. */
    public static final String GO = "→", SEND = "➤", NEXT = "→|", PREVIOUS = "|←", DONE = "✓";

    private static final int MAGNIFIER_SLOTS = 9;
    /** The last mark opens the emoji panel instead of typing. */
    private static final String EMOJI_MARK = "☺\uFE0E";
    /** The strip's way to emoji, last in its row of marks: a filled star, as Minuum had. */
    private static final String EMOJI_STAR = "★";
    /**
     * The magnifier's second row: one number or mark above each letter, in strip
     * order, so the part of the strip held shows the marks near it. The rest
     * are behind ?123.
     */
    private static final String[] MARKS = {
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", ".", ",", "?",
            "!", "'", "\"", ":", ";", "@", "#", "&", "(", ")", "-", "/", EMOJI_STAR,
    };
    private static final int ROW_LETTERS = 0;
    private static final int ROW_MARKS = 1;
    private static final long LONG_PRESS_MS = 300;
    private static final long SPACE_LONG_PRESS_MS = 600;
    private static final long SUGGESTION_LONG_PRESS_MS = 500;
    /** Holding a key this long opens its accents; an emoji, its skin tones. */
    private static final long CHOICES_MS = 350;

    /** What holding a key offers, after the key itself: accents, and a few symbols' kin. */
    private static final java.util.Map<String, String[]> ALTERNATES = new java.util.HashMap<>();

    static {
        String[][] table = {
                {"a", "á à â ä ã å æ ā"}, {"c", "ç ć č"}, {"e", "é è ê ë ē ė ę"},
                {"i", "í ì î ï ī į"}, {"l", "ł"}, {"n", "ñ ń"}, {"o", "ó ò ô ö õ ø œ ō"},
                {"s", "ß ś š"}, {"u", "ú ù û ü ū"}, {"y", "ý ÿ"}, {"z", "ž ź ż"},
                {"$", "€ £ ¥ ¢ ₹"}, {"-", "– — •"}, {"\"", "“ ” „ « »"}, {"'", "‘ ’ ‚ ‹ ›"},
                {"?", "¿"}, {"!", "¡"}, {".", "…"}, {"0", "°"}, {"%", "‰"}, {"*", "• †"},
                {"+", "±"}, {"=", "≠ ≈"}, {"<", "≤ «"}, {">", "≥ »"}, {"/", "÷"},
                {"1", "¹ ½ ¼"}, {"2", "²"}, {"3", "³ ¾"}, {"&", "§ ¶"},
        };
        for (String[] row : table) ALTERNATES.put(row[0], row[1].split(" "));
    }
    private static final long REPEAT_START_MS = 400;
    private static final long REPEAT_MS = 50;
    private static final long DOUBLE_TAP_MS = 350;
    /** Holding a left swipe keeps deleting words: first after this, */
    private static final long WORD_REPEAT_START_MS = 500;
    /** then this often, each gap shorter than the last by this factor, */
    private static final long WORD_REPEAT_MS = 300;
    private static final float WORD_REPEAT_SPEEDUP = 0.85f;
    /** down to this. */
    private static final long WORD_REPEAT_MIN_MS = 110;

    private enum Region { SUGGESTIONS, STRIP, KEY, EMOJI_TABS, EMOJI_GRID, SEARCH_BAR, SEARCH_RESULTS, CLIP_BAR, NONE }

    /** How a key is drawn. */
    private enum Style {
        /** A character key: the key colour. */
        PLAIN,
        /** A control key: the secondary key colour. */
        CONTROL,
        /** The enter key: the accent colour. */
        ACCENT,
        /** A symbol in the grid: no background, and a preview above it while pressed. */
        BARE
    }

    /** A key laid out on the keyboard: an action, or text to type. */
    private static final class Key {
        final String action;
        final String text;
        final Style style;
        final RectF rect = new RectF();
        /** A control key drawn without a box (on the full keyboard): just its icon, lit while pressed. */
        boolean flat;

        Key(String action, String text, Style style) {
            this.action = action;
            this.text = text;
            this.style = style;
        }
    }

    /** One finger on the keyboard. */
    private static final class Pointer {
        Region region;
        Key key;
        float downX, downY, x, y;
        boolean magnifying, cancelled;
        /** A left swipe on the strip has started deleting words. */
        boolean deletingWords;
        /** A finger that went down on a key and moved off into a swipe: no key press. */
        boolean swiping;
        /** A drag along the suggestion bar, and where its scroll started. */
        boolean scrolling;
        /** A sideways drag on the emoji grid, to the next or previous tab. */
        boolean paging;
        long downAt;
        /** Space held, then slid: moving the cursor, from {@code cursorX} on. */
        boolean cursoring;
        float cursorX;
        float scrollStart;
        int magnifierCentre;
        /** The swipe guide's strength: it shows once the finger heads up, then stays. */
        float guide;
        /** For each of the guide's swipes: how lit its circle is, and how far along its line the cyan is. */
        final float[] guideLit = new float[4], guideRun = new float[4];
        long guideAt;
        /** It went far enough for a swipe, so letting go back where it started types nothing. */
        boolean strayed;
        Runnable longPress;
        Runnable wordRepeat;
    }

    private final float density;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    /** Scratch paths for cutting a shape out of another (the backspace's cross). */
    private final Path cut = new Path(), cutOutline = new Path();
    private final RectF rect = new RectF();
    private final SparseArray<Pointer> pointers = new SparseArray<>();
    /** The bundled font (variable): regular for keys and suggestions, bolder for the best one, light for letters. */
    private final Typeface regular, medium, light;
    private final Paint fade = new Paint();
    private final OverScroller scroller;
    private final int touchSlop;
    private VelocityTracker velocity;

    /** Background, the letter strip, the suggestion bar, character keys and space, other keys. */
    private final int colBackground, colStrip, colBar, colKey, colKeyAlt;
    /** Text, secondary text, and the letters on the strip. */
    private final int colText, colTextDim, colLetters;
    /** The strip's letters by QWERTY row: light at the top, toward the accent at the bottom. */
    private final int[] colRows = new int[3];
    /** The accent (tap marks, the picked letter) and text on it; the enter key and its icon. */
    private final int colAccent, colAccentText, colEnter, colEnterText;
    /** Best suggestion and shift when on, and their text; the band under a finger on the strip. */
    private final int colTonal, colTonalText;
    /** The full and symbol keyboards' row bands, alternating. */
    private final int colBandDark, colBandLight;
    /** The key popup: a lighter key colour, with the letter in the accent. */
    private final int colPreview, colPreviewText;
    /** The key popup's key, the finger that pressed it, and when it went down and up (0: held). */
    private Key previewKey;
    private Pointer previewOwner;
    private long previewDown, previewUp;
    /**
     * A row of choices a finger holds open: a key's accents, or an emoji's skin
     * tones. The finger slides along it and lets go on one.
     */
    private String[] choices;
    private int choice;
    private Pointer choiceOwner;
    private boolean choiceIsKey;
    /** Where the held key itself is in a key's choices (after its digit, on the top row). */
    private int choiceKeyAt;
    private final RectF choiceAnchor = new RectF();
    private float choiceLeft, choiceCell;

    /** An incognito field: emoji used here aren't added to recent, nor a tone picked saved. */
    private boolean incognito;

    /** Softens the popup's corners a little. */
    private CornerPathEffect previewCorners;
    private static final long PREVIEW_GROW_MS = 30, PREVIEW_LINGER_MS = 25, PREVIEW_FADE_MS = 45;
    private final float suggestionHeight, stripHeight, symbolRowHeight, fnHeight, barKeyWidth;
    /** Rows of the full keyboard and of the number pad. */
    private final float fullRowHeight, numberRowHeight;
    /** The emoji grid: its height, and the smallest a cell may be. */
    private final float emojiCell;
    private final float swipeThreshold, gap;
    /** Finger travel per magnifier option, near where the hold began. */
    private final float magnifierStep;

    /** Height of the system navigation area (gesture pill or buttons) under the keyboard. */
    private int bottomInset;
    /**
     * A see-through band on top of the view, above the keyboard itself, where the
     * magnifier's marks row is drawn. The service keeps the app laid out as if it
     * weren't there, and lets touches through it. Everything else is drawn and
     * measured from the keyboard's top, below it.
     */
    private final int overlay;

    private Listener listener;
    private int base = BASE_STRIP;
    /** On the full keyboard: the key left of space (a comma, or / or @ to suit the field). */
    private String altKey = ",";
    /** On the number pad: the key top right (- or, for phones, +). */
    private String numberKey = "-";
    /**
     * The slide between the strip and the full keyboard: its progress (0 is the
     * strip, 1 the full keyboard) and where it is going. While it runs the view is
     * as tall as the full keyboard, the app stays laid out for the strip, and both
     * are drawn, cross-fading, anchored to the moving top edge.
     */
    private ValueAnimator slide;
    private float slideProgress;
    /** Mid-slide: pictures of the keyboard before and after, and their heights. */
    private Bitmap slideFrom, slideTo;
    private float slideFromH, slideToH;
    private boolean symbols;
    /** Which page of symbols is showing: 0 or 1. */
    private int symbolPage;
    /** The full keyboard's number row; off, the top row's digits are a hold away. */
    private boolean numberRow;
    /** The full keyboard without its comma key, which the suggestion bar offers. */
    private boolean hideComma;
    private boolean compact;
    /** Enter is an up-right swipe on the strip, and has no key in the compact top bar. */
    private boolean enterGesture;
    /** While a finger moves on the strip, show where each swipe goes. */
    private boolean swipeGuide = true;
    private int shift = SHIFT_OFF;
    private String[] suggestions = new String[0];
    private int highlighted = -1;
    /** Narrowest a suggestion may be: the bar's width over this. */
    private int suggestionSlots = 3;
    /** Each suggestion's span along the scrolling bar, from its start. */
    private float[] slotLeft = new float[0], slotRight = new float[0];
    private float suggestionWidth, suggestionScroll;
    private final List<Float> tapMarks = new ArrayList<>();
    /** Set while drawing if anything is still moving, to ask for another frame. */
    private boolean animating;
    private String enterLabel = "⏎";

    /** The emoji panel replaces the strip and the bars; its contents load on first open. */
    private boolean emoji;
    private EmojiData emojiData;
    private int emojiTab = -1;
    /** The open tab's emoji, fixed while it's open so recent doesn't reorder under the finger. */
    private String[] emojiItems = new String[0];
    private int emojiColumns = 8;
    private float emojiScroll;
    private final OverScroller emojiScroller;
    private final RectF emojiTabsArea = new RectF();
    /**
     * Emoji search, opened from the magnifier on the emoji tabs: the query on top,
     * the emoji found in a row under it (recent ones before anything is typed),
     * and letter keys to type with. What's typed goes into the query, not the app.
     */
    private boolean emojiSearch;
    /** The panel's grid holds the results of the search in the query, not a tab. */
    private boolean searchShown;
    /**
     * The emoji grid dragged sideways toward a neighbouring tab, by this much;
     * and, let go, settling from {@code pageFrom} to {@code pageTo} since
     * {@code pageAt} (-1 when not), with the neighbours' emoji ready.
     */
    private float pageOffset, pageFrom, pageTo;
    private long pageAt = -1;
    private String[] pagePrev, pageNext;
    /** The emoji just tapped, shrinking back to size, and since when. */
    private int popIndex = -1;
    private long popAt;
    private static final long PAGE_MS = 220;
    private final StringBuilder searchQuery = new StringBuilder();
    private String[] searchResults = new String[0];
    private float resultsScroll;
    private final OverScroller resultsScroller;
    private final RectF searchBarArea = new RectF(), resultsArea = new RectF();
    /**
     * The clipboard: its history, the panel listing it (in the emoji panel's
     * place), what it lists, and the symbols bar with the latest copy.
     */
    private ClipHistory clipHistory;
    private boolean clipPanel;
    private List<ClipHistory.Item> clipItems = new ArrayList<>();
    private final RectF clipBarArea = new RectF();
    /** The item whose pin-or-delete choices are open, or null. */
    private ClipHistory.Item choiceClip;
    /** The suggestion that is the clipboard's copy, drawn with its icon, or -1. */
    private int clipSlot = -1;
    private final RectF emojiGridArea = new RectF();

    private final List<Key> keys = new ArrayList<>();
    private final RectF suggestionArea = new RectF();
    private final RectF stripArea = new RectF();

    private Pointer magnifier;
    private int magnifierChoice = -1;
    /** Which magnifier row the finger is on: letters, or the marks above them. */
    private int magnifierRow = ROW_LETTERS;
    private int magnifierRank = -1;
    private Runnable repeat;
    private long lastShiftTap;

    public KeylineView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (night) {
            // After the original Minuum: neutral greys, a lighter suggestion bar with darker
            // keys at its ends, a near-black strip and pale cyan letters.
            colBackground = 0xFF0E0F0F;
            colStrip = colBackground;
            colBar = 0xFF323232;
            colKey = 0xFF2E302F;
            colKeyAlt = 0xFF1B1C1B;
            colText = 0xFFECEEED;
            colTextDim = 0xFFC4C6C5;
            colLetters = 0xFFCFEAF0;
            colAccent = 0xFF7FD4E6;
            colAccentText = 0xFF0F1110;
            colEnter = colKeyAlt;
            colEnterText = colAccent;
            colTonal = 0xFF5D5F5E;
            colTonalText = 0xFFFFFFFF;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Light, in Material You colours from the user's wallpaper theme.
            colBackground = color(android.R.color.system_neutral2_50);
            colKey = color(android.R.color.system_neutral1_10);
            colStrip = colKey;
            colBar = colBackground;
            colKeyAlt = color(android.R.color.system_neutral2_100);
            colText = color(android.R.color.system_neutral1_900);
            colTextDim = color(android.R.color.system_neutral2_600);
            colLetters = colText;
            colAccent = color(android.R.color.system_accent1_600);
            colAccentText = color(android.R.color.system_accent1_0);
            colEnter = colAccent;
            colEnterText = colAccentText;
            colTonal = color(android.R.color.system_accent2_100);
            colTonalText = color(android.R.color.system_accent2_900);
        } else {
            colBackground = 0xFFEDF0F5;
            colKey = 0xFFFFFFFF;
            colStrip = colKey;
            colBar = colBackground;
            colKeyAlt = 0xFFDDE2EA;
            colText = 0xFF1A1C20;
            colTextDim = 0xFF5D6370;
            colLetters = colText;
            colAccent = 0xFF3466D0;
            colAccentText = 0xFFFFFFFF;
            colEnter = colAccent;
            colEnterText = colAccentText;
            colTonal = 0xFFD8E2F8;
            colTonalText = 0xFF0F1B33;
        }
        previewCorners = new CornerPathEffect(dp(3));
        // Just off the background: a step, and two steps, toward the text.
        colBandDark = blend(colBackground, colText, 0.03f);
        colBandLight = blend(colBackground, colText, 0.07f);
        int top = blend(colLetters, colText, 0.6f);
        colRows[0] = top;
        colRows[1] = blend(top, colAccent, 0.35f);
        colRows[2] = blend(top, colAccent, 0.7f);
        colPreview = blend(colKey, colText, 0.14f);
        colPreviewText = colText;
        suggestionHeight = dp(44);
        stripHeight = dp(76);
        fnHeight = dp(54);
        barKeyWidth = dp(50);
        fullRowHeight = dp(55);
        // The same as the letters', so symbols are as tall as the full keyboard.
        symbolRowHeight = fullRowHeight;
        numberRowHeight = dp(56);
        emojiCell = dp(50);
        swipeThreshold = dp(36);
        magnifierStep = dp(38);
        overlay = (int) suggestionHeight;
        gap = dp(5);
        scroller = new OverScroller(context);
        emojiScroller = new OverScroller(context);
        resultsScroller = new OverScroller(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1.6f));
        stroke.setStrokeCap(Paint.Cap.SQUARE);
        stroke.setStrokeJoin(Paint.Join.MITER);
        // Host Grotesk reads heavy, so a step lighter than usual.
        regular = font(context, 400, "sans-serif");
        medium = font(context, 600, "sans-serif-medium");
        light = font(context, 350, "sans-serif");
        paint.setTypeface(regular);
        setHapticFeedbackEnabled(true);

        // Keep the keys clear of the gesture pill or navigation buttons.
        setOnApplyWindowInsetsListener((v, insets) -> {
            int b;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Whichever is taller: the navigation bar, or its buttons (the keyboard
                // switcher and back), which some phones report separately.
                b = Math.max(insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                        insets.getInsets(WindowInsets.Type.tappableElement()).bottom);
            } else {
                b = insets.getSystemWindowInsetBottom();
            }
            if (b != bottomInset) {
                bottomInset = b;
                requestLayout();
            }
            return insets;
        });
    }

    private int color(int res) {
        return getContext().getColor(res);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        requestApplyInsets();
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /**
     * The keyboard to show, at once (no slide): {@link #BASE_STRIP}, {@link #BASE_FULL} or
     * {@link #BASE_NUMBER}. Closes symbols and emoji.
     */
    public void setBase(int b) {
        if (slide != null) slide.cancel();
        base = b;
        symbols = false;
        emoji = false;
        emojiSearch = false;
        searchShown = false;
        clipPanel = false;
        relayout();
    }

    /** The full keyboard's key left of space, and the number pad's top-right key. */
    public void setFieldKeys(String alt, String number) {
        if (alt.equals(altKey) && number.equals(numberKey)) return;
        altKey = alt;
        numberKey = number;
        relayout();
    }

    /** Slides between the strip and the full keyboard. */
    private void slideTo(boolean full) {
        if (slide != null || symbols || emoji) return;
        if (full == (base == BASE_FULL) || base == BASE_NUMBER) return;
        animateChange(() -> {
            base = full ? BASE_FULL : BASE_STRIP;
            relayout();
        });
    }

    /**
     * Opens or closes symbols. From the strip it slides to the new height; from
     * the full keyboard, the same height, it just switches.
     */
    private void slideSymbols(boolean on) {
        animateChange(() -> setSymbols(on));
    }

    /** Opens or closes the emoji panel, sliding to the new height. */
    private void slideEmoji(boolean on) {
        animateChange(() -> setEmoji(on));
    }

    /**
     * Makes a change of keyboard, then slides to it: the top edge moves from the
     * old height to the new one while the old keyboard fades into the new. Both
     * are drawn from pictures taken before and after, and touches wait for the end.
     */
    private void animateChange(Runnable change) {
        int w = getWidth();
        if (w == 0 || slide != null || !isAttachedToWindow()) {
            change.run();
            return;
        }
        cancelAllPointers();
        float fromH = contentHeight();
        Bitmap from = snapshot(w, fromH);
        change.run();
        layoutKeys(w);
        float toH = contentHeight();
        if (from == null) return; // no picture to slide from: just the change
        if (Math.abs(toH - fromH) < 1f) {
            // The same height (the full keyboard, its symbols, emoji): just switch.
            from.recycle();
            invalidate();
            return;
        }
        slideFrom = from;
        slideTo = snapshot(w, toH);
        slideFromH = fromH;
        slideToH = toH;
        slideProgress = 0f;
        slide = ValueAnimator.ofFloat(0f, 1f);
        slide.setDuration(FULL_ANIMATION_MS);
        slide.setInterpolator(new DecelerateInterpolator(1.5f));
        slide.addUpdateListener(a -> {
            slideProgress = (float) a.getAnimatedValue();
            invalidate();
        });
        slide.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                slide = null;
                if (slideFrom != null) slideFrom.recycle();
                if (slideTo != null) slideTo.recycle();
                slideFrom = slideTo = null;
                relayout();
            }
        });
        requestLayout(); // as tall as the taller of the two for the slide
        slide.start();
    }

    /** A picture of the keyboard as it is now, {@code h} tall, or null if it can't be made. */
    private Bitmap snapshot(int w, float h) {
        try {
            Bitmap b = Bitmap.createBitmap(w, Math.max(1, (int) Math.ceil(h)), Bitmap.Config.ARGB_8888);
            drawKeyboard(new Canvas(b));
            return b;
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    /** Height kept for the app below the band while sliding: the smaller of the two. */
    private float stableContentHeight() {
        return slide != null ? Math.min(slideFromH, slideToH) : contentHeight();
    }

    /**
     * Where the app's area ends, from the view's top: below the see-through band
     * and, while sliding, the room the full keyboard is growing or shrinking in.
     */
    public int insetTop() {
        // From the view's actual height, which may lag a requested change by a frame.
        return Math.max(overlay, getHeight() - bottomInset - (int) stableContentHeight());
    }

    private void cancelAllPointers() {
        clearPreview();
        closeChoices();
        for (int i = 0; i < pointers.size(); i++) {
            cancelTimers(pointers.valueAt(i));
            stopWordRepeat(pointers.valueAt(i));
            pointers.valueAt(i).cancelled = true;
        }
        magnifier = null;
        magnifierChoice = -1;
        magnifierRank = -1;
        magnifierRow = ROW_LETTERS;
    }

    public void setSymbols(boolean on) {
        if (symbols == on && !emoji) return;
        symbols = on;
        symbolPage = 0;
        emoji = false;
        emojiSearch = false;
        searchShown = false;
        clipPanel = false;
        relayout();
    }

    /** Opens or closes the emoji panel, which opens on recent, or smileys if none yet. */
    public void setEmoji(boolean on) {
        if (emoji == on) return;
        emoji = on;
        emojiSearch = false;
        searchShown = false;
        clipPanel = false;
        if (on) {
            if (emojiData == null) emojiData = EmojiData.load(getContext());
            selectEmojiTab(emojiData.items(getContext(), 0).length > 0 ? 0 : 1);
        }
        relayout();
    }

    private void selectEmojiTab(int tab) {
        emojiTab = Math.max(0, Math.min(emojiData.tabs() - 1, tab));
        emojiItems = emojiData.items(getContext(), emojiTab);
        emojiScroll = 0;
        emojiScroller.forceFinished(true);
        invalidate();
    }

    private float maxEmojiScroll() {
        if (clipPanel) return Math.max(0, clipItems.size() * clipRowHeight() - emojiGridArea.height());
        int rows = (emojiItems.length + emojiColumns - 1) / emojiColumns;
        return Math.max(0, rows * emojiRowHeight() - emojiGridArea.height());
    }

    /**
     * How much taller the emoji panel is than the full keyboard: a bar's height,
     * for nearly five rows of emoji, and as tall as emoji search (which has a
     * bar more), so going between them moves nothing.
     */
    private float emojiExtra() {
        return suggestionHeight;
    }

    /** A little under the cell width, so a part of the next row shows: there's more below. */
    private float emojiRowHeight() {
        return dp(48);
    }

    /** Swipe up and to the right on the strip for enter; hides compact's enter key. */
    public void setEnterGesture(boolean on) {
        if (enterGesture == on) return;
        enterGesture = on;
        relayout();
    }

    public void setSwipeGuide(boolean on) {
        swipeGuide = on;
        invalidate();
    }

    /** Compact: no bottom row; shift, ?123, enter and backspace move into the top bar. */
    public void setCompact(boolean on) {
        if (compact == on) return;
        compact = on;
        relayout();
    }

    public void setShift(int state) {
        shift = state;
        invalidate();
    }

    /**
     * What the suggestion bar shows, left to right; empty strings are skipped.
     * {@code highlight} is the item drawn boxed and bold (what space will type),
     * or -1. Items are as wide as their text, but at least the bar's width over
     * {@code slots}; past the bar's width, it scrolls.
     */
    public void setSuggestions(String[] items, int highlight, int slots) {
        setSuggestions(items, highlight, slots, -1);
    }

    /** As above; the item at {@code clip} (or none, -1) is a copy to paste, shown with an icon. */
    public void setSuggestions(String[] items, int highlight, int slots, int clip) {
        clipSlot = clip;
        suggestions = items.clone();
        highlighted = highlight;
        suggestionSlots = Math.max(1, slots);
        suggestionScroll = 0;
        scroller.forceFinished(true);
        layoutSuggestions();
        invalidate();
    }

    private void layoutSuggestions() {
        int n = suggestions.length;
        slotLeft = new float[n];
        slotRight = new float[n];
        float area = suggestionArea.width();
        if (area <= 0) return;
        paint.setTextSize(sp(17));
        float[] text = new float[n];
        for (int i = 0; i < n; i++) {
            String t = suggestions[i];
            if (t == null || t.isEmpty()) continue;
            paint.setTypeface(i == highlighted ? medium : regular);
            text[i] = paint.measureText(t) + dp(28) + (i == clipSlot ? dp(26) : 0);
        }
        paint.setTypeface(regular);
        float[] widths = new float[n];
        float total = slotWidths(text, area / suggestionSlots, widths);
        // Share out any room left, so a short list still fills the bar.
        int shown = 0;
        for (float w : widths) if (w > 0) shown++;
        float extra = total < area && shown > 0 ? (area - total) / shown : 0;
        float x = 0;
        for (int i = 0; i < n; i++) {
            slotLeft[i] = x;
            if (widths[i] > 0) x += widths[i] + extra;
            slotRight[i] = x;
        }
        suggestionWidth = x;
    }

    /** Each item's width, at least {@code min}, into {@code out}; returns their total. */
    private static float slotWidths(float[] text, float min, float[] out) {
        float total = 0;
        for (int i = 0; i < text.length; i++) {
            out[i] = text[i] > 0 ? Math.max(min, text[i]) : 0;
            total += out[i];
        }
        return total;
    }

    /** The suggestion under screen x, or -1. */
    private int suggestionAt(float screenX) {
        float x = screenX - suggestionArea.left + suggestionScroll;
        for (int i = 0; i < suggestions.length; i++) {
            if (x >= slotLeft[i] && x < slotRight[i] && !suggestions[i].isEmpty()) return i;
        }
        return -1;
    }

    private float maxScroll() {
        return Math.max(0, suggestionWidth - suggestionArea.width());
    }

    /** Positions of the current word's taps, in key widths, to mark them on the strip. */
    public void setTapMarks(List<Float> xs) {
        tapMarks.clear();
        tapMarks.addAll(xs);
        invalidate();
    }

    /** {@code t} of {@code length} milliseconds as 0 to 1, noting a frame is wanted until 1. */
    private float progress(long t, long length) {
        if (t < length) animating = true;
        return t <= 0 ? 0f : Math.min(1f, t / (float) length);
    }

    /** Whether the field is incognito: nothing used in it is remembered. */
    public void setIncognito(boolean on) {
        incognito = on;
    }

    public void setEnterLabel(String label) {
        enterLabel = label;
        invalidate();
    }

    /** Height of the see-through band at the top of the view, above the keyboard. */
    public int overlayHeight() {
        return overlay;
    }

    /** The bar colour for the navigation area, so it blends with the keyboard. */
    public int backgroundColour() {
        return colBackground;
    }

    // ---------------------------------------------------------------- layout

    private void relayout() {
        requestLayout();
        if (getWidth() > 0) layoutKeys(getWidth());
        invalidate();
    }

    /** Height of the keyboard itself, without the navigation area under it. */
    private float contentHeight() {
        // The bottom row keeps the same margin above the navigation area as the standard one.
        if (slide != null) return Math.max(slideFromH, slideToH);
        if (emoji && emojiSearch) {
            return 2 * suggestionHeight + LETTER_ROWS.length * fullRowHeight + fnHeight + gap;
        }
        if (emoji) return fullContentHeight() + emojiExtra(); // a little taller, for more emoji
        if (base == BASE_FULL && !symbols) return fullContentHeight();
        if (symbols) return suggestionHeight + SYMBOL_PAGES[0].length * symbolRowHeight + fnHeight + gap;
        if (base == BASE_NUMBER) return 4 * numberRowHeight + gap;
        return stripContentHeight();
    }

    private float fullContentHeight() {
        return suggestionHeight + fullRows().length * fullRowHeight + fnHeight + gap;
    }

    /** The strip keyboard. */
    private float stripContentHeight() {
        return suggestionHeight + stripHeight() + (compact ? 0 : fnHeight) + gap;
    }

    /**
     * The strip's height. Compact's is shorter: the letters sit in one narrow
     * band, and with no bottom row the whole keyboard can be smaller.
     */
    private float stripHeight() {
        return compact ? dp(68) : stripHeight;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(w, overlay + (int) contentHeight() + bottomInset);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutKeys(w);
    }

    /** Places every key, the suggestion area and the strip for width {@code w}. */
    private void layoutKeys(int w) {
        keys.clear();
        clearPreview(); // its key is gone
        closeChoices();
        float top = suggestionHeight;
        emojiTabsArea.setEmpty();
        emojiGridArea.setEmpty();
        searchBarArea.setEmpty();
        resultsArea.setEmpty();
        clipBarArea.setEmpty();
        if (emoji) {
            if (emojiSearch) layoutEmojiSearch(w);
            else layoutEmoji(w);
            return;
        }
        if (symbols || base != BASE_STRIP) {
            suggestionArea.setEmpty();
            stripArea.setEmpty();
            if (symbols) {
                layoutSymbols(w);
                return;
            }
            if (base == BASE_FULL) {
                layoutFull(keys, w);
                suggestionArea.set(0, 0, w, suggestionHeight);
                layoutSuggestions();
            } else {
                layoutNumber(w);
            }
            return;
        }

        // Top bar.
        if (compact) {
            // Edge to edge and flush: no background shows between them or around them.
            float t = 0, b = suggestionHeight;
            // Shift and backspace, alike, at either end. Symbols are on the full keyboard
            // (swipe up), and numbers and punctuation in the hold-and-slide-up row.
            addKey(SHIFT, null, Style.CONTROL, 0, t, barKeyWidth, b);
            float right = w - barKeyWidth; // left edge of the keys on the right
            if (!enterGesture) {
                right -= barKeyWidth;
                addKey(ENTER, null, Style.ACCENT, right, t, right + barKeyWidth, b);
            }
            addKey(DEL, null, Style.CONTROL, w - barKeyWidth, t, w, b);
            suggestionArea.set(barKeyWidth, 0, right, suggestionHeight);
        } else {
            suggestionArea.set(0, 0, w, suggestionHeight);
        }

        // Middle: the strip. The full width; in compact it also runs to the bottom, so
        // it reads as the keyboard itself rather than a box inside it.
        float middleBottom = top + stripHeight();
        stripArea.set(0, top, w, middleBottom - (compact ? 0 : gap));

        // Bottom row.
        if (!compact) {
            String[] ids = {MODE, SHIFT, ",", SPACE, ".", DEL, ENTER};
            float[] weights = {1.3f, 1.1f, 0.9f, 4.2f, 0.9f, 1.3f, 1.3f};
            float total = 0;
            for (float f : weights) total += f;
            float unit = (w - gap) / total;
            float left = gap;
            for (int k = 0; k < ids.length; k++) {
                String id = ids[k];
                boolean text = id.length() == 1;
                Style style = id.equals(ENTER) ? Style.ACCENT
                        : (text || id.equals(SPACE)) ? Style.PLAIN : Style.CONTROL;
                float right = left + weights[k] * unit;
                addKey(text ? null : id, text ? id : null, style, left, middleBottom, right - gap, middleBottom + fnHeight - gap);
                left = right;
            }
        }
        layoutSuggestions();
    }

    /**
     * The symbol keyboard, laid out like the full one but with no suggestion bar
     * or shift: rows of symbols, backspace at the end of the last, and a bottom
     * row with the way back at the left and enter at the right.
     */
    private void layoutSymbols(int w) {
        String[][] page = SYMBOL_PAGES[symbolPage];
        float cell = w / 10f, rh = symbolRowHeight;
        clipBarArea.set(0, 0, w, suggestionHeight); // the clipboard, in the suggestion bar's place
        // Below an empty suggestion bar, so the keys sit where the letters' do.
        for (int r = 0; r < page.length; r++) {
            String[] row = page[r];
            float y = suggestionHeight + r * rh;
            if (r == page.length - 1) {
                // The other page's key and backspace, where shift and backspace are on letters.
                float side = 1.5f * cell, kw = (w - 2 * side) / row.length;
                keys.add(key(PAGE, null, Style.CONTROL, gap, y + gap, side - gap, y + rh));
                for (int i = 0; i < row.length; i++) {
                    float l = side + i * kw;
                    keys.add(key(null, row[i], Style.BARE, l, y + gap, l + kw, y + rh));
                }
                keys.add(key(DEL, null, Style.CONTROL, w - side + gap, y + gap, w - gap, y + rh));
            } else {
                for (int i = 0; i < row.length; i++) {
                    keys.add(key(null, row[i], Style.BARE, i * cell, y + gap, (i + 1) * cell, y + rh));
                }
            }
        }
        float y = suggestionHeight + page.length * rh + gap;
        if (symbolPage == 0) addBottomRow(keys, w, y, ",", ".");
        else addBottomRow(keys, w, y, SYMBOL_PAGE_2_ENDS[0], SYMBOL_PAGE_2_ENDS[1]);
    }

    /**
     * The full and symbol keyboards' bottom row: the mode key, emoji, a field key,
     * space, period and enter.
     */
    private void addBottomRow(List<Key> into, int w, float y, String alt, String end) {
        String[] ids = {MODE, alt, EMOJI_KEY, SPACE, end, ENTER};
        float[] weights = {1.5f, 1f, 1f, 4f, 1f, 1.5f};
        if (alt == null) {
            // No comma: space takes its room, and the row balances (?123 ☺ | . ⏎).
            ids = new String[]{MODE, EMOJI_KEY, SPACE, end, ENTER};
            weights = new float[]{1.5f, 1f, 5f, 1f, 1.5f};
        }
        float total = 0;
        for (float f : weights) total += f;
        float unit = (w - gap) / total;
        float left = gap;
        for (int k = 0; k < ids.length; k++) {
            String id = ids[k];
            boolean text = id.length() == 1;
            Style style = id.equals(ENTER) ? Style.ACCENT : text ? Style.BARE
                    : id.equals(SPACE) ? Style.PLAIN : Style.CONTROL;
            float right = left + weights[k] * unit;
            into.add(key(text ? null : id, text ? id : null, style, left, y, right - gap, y + fnHeight - gap));
            left = right;
        }
    }

    /**
     * The full keyboard into {@code into}, below the suggestion bar: a number row,
     * QWERTY, and a bottom row.
     */
    private void layoutFull(List<Key> into, int w) {
        into.clear();
        float cell = w / 10f;
        float rh = fullRowHeight;
        String[] rows = fullRows();
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            float y = suggestionHeight + r * rh;
            float left = (w - row.length() * cell) / 2f;
            if (r == rows.length - 1) {
                // Shift and backspace either side of z to m.
                float side = (w - row.length() * cell) / 2f;
                into.add(key(SHIFT, null, Style.CONTROL, gap, y + gap, side - gap, y + rh));
                into.add(key(DEL, null, Style.CONTROL, w - side + gap, y + gap, w - gap, y + rh));
            }
            for (int i = 0; i < row.length(); i++) {
                float l = left + i * cell;
                into.add(key(null, String.valueOf(row.charAt(i)), Style.BARE, l, y + gap, l + cell, y + rh));
            }
        }
        // The comma can be hidden (it's in the suggestion bar); a / or @ for addresses stays.
        String alt = hideComma && altKey.equals(",") ? null : altKey;
        addBottomRow(into, w, suggestionHeight + rows.length * rh + gap, alt, ".");
    }

    private String[] fullRows() {
        return numberRow ? FULL_ROWS : LETTER_ROWS;
    }

    /** The digit a top-row letter offers when held, with the number row hidden; else null. */
    private String digitFor(Key k) {
        if (numberRow || symbols || k.text == null || k.text.length() != 1) return null;
        int i = TOP_ROW.indexOf(Character.toLowerCase(k.text.charAt(0)));
        return i < 0 ? null : String.valueOf(NUMBER_ROW.charAt(i));
    }

    /** Hides the full keyboard's comma key, in fields where it would be a comma. */
    public void setHideComma(boolean on) {
        if (hideComma == on) return;
        hideComma = on;
        relayout();
    }

    /** Shows or hides the full keyboard's number row. */
    public void setNumberRow(boolean on) {
        if (numberRow == on) return;
        numberRow = on;
        relayout();
    }

    /** The number pad: digits in a 3 by 4 block, with a column of other keys. */
    private void layoutNumber(int w) {
        String[][] grid = {
                {"1", "2", "3", numberKey},
                {"4", "5", "6", SPACE},
                {"7", "8", "9", DEL},
                {MODE, "0", ".", ENTER},
        };
        float cw = (w - gap) / 4f, rh = numberRowHeight;
        for (int r = 0; r < grid.length; r++) {
            for (int c = 0; c < 4; c++) {
                String id = grid[r][c];
                boolean text = id.length() == 1;
                Style style = id.equals(ENTER) ? Style.ACCENT : text ? Style.BARE
                        : id.equals(SPACE) ? Style.PLAIN : Style.CONTROL;
                float l = gap + c * cw, t = gap + r * rh;
                addKey(text ? null : id, text ? id : null, style, l, t, l + cw - gap, t + rh - gap);
            }
        }
    }

    /** A full-keyboard key: no boxes; the rows are bands of shade instead. */
    private static Key key(String action, String text, Style style, float l, float t, float r, float b) {
        Key k = new Key(action, text, style);
        k.rect.set(l, t, r, b);
        k.flat = style == Style.CONTROL || style == Style.ACCENT || SPACE.equals(action);
        return k;
    }

    /**
     * Emoji search: the query bar, the row of results, the letter rows (backspace
     * but no shift: searches are lowercase), and ABC, space, and search, which
     * shows the results in the panel's grid.
     */
    private void layoutEmojiSearch(int w) {
        suggestionArea.setEmpty();
        stripArea.setEmpty();
        searchBarArea.set(0, 0, w, suggestionHeight);
        resultsArea.set(0, suggestionHeight, w, 2 * suggestionHeight);
        float cell = w / 10f, rh = fullRowHeight, top = 2 * suggestionHeight;
        for (int r = 0; r < LETTER_ROWS.length; r++) {
            String row = LETTER_ROWS[r];
            float y = top + r * rh, left = (w - row.length() * cell) / 2f;
            for (int i = 0; i < row.length(); i++) {
                float l = left + i * cell;
                keys.add(key(null, String.valueOf(row.charAt(i)), Style.BARE, l, y + gap, l + cell, y + rh));
            }
            if (r == LETTER_ROWS.length - 1) keys.add(key(DEL, null, Style.CONTROL, w - left + gap, y + gap, w - gap, y + rh));
        }
        float y = top + LETTER_ROWS.length * rh + gap;
        float[] weights = {1.5f, 7f, 1.5f};
        String[] ids = {LETTERS, SPACE, SEARCH_GO};
        float unit = (w - gap) / 10f, left = gap;
        for (int k = 0; k < ids.length; k++) {
            float right = left + weights[k] * unit;
            Style style = ids[k].equals(SPACE) ? Style.PLAIN : ids[k].equals(SEARCH_GO) ? Style.ACCENT : Style.CONTROL;
            keys.add(key(ids[k], null, style, left, y, right - gap, y + fnHeight - gap));
            left = right;
        }
    }

    /**
     * Opens or closes emoji search, sliding to its height. Opened from results in
     * the grid, it keeps their query, to change it.
     */
    private void slideSearch(boolean on) {
        animateChange(() -> {
            if (!(on && searchShown)) searchQuery.setLength(0);
            emojiSearch = on;
            if (!on || searchShown) {
                searchShown = false;
                if (!on) selectEmojiTab(emojiTab);
            }
            updateResults();
            relayout();
        });
    }

    /** The results for the query; before one is typed, recent emoji. */
    private void updateResults() {
        searchResults = searchQuery.toString().trim().isEmpty()
                ? emojiData.items(getContext(), 0)
                : emojiData.search(getContext(), searchQuery.toString());
        resultsScroller.forceFinished(true);
        resultsScroll = 0;
        invalidate();
    }

    private static final long CURSOR_HOLD_MS = 250;

    /** Space held still: from now, sliding moves the cursor; the keyboard dims to show it. */
    private void startCursor(Pointer p) {
        p.longPress = null;
        if (p.cancelled || p.swiping) return;
        p.cursoring = true;
        p.cursorX = p.x;
        clearPreview();
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    /** A character per step of the finger, with a tick for each. */
    private void moveCursor(Pointer p) {
        float step = dp(9);
        while (p.x - p.cursorX >= step) {
            listener.onCursor(1);
            p.cursorX += step;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        while (p.cursorX - p.x >= step) {
            listener.onCursor(-1);
            p.cursorX -= step;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    /** Whether a finger is moving the cursor, so the keys show as a trackpad. */
    private boolean cursoring() {
        for (int i = 0; i < pointers.size(); i++) if (pointers.valueAt(i).cursoring) return true;
        return false;
    }

    /** A word deleted by a left swipe: in search, the query's last word. */
    private void deleteWord() {
        if (emoji && emojiSearch) {
            int end = searchQuery.length();
            while (end > 0 && searchQuery.charAt(end - 1) == ' ') end--;
            while (end > 0 && searchQuery.charAt(end - 1) != ' ') end--;
            searchQuery.setLength(end);
            updateResults();
            return;
        }
        listener.onDeleteWord();
    }

    /** Space in search: one between words. */
    private void searchSpace() {
        if (searchQuery.length() > 0 && searchQuery.charAt(searchQuery.length() - 1) != ' ') {
            searchQuery.append(' ');
            updateResults();
        }
    }

    /**
     * The search key: the emoji found fill the panel's grid, to scroll through,
     * with the query in place of the tabs. Nothing typed: back to the panel.
     */
    private void showSearchResults() {
        if (searchQuery.toString().trim().isEmpty()) {
            slideSearch(false);
            return;
        }
        animateChange(() -> {
            emojiSearch = false;
            searchShown = true;
            emojiItems = emojiData.search(getContext(), searchQuery.toString());
            emojiScroll = 0;
            emojiScroller.forceFinished(true);
            relayout();
        });
    }

    /** Backspace in search: the query's last letter; held, it keeps going. */
    private void backspace() {
        if (emoji && emojiSearch) {
            if (searchQuery.length() > 0) {
                searchQuery.setLength(searchQuery.length() - 1);
                updateResults();
            }
            return;
        }
        listener.onBackspace();
    }

    private float resultCell() {
        return dp(46);
    }

    private float maxResultsScroll() {
        return Math.max(0, searchResults.length * resultCell() + dp(8) - resultsArea.width());
    }

    private int resultAt(float x) {
        int i = (int) ((x - resultsArea.left - dp(4) + resultsScroll) / resultCell());
        return x - resultsArea.left - dp(4) + resultsScroll < 0 || i >= searchResults.length ? -1 : i;
    }

    /** The query bar (magnifier, query and caret, or a hint; × to clear) and the results. */
    private void drawEmojiSearch(Canvas c) {
        drawQueryBar(c, searchBarArea, true);
        String q = searchQuery.toString();
        RectF a = resultsArea;
        paint.setColor(colBandLight);
        c.drawRect(a, paint);
        if (searchResults.length == 0) {
            paint.setTextSize(sp(14));
            paint.setColor(colTextDim);
            drawCentred(c, q.trim().isEmpty() ? "Emoji you use will show here" : "No emoji found", a.centerX(), a.centerY());
            return;
        }
        drawResultsRow(c, a);
    }

    /**
     * The query bar: a magnifier, the query (or a hint) with a caret while
     * typing, and × to clear it.
     */
    private void drawQueryBar(Canvas c, RectF b, boolean typing) {
        paint.setColor(colBar);
        c.drawRect(b, paint);
        // ← back to the tabs, where the magnifier was that opened it.
        stroke.setColor(colText);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        drawBack(c, b.left + dp(24), b.centerY());
        paint.setTextSize(sp(17));
        float tx = b.left + dp(48);
        String q = searchQuery.toString();
        paint.setTextAlign(Paint.Align.LEFT);
        if (q.isEmpty()) {
            paint.setColor(colTextDim);
            drawLeft(c, "Search emoji", tx, b.centerY());
        } else {
            paint.setColor(colText);
            drawLeft(c, q, tx, b.centerY());
        }
        paint.setTextAlign(Paint.Align.CENTER);
        if (typing) {
            float caret = tx + (q.isEmpty() ? 0 : paint.measureText(q)) + dp(1.5f);
            paint.setColor(colAccent);
            c.drawRect(caret, b.centerY() - dp(10), caret + dp(1.5f), b.centerY() + dp(10), paint);
        }
        if (typing && !q.isEmpty()) {
            // × to clear.
            float cx = b.right - dp(24), cy = b.centerY(), r = dp(5.5f);
            stroke.setColor(colTextDim);
            c.drawLine(cx - r, cy - r, cx + r, cy + r, stroke);
            c.drawLine(cx + r, cy - r, cx - r, cy + r, stroke);
        }
        stroke.setColor(colText);
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setStrokeJoin(Paint.Join.MITER);
    }

    /** Whether back would leave emoji search (typing it, or its results). */
    public boolean canGoBack() {
        return emoji && (emojiSearch || searchShown || clipPanel);
    }

    /** Back: an arrow pointing left. */
    private void drawBack(Canvas c, float cx, float cy) {
        float s = dp(7.5f);
        c.drawLine(cx - s, cy, cx + s, cy, stroke);
        path.reset();
        path.moveTo(cx - s * 0.35f, cy - s * 0.65f);
        path.lineTo(cx - s, cy);
        path.lineTo(cx - s * 0.35f, cy + s * 0.65f);
        c.drawPath(path, stroke);
    }

    /**
     * Back out of emoji search, as ← or the phone's back does: from typing a
     * search or from its results, to the tabs. True if it did.
     */
    public boolean back() {
        if (!canGoBack()) return false;
        click();
        if (clipPanel) {
            animateChange(() -> setSymbols(true)); // where it was opened from
            return true;
        }
        if (emojiSearch) {
            slideSearch(false);
        } else {
            searchShown = false;
            searchQuery.setLength(0);
            selectEmojiTab(emojiTab);
        }
        return true;
    }

    /** The search's results in a row, scrolled sideways, the pressed one lit. */
    private void drawResultsRow(Canvas c, RectF a) {
        c.save();
        c.clipRect(a);
        Pointer down = pressedResult();
        int pressed = down != null ? resultAt(down.downX) : -1;
        float cw = resultCell();
        paint.setTextSize(sp(26));
        paint.setColor(colText); // colour emoji ignore it
        int first = Math.max(0, (int) ((resultsScroll - dp(4)) / cw));
        for (int i = first; i < searchResults.length; i++) {
            float l = a.left + dp(4) + i * cw - resultsScroll;
            if (l > a.right) break;
            if (i == pressed) {
                paint.setColor(colKey);
                c.drawRect(l, a.top, l + cw, a.bottom, paint);
                paint.setColor(colText);
            }
            drawCentred(c, searchResults[i], l + cw / 2f, a.centerY());
        }
        c.restore();
    }

    /** A finger down on a search result, not scrolling: shown pressed. */
    private Pointer pressedResult() {
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (p.region == Region.SEARCH_RESULTS && !p.scrolling && !p.cancelled) return p;
        }
        return null;
    }

    /** Text from {@code x}, centred on {@code y}, with the paint's left alignment. */
    private void drawLeft(Canvas c, String text, float x, float y) {
        Paint.FontMetrics m = paint.getFontMetrics();
        c.drawText(text, x, y - (m.ascent + m.descent) / 2f, paint);
    }

    /** Tabs on top, the grid, and a row of ABC, space and backspace, in either layout. */
    private void layoutEmoji(int w) {
        suggestionArea.setEmpty();
        stripArea.setEmpty();
        emojiTabsArea.set(0, 0, w, suggestionHeight);
        // The grid where the full keyboard's letter rows are, and a bottom row like
        // its: ABC where ?123 is, backspace where enter is, flat, and space a bracket.
        float rows = fullRows().length * fullRowHeight + emojiExtra();
        emojiGridArea.set(0, suggestionHeight, w, suggestionHeight + rows);
        emojiColumns = Math.max(6, (int) (w / emojiCell));
        float y = emojiGridArea.bottom + gap;
        float[] weights = {1.5f, 7f, 1.5f};
        String[] ids = {LETTERS, SPACE, DEL};
        float unit = (w - gap) / 10f;
        float left = gap;
        for (int k = 0; k < ids.length; k++) {
            float right = left + weights[k] * unit;
            keys.add(key(ids[k], null, ids[k].equals(SPACE) ? Style.PLAIN : Style.CONTROL,
                    left, y, right - gap, y + fnHeight - gap));
            left = right;
        }
    }

    private void addKey(String action, String text, Style style, float l, float t, float r, float b) {
        Key k = new Key(action, text, style);
        k.rect.set(l, t, r, b);
        keys.add(k);
    }

    /** The key at a point, using the space around keys too, so gaps don't swallow taps. */
    private Key keyAt(float x, float y) {
        Key best = null;
        float bestD = Float.MAX_VALUE;
        for (Key k : keys) {
            float dx = Math.max(0, Math.max(k.rect.left - x, x - k.rect.right));
            float dy = Math.max(0, Math.max(k.rect.top - y, y - k.rect.bottom));
            float d = dx * dx + dy * dy;
            if (d < bestD) {
                bestD = d;
                best = k;
            }
        }
        return bestD <= gap * gap * 4 ? best : null;
    }

    private Region regionAt(float x, float y) {
        if (emojiTabsArea.contains(x, y)) return Region.EMOJI_TABS;
        if (clipBarArea.contains(x, y)) return Region.CLIP_BAR;
        if (searchBarArea.contains(x, y)) return Region.SEARCH_BAR;
        if (resultsArea.contains(x, y)) return Region.SEARCH_RESULTS;
        if (emojiGridArea.contains(x, y)) return Region.EMOJI_GRID;
        if (suggestionArea.contains(x, y)) return Region.SUGGESTIONS;
        if (!stripArea.isEmpty() && y >= stripArea.top - gap && y <= stripArea.bottom + gap / 2) return Region.STRIP;
        return keyAt(x, y) != null ? Region.KEY : Region.NONE;
    }

    /** Strip pixel x to key widths, and back. */
    private float toKeys(float px) {
        float m = stripMargin();
        float k = (px - m) / (getWidth() - 2 * m) * Layout.WIDTH;
        return Math.max(0f, Math.min(Layout.WIDTH, k));
    }

    private float toPx(float keys) {
        float m = stripMargin();
        return m + keys / Layout.WIDTH * (getWidth() - 2 * m);
    }

    /**
     * Room kept at each end of the strip, so the first and last letters aren't
     * against the edge. Taps out there still count, as the nearest end.
     */
    private float stripMargin() {
        return dp(10);
    }

    // ---------------------------------------------------------------- drawing

    @Override
    protected void onDraw(Canvas c) {
        if (slide != null) {
            drawSlide(c);
            return;
        }
        animating = false;
        stepLean();
        c.save();
        c.translate(0, overlay); // the keyboard starts below the see-through band
        drawKeyboard(c);
        c.restore();
        if (animating) postInvalidateOnAnimation();
    }

    /** The keyboard, from its top below the band, with whatever the fingers are doing. */
    /**
     * The full and symbol keyboards' rows, as bands of shade, alternating, the
     * middle letter row lighter: no boxes or lines between keys.
     */
    private void drawBands(Canvas c) {
        boolean search = emoji && emojiSearch;
        int rows = search ? LETTER_ROWS.length : symbols ? SYMBOL_PAGES[symbolPage].length : fullRows().length;
        float rh = symbols && !search ? symbolRowHeight : fullRowHeight;
        float top = search ? 2 * suggestionHeight : suggestionHeight;
        // Counted from the last row, so the middle letter row is light with or without numbers.
        for (int r = 0; r < rows; r++) {
            paint.setColor((rows - r) % 2 == 0 ? colBandLight : colBandDark);
            float t = top + r * rh;
            c.drawRect(0, t, getWidth(), t + rh, paint);
        }
    }

    private void drawKeyboard(Canvas c) {
        paint.setColor(colBackground);
        c.drawRect(0, 0, getWidth(), keyboardHeight(), paint);
        if (emoji && emojiSearch) drawEmojiSearch(c);
        else if (emoji) drawEmoji(c);
        else if (magnifier == null && !suggestionArea.isEmpty()) drawSuggestions(c);
        else if (symbols) {
            // The suggestion bar's place, so switching from letters moves nothing: the clipboard.
            paint.setColor(colBar);
            c.drawRect(0, 0, getWidth(), suggestionHeight, paint);
            drawClipBar(c);
        }
        if (!stripArea.isEmpty()) drawStrip(c);
        if ((!emoji && (symbols || base == BASE_FULL)) || (emoji && emojiSearch)) drawBands(c);
        Pointer down = pressedKey();
        for (Key k : keys) drawKey(c, k, down != null && down.key == k);
        if (previewKey != null) drawKeyPreview(c);
        if (choices != null) drawChoices(c);
        if (swipeGuide && magnifier == null) {
            Pointer g = guidePointer();
            if (g != null) drawSwipeGuide(c, g);
        }
        if (magnifier != null) drawMagnifier(c);
    }

    /**
     * Mid-slide: the keyboard's top edge moves from the old height to the new,
     * the old keyboard fading into the new. Where both are alike (the suggestion
     * bar), nothing changes.
     */
    private void drawSlide(Canvas c) {
        float t = slideProgress;
        float max = Math.max(slideFromH, slideToH);
        float edge = overlay + max - (slideFromH + (slideToH - slideFromH) * t);
        paint.setColor(colBackground);
        c.drawRect(0, edge, getWidth(), getHeight(), paint);
        c.save();
        c.clipRect(0, edge, getWidth(), overlay + max);
        // The old one as it was, the new one over it, and the old one's extra
        // height fading to background: old (1 - t) plus new t everywhere.
        if (slideFrom != null) c.drawBitmap(slideFrom, 0, edge, null);
        if (slideTo != null) {
            paint.setAlpha((int) (255 * t));
            c.drawBitmap(slideTo, 0, edge, paint);
            paint.setAlpha(255);
        }
        if (slideFromH > slideToH) {
            paint.setColor(colBackground);
            paint.setAlpha((int) (255 * t));
            c.drawRect(0, edge + slideToH, getWidth(), edge + slideFromH, paint);
            paint.setAlpha(255);
        }
        c.restore();
    }

    /** The keyboard's height, navigation area included, without the band above it. */
    private int keyboardHeight() {
        return getHeight() - overlay;
    }

    private void drawSuggestions(Canvas c) {
        RectF area = suggestionArea;
        paint.setColor(colBar);
        c.drawRect(area, paint);
        int n = suggestions.length;
        if (n == 0) return;
        float cy = suggestionHeight / 2f;
        c.save();
        c.clipRect(area);
        paint.setTextSize(sp(17));
        for (int i = 0; i < n; i++) {
            String s = suggestions[i];
            if (s == null || s.isEmpty()) continue;
            float left = area.left + slotLeft[i] - suggestionScroll;
            float right = area.left + slotRight[i] - suggestionScroll;
            if (right < area.left || left > area.right) continue;
            boolean best = i == highlighted;
            paint.setTypeface(best ? medium : regular);
            if (best) {
                // What space will type sits in a box.
                rect.set(left, 0, right, suggestionHeight);
                paint.setColor(colTonal);
                c.drawRect(rect, paint);
                paint.setColor(colTonalText);
            } else {
                paint.setColor(suggestionSlots > 3 ? colText : colTextDim);
            }
            if (i == clipSlot) {
                // A copy to paste: the clipboard icon, then the text.
                String shown = ellipsize(s, area.width() - dp(60));
                float cx = (left + right) / 2f + dp(13), tw = paint.measureText(shown);
                paint.setColor(colText);
                drawCentred(c, shown, cx, cy + dp(0.5f));
                stroke.setColor(colTextDim);
                drawClipIcon(c, cx - tw / 2f - dp(16), cy, dp(8), colBar);
                stroke.setColor(colText);
                continue;
            }
            drawCentred(c, ellipsize(s, area.width() - dp(28)), (left + right) / 2f, cy + dp(0.5f));
        }
        paint.setTypeface(regular);

        // Fade the edges where there is more to scroll to.
        float f = dp(28);
        if (suggestionScroll < maxScroll() - 1) {
            fade.setShader(new LinearGradient(area.right - f, 0, area.right, 0,
                    colBar & 0x00FFFFFF, colBar, Shader.TileMode.CLAMP));
            c.drawRect(area.right - f, 0, area.right, suggestionHeight, fade);
        }
        if (suggestionScroll > 1) {
            fade.setShader(new LinearGradient(area.left, 0, area.left + f, 0,
                    colBar, colBar & 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(area.left, 0, area.left + f, suggestionHeight, fade);
        }
        c.restore();
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            suggestionScroll = scroller.getCurrX();
            postInvalidateOnAnimation();
        }
        if (emojiScroller.computeScrollOffset()) {
            emojiScroll = emojiScroller.getCurrY();
            postInvalidateOnAnimation();
        }
        if (resultsScroller.computeScrollOffset()) {
            resultsScroll = resultsScroller.getCurrX();
            postInvalidateOnAnimation();
        }
    }

    /** The tabs, the open tab underlined in the accent colour, and the grid under them. */
    private void drawEmoji(Canvas c) {
        RectF t = emojiTabsArea;
        paint.setColor(colBar);
        c.drawRect(t, paint);
        if (clipPanel) {
            drawClipPanel(c);
            return;
        }
        if (searchShown) {
            drawQueryBar(c, t, false);
        } else {
            drawTabs(c, t);
        }

        RectF g = emojiGridArea;
        // The grid on the lighter band, so the flat bottom row stands apart.
        paint.setColor(colBandLight);
        c.drawRect(g, paint);
        drawEmojiGrid(c, g);
    }

    /** The emoji tabs: the magnifier for search first, then a cell per tab, the open one boxed. */
    private void drawTabs(Canvas c, RectF t) {
        int n = emojiData.tabs();
        float tw = t.width() / (n + 1);
        int dim = blend(colBar, colTextDim, 0.75f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(dim);
        drawSearch(c, t.left + tw / 2f, t.centerY());
        for (int i = 0; i < n; i++) {
            // Line icons, the open tab's in the accent.
            int col = i == emojiTab ? colAccent : dim;
            stroke.setColor(col);
            paint.setColor(col);
            drawTabIcon(c, i, t.left + (i + 1.5f) * tw, t.centerY(), dp(9));
        }
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setStrokeJoin(Paint.Join.MITER);
        stroke.setColor(colText);
    }

    /** The grid of the open tab's emoji (or the search's), scrolled, the pressed one lit. */
    private void drawEmojiGrid(Canvas c, RectF g) {
        long now = SystemClock.uptimeMillis();
        if (pageAt >= 0) {
            // Settling after a sideways drag: on to the next tab, or back.
            float t = progress(now - pageAt, PAGE_MS);
            float e = 1f - (1f - t) * (1f - t) * (1f - t);
            pageOffset = pageFrom + (pageTo - pageFrom) * e;
            if (t >= 1f) finishPaging();
        }
        c.save();
        c.clipRect(g);
        Pointer down = pressedEmoji();
        int pressed = down != null ? emojiIndexAt(down.downX, down.downY) : -1;
        float grow = down != null ? progress(now - down.downAt, 70) : 0f;
        drawGridPage(c, g, emojiItems, emojiScroll, pageOffset, pressed, grow, now);
        if (pageOffset < 0 && pageNext != null) drawGridPage(c, g, pageNext, 0, pageOffset + g.width(), -1, 0, now);
        if (pageOffset > 0 && pagePrev != null) drawGridPage(c, g, pagePrev, 0, pageOffset - g.width(), -1, 0, now);
        c.restore();
    }

    // -------------------------------------------------------------- clipboard

    public void setClipHistory(ClipHistory h) {
        clipHistory = h;
    }

    private ClipHistory.Item latestClip() {
        return clipHistory != null ? clipHistory.latest(System.currentTimeMillis()) : null;
    }

    private void refreshClips() {
        clipItems = clipHistory != null
                ? new ArrayList<>(clipHistory.items(System.currentTimeMillis())) : new ArrayList<>();
        emojiScroll = Math.min(emojiScroll, maxEmojiScroll());
        invalidate();
    }

    /** Opens the clipboard panel, the emoji panel's size, over symbols. */
    private void openClips() {
        animateChange(() -> {
            emoji = true;
            emojiSearch = false;
            searchShown = false;
            clipPanel = true;
            emojiScroll = 0;
            emojiScroller.forceFinished(true);
            refreshClips();
            relayout();
        });
    }

    private float clipRowHeight() {
        return dp(56);
    }

    private int clipIndexAt(float x, float y) {
        RectF g = emojiGridArea;
        if (!g.contains(x, y)) return -1;
        int i = (int) ((y - g.top + emojiScroll) / clipRowHeight());
        return i >= 0 && i < clipItems.size() ? i : -1;
    }

    /** Held on a copy: pin (or unpin) it, or delete it. */
    private void openClipChoices(Pointer p) {
        p.longPress = null;
        if (p.cancelled || p.scrolling) return;
        int i = clipIndexAt(p.downX, p.downY);
        if (i < 0) return;
        ClipHistory.Item item = clipItems.get(i);
        RectF g = emojiGridArea;
        float t = g.top + i * clipRowHeight() - emojiScroll;
        rect.set(p.downX - dp(1), Math.max(g.top, t), p.downX + dp(1), t + clipRowHeight());
        choiceIsKey = false;
        openChoices(p, new String[]{item.pinned ? "Unpin" : "Pin", "Delete"}, 0, rect, dp(84));
        choiceClip = item;
    }

    /** The symbols bar: the clipboard icon, then the latest copy, to paste. */
    private void drawClipBar(Canvas c) {
        RectF b = clipBarArea;
        if (b.isEmpty()) return;
        stroke.setColor(colTextDim);
        drawClipIcon(c, b.left + dp(28), b.centerY(), dp(9), colBar);
        stroke.setColor(colText);
        ClipHistory.Item latest = latestClip();
        if (latest == null) return;
        paint.setTextSize(sp(16));
        paint.setColor(colText);
        float tx = b.left + dp(56);
        paint.setTextAlign(Paint.Align.LEFT);
        drawLeft(c, ellipsize(oneLine(latest.text), b.right - tx - dp(16)), tx, b.centerY());
        paint.setTextAlign(Paint.Align.CENTER);
    }

    /** The clipboard panel: ← and its name on top, the copies listed, newest first. */
    private void drawClipPanel(Canvas c) {
        RectF t = emojiTabsArea;
        stroke.setColor(colText);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        drawBack(c, t.left + dp(24), t.centerY());
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setStrokeJoin(Paint.Join.MITER);
        paint.setTextSize(sp(17));
        paint.setColor(colText);
        paint.setTextAlign(Paint.Align.LEFT);
        drawLeft(c, "Clipboard", t.left + dp(48), t.centerY());
        paint.setTextSize(sp(13));
        paint.setColor(colTextDim);
        paint.setTextAlign(Paint.Align.RIGHT);
        Paint.FontMetrics fm = paint.getFontMetrics();
        c.drawText("Hold to pin or delete", t.right - dp(16), t.centerY() - (fm.ascent + fm.descent) / 2f, paint);
        paint.setTextAlign(Paint.Align.CENTER);

        RectF g = emojiGridArea;
        paint.setColor(colBandLight);
        c.drawRect(g, paint);
        if (clipItems.isEmpty()) {
            paint.setTextSize(sp(14));
            paint.setColor(colTextDim);
            drawCentred(c, "Text you copy will show here", g.centerX(), g.centerY());
            return;
        }
        c.save();
        c.clipRect(g);
        Pointer down = pressedEmoji();
        int pressed = down != null ? clipIndexAt(down.downX, down.downY) : -1;
        float rh = clipRowHeight();
        int line = blend(colBandLight, colText, 0.08f);
        paint.setTextSize(sp(16));
        for (int i = (int) (emojiScroll / rh); i < clipItems.size(); i++) {
            float top = g.top + i * rh - emojiScroll;
            if (top > g.bottom) break;
            ClipHistory.Item it = clipItems.get(i);
            if (i == pressed || it == choiceClip) {
                paint.setColor(colKey);
                c.drawRect(g.left, top, g.right, top + rh, paint);
            }
            paint.setColor(line);
            c.drawRect(g.left + dp(16), top + rh - dp(1), g.right - dp(16), top + rh, paint);
            float right = g.right - dp(16) - (it.pinned ? dp(28) : 0);
            paint.setColor(colText);
            paint.setTextAlign(Paint.Align.LEFT);
            drawLeft(c, ellipsize(oneLine(it.text), right - g.left - dp(16)), g.left + dp(16), top + rh / 2f);
            paint.setTextAlign(Paint.Align.CENTER);
            if (it.pinned) {
                paint.setColor(colAccent);
                drawPin(c, g.right - dp(28), top + rh / 2f, dp(7));
            }
        }
        c.restore();
    }

    private static String oneLine(String s) {
        return s.trim().replaceAll("\\s+", " ");
    }

    /** A clipboard: a board with its clip on top, the clip over {@code bg}. */
    private void drawClipIcon(Canvas c, float x, float y, float s, int bg) {
        stroke.setStrokeJoin(Paint.Join.ROUND);
        c.drawRect(x - 0.7f * s, y - 0.75f * s, x + 0.7f * s, y + s, stroke);
        int was = paint.getColor();
        paint.setColor(bg);
        c.drawRect(x - 0.35f * s, y - s, x + 0.35f * s, y - 0.5f * s, paint);
        paint.setColor(was);
        c.drawRect(x - 0.35f * s, y - s, x + 0.35f * s, y - 0.5f * s, stroke);
        stroke.setStrokeJoin(Paint.Join.MITER);
    }

    /** A pushpin, in the paint's colour: a head, a collar and the point. */
    private void drawPin(Canvas c, float x, float y, float s) {
        path.reset();
        path.moveTo(x - 0.45f * s, y - s);
        path.lineTo(x + 0.45f * s, y - s);
        path.lineTo(x + 0.35f * s, y - 0.1f * s);
        path.lineTo(x + 0.8f * s, y + 0.35f * s);
        path.lineTo(x - 0.8f * s, y + 0.35f * s);
        path.lineTo(x - 0.35f * s, y - 0.1f * s);
        path.close();
        c.drawPath(path, paint);
        c.drawRect(x - dp(0.75f), y + 0.35f * s, x + dp(0.75f), y + 1.1f * s, paint);
    }

    /** Ends a sideways settle at once: on the tab it was heading for. */
    private void finishPaging() {
        if (pageAt < 0) return;
        int dir = pageTo < 0 ? 1 : pageTo > 0 ? -1 : 0;
        pageAt = -1;
        pageOffset = 0;
        pagePrev = pageNext = null;
        if (dir != 0) selectEmojiTab(emojiTab + dir);
    }

    /**
     * One tab's emoji (or a search's), scrolled and shifted sideways by {@code dx}.
     * The one held grows a little (by {@code grow}, 0 to 1); one just tapped
     * shrinks back from it.
     */
    private void drawGridPage(Canvas c, RectF g, String[] items, float scroll, float dx,
                              int pressed, float grow, long now) {
        if (items.length == 0) {
            paint.setTextSize(sp(14));
            paint.setColor(colTextDim);
            drawCentred(c, searchShown ? "No emoji found" : "Emoji you use will show here",
                    g.centerX() + dx, g.centerY());
            return;
        }
        float cw = g.width() / emojiColumns, rh = emojiRowHeight();
        int firstRow = (int) (scroll / rh);
        int lastRow = (int) ((scroll + g.height()) / rh);
        float pop = items == emojiItems && popIndex >= 0 ? 1f - progress(now - popAt, 140) : 0f;
        if (pop <= 0f) popIndex = items == emojiItems ? -1 : popIndex;
        paint.setTextSize(sp(30));
        paint.setColor(colText); // colour emoji ignore it
        for (int row = firstRow; row <= lastRow; row++) {
            for (int col = 0; col < emojiColumns; col++) {
                int i = row * emojiColumns + col;
                if (i >= items.length) break;
                float cx = g.left + dx + (col + 0.5f) * cw, cy = g.top + row * rh - scroll + rh / 2f;
                if (cx < g.left - cw || cx > g.right + cw) continue;
                float scale = i == pressed ? 1f + 0.25f * grow : i == popIndex && pop > 0 ? 1f + 0.25f * pop : 1f;
                if (scale != 1f) {
                    c.save();
                    c.scale(scale, scale, cx, cy);
                    drawCentred(c, items[i], cx, cy);
                    c.restore();
                } else {
                    drawCentred(c, items[i], cx, cy);
                }
            }
        }
    }

    /**
     * Tab {@code i}'s icon, {@code s} its half size: recent (a clock), smileys,
     * people, nature (a leaf), food (a cup), travel (a car), activities (a ball),
     * objects (a bulb), symbols (a heart), flags.
     */
    private void drawTabIcon(Canvas c, int i, float x, float y, float s) {
        Path p = path;
        p.reset();
        switch (i) {
            case 0:
                c.drawCircle(x, y, s, stroke);
                p.moveTo(x, y - 0.55f * s);
                p.lineTo(x, y);
                p.lineTo(x + 0.4f * s, y + 0.25f * s);
                break;
            case 1:
                c.drawCircle(x, y, s, stroke);
                c.drawCircle(x - 0.35f * s, y - 0.22f * s, 0.12f * s, paint);
                c.drawCircle(x + 0.35f * s, y - 0.22f * s, 0.12f * s, paint);
                rect.set(x - 0.5f * s, y - 0.3f * s, x + 0.5f * s, y + 0.54f * s);
                p.arcTo(rect, 14, 152);
                break;
            case 2:
                c.drawCircle(x, y - 0.45f * s, 0.4f * s, stroke);
                rect.set(x - 0.85f * s, y + 0.2f * s, x + 0.85f * s, y + 1.76f * s);
                p.arcTo(rect, 180, 180);
                break;
            case 3:
                p.moveTo(x - 0.8f * s, y + 0.8f * s);
                p.quadTo(x - 0.95f * s, y - 0.85f * s, x + 0.85f * s, y - 0.85f * s);
                p.quadTo(x + 0.85f * s, y + 0.95f * s, x - 0.8f * s, y + 0.8f * s);
                p.close();
                p.moveTo(x - 0.8f * s, y + 0.8f * s);
                p.lineTo(x + 0.25f * s, y - 0.25f * s);
                break;
            case 4:
                p.moveTo(x - 0.8f * s, y - 0.25f * s);
                p.lineTo(x + 0.5f * s, y - 0.25f * s);
                p.lineTo(x + 0.4f * s, y + 0.8f * s);
                p.lineTo(x - 0.7f * s, y + 0.8f * s);
                p.close();
                rect.set(x + 0.23f * s, y - 0.08f * s, x + 0.87f * s, y + 0.48f * s);
                p.arcTo(rect, -90, 180, true);
                p.moveTo(x - 0.4f * s, y - 0.95f * s);
                p.lineTo(x - 0.4f * s, y - 0.55f * s);
                p.moveTo(x + 0.05f * s, y - 0.95f * s);
                p.lineTo(x + 0.05f * s, y - 0.55f * s);
                break;
            case 5: {
                float[] body = {-0.75f, 0.4f, -0.95f, 0.4f, -0.95f, -0.05f, -0.6f, -0.15f, -0.35f, -0.6f,
                        0.35f, -0.6f, 0.6f, -0.15f, 0.95f, -0.05f, 0.95f, 0.4f, 0.75f, 0.4f};
                p.moveTo(x + body[0] * s, y + body[1] * s);
                for (int k = 2; k < body.length; k += 2) p.lineTo(x + body[k] * s, y + body[k + 1] * s);
                p.moveTo(x - 0.25f * s, y + 0.4f * s);
                p.lineTo(x + 0.25f * s, y + 0.4f * s);
                c.drawCircle(x - 0.5f * s, y + 0.45f * s, 0.25f * s, stroke);
                c.drawCircle(x + 0.5f * s, y + 0.45f * s, 0.25f * s, stroke);
                break;
            }
            case 6:
                c.drawCircle(x, y, s, stroke);
                c.save();
                cut.reset();
                cut.addCircle(x, y, s, Path.Direction.CW);
                c.clipPath(cut);
                c.drawCircle(x - 1.45f * s, y, s, stroke);
                c.drawCircle(x + 1.45f * s, y, s, stroke);
                c.restore();
                break;
            case 7:
                rect.set(x - 0.68f * s, y - 0.93f * s, x + 0.68f * s, y + 0.43f * s);
                p.arcTo(rect, 135, 270, true);
                p.lineTo(x + 0.3f * s, y + 0.5f * s);
                p.lineTo(x - 0.3f * s, y + 0.5f * s);
                p.close();
                p.moveTo(x - 0.25f * s, y + 0.85f * s);
                p.lineTo(x + 0.25f * s, y + 0.85f * s);
                break;
            case 8:
                p.moveTo(x, y + 0.85f * s);
                p.cubicTo(x - 1.35f * s, y - 0.05f * s, x - 0.55f * s, y - 1.1f * s, x, y - 0.4f * s);
                p.cubicTo(x + 0.55f * s, y - 1.1f * s, x + 1.35f * s, y - 0.05f * s, x, y + 0.85f * s);
                p.close();
                break;
            default:
                p.moveTo(x - 0.7f * s, y + 0.95f * s);
                p.lineTo(x - 0.7f * s, y - 0.9f * s);
                p.moveTo(x - 0.7f * s, y - 0.85f * s);
                p.cubicTo(x - 0.25f * s, y - 1.1f * s, x + 0.3f * s, y - 0.6f * s, x + 0.85f * s, y - 0.85f * s);
                p.lineTo(x + 0.85f * s, y + 0.1f * s);
                p.cubicTo(x + 0.3f * s, y + 0.35f * s, x - 0.25f * s, y - 0.15f * s, x - 0.7f * s, y + 0.1f * s);
                break;
        }
        c.drawPath(p, stroke);
    }

    /** A finger held still on the emoji grid, to highlight what it will pick. */
    private Pointer pressedEmoji() {
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (p.region == Region.EMOJI_GRID && !p.scrolling && !p.paging && !p.cancelled) return p;
        }
        return null;
    }

    private int emojiIndexAt(float x, float y) {
        RectF g = emojiGridArea;
        if (!g.contains(x, y)) return -1;
        int col = (int) ((x - g.left) / (g.width() / emojiColumns));
        int row = (int) ((y - g.top + emojiScroll) / emojiRowHeight());
        int i = row * emojiColumns + Math.min(col, emojiColumns - 1);
        return i < emojiItems.length ? i : -1;
    }

    private void drawStrip(Canvas c) {
        RectF s = stripArea;
        paint.setColor(colStrip);
        c.drawRect(s, paint);
        // In compact, the strip's colour carries on under the gesture pill.
        if (compact) c.drawRect(s.left, s.bottom, s.right, keyboardHeight(), paint);
        float h = s.height();

        // The nearest letter to each finger on the strip, in the accent colour.
        int pressed = -1;
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (p.region != Region.STRIP || p.cancelled || p.magnifying) continue;
            if (Math.abs(p.x - p.downX) > swipeThreshold || Math.abs(p.y - p.downY) > swipeThreshold) continue;
            pressed = Layout.nearest(toKeys(p.downX));
        }

        // Small marks along the top, each above the letter whose magnifier slot holds it,
        // to show where to hold for them. Only a guide: a tap there types a letter.
        paint.setTextSize(sp(11));
        paint.setColor(blend(colStrip, colTextDim, 0.6f));
        // As much room above them as the strip keeps at its sides.
        float markRowY = s.top + stripMargin() + dp(4);
        for (int rank = 0; rank < Layout.LETTERS; rank++) {
            drawCentred(c, MARKS[rank], toPx(Layout.x(Layout.atRank(rank))), markRowY);
        }

        // One line of letters. Each keeps its QWERTY row as a small stagger, about a
        // third of a letter, and a colour (light at the top, toward the accent at
        // the bottom), to help find it without reading as three rows.
        // Centred between the marks above and the tap dots below.
        float mid = (markRowY + dp(5) + s.bottom - dp(10.5f)) / 2f, step = dp(6.5f);
        float[] rowY = {mid - step, mid, mid + step};
        paint.setTextSize(sp(19));
        boolean upper = shift != SHIFT_OFF;
        for (int l = 0; l < Layout.LETTERS; l++) {
            if (l == pressed) {
                paint.setColor(colAccent);
                paint.setTypeface(medium);
            } else {
                paint.setColor(colRows[Layout.row(l)]);
            }
            char ch = (char) ((upper ? 'A' : 'a') + l);
            float lx = toPx(Layout.x(l)), ly = rowY[Layout.row(l)];
            drawCentred(c, String.valueOf(ch), lx + leanAt(lx, ly), ly);
            paint.setTypeface(regular);
        }

        // Where this word's taps landed, as dots along the bottom of the strip.
        float markY = s.bottom - dp(7);
        paint.setColor(colAccent);
        for (int i = 0; i < tapMarks.size(); i++) {
            paint.setAlpha(90 + 165 * (i + 1) / tapMarks.size());
            c.drawCircle(toPx(tapMarks.get(i)), markY, dp(3.5f), paint);
        }
        paint.setAlpha(255);
    }

    /**
     * The characters lean after a finger swiping sideways, as if on elastic: by up
     * to 10dp, those nearest where it went down most. Let go, they spring back
     * with a small wobble. One spring for all: its offset, speed, and where the
     * swipe started, which stays for the spring back.
     */
    private float lean, leanSpeed, leanX, leanY;
    private long leanAt;

    /** Moves the lean spring on to now, toward the swiping finger's pull (or none). */
    private void stepLean() {
        float target = 0f;
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (!swipingSideways(p)) continue;
            target = Math.max(-dp(10), Math.min(dp(10), (p.x - p.downX) * 0.18f));
            leanX = p.downX;
            leanY = p.downY;
        }
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(48, now - leanAt) / 1000f;
        leanAt = now;
        if (target == 0f && Math.abs(lean) < dp(0.05f) && Math.abs(leanSpeed) < dp(1)) {
            lean = leanSpeed = 0f;
            return;
        }
        // Stiff, lightly damped: it follows quickly and overshoots a little coming back.
        for (float t = 0; t < dt; t += 1 / 240f) {
            float h = Math.min(1 / 240f, dt - t);
            leanSpeed += (380f * (target - lean) - 14f * leanSpeed) * h;
            lean += leanSpeed * h;
        }
        animating = true;
    }

    /** How far the character at ({@code x}, {@code y}) leans now. */
    private float leanAt(float x, float y) {
        if (lean == 0f) return 0f;
        float ax = (x - leanX) / dp(120), ay = (y - leanY) / dp(90);
        return lean * (0.35f + 0.65f * (float) Math.exp(-ax * ax - ay * ay));
    }

    /** A finger swiping sideways (on the strip, or from a key), so the keys lean; else false. */
    private boolean swipingSideways(Pointer p) {
        if (p.cancelled || p.magnifying) return false;
        if (p.region == Region.KEY ? !p.swiping : p.region != Region.STRIP) return false;
        float dx = p.x - p.downX, dy = p.y - p.downY;
        return Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy);
    }



    /**
     * Two rows: letters over the top bar, and the marks above them in the
     * see-through band above the keyboard, nine of each around where the strip
     * was held. The row the finger is on is bright, with its pick in the accent
     * colour; the other row is dimmed.
     */
    private void drawMagnifier(Canvas c) {
        float slot = getWidth() / (float) MAGNIFIER_SLOTS;
        int first = magnifier.magnifierCentre - MAGNIFIER_SLOTS / 2;
        float rowH = suggestionHeight;
        paint.setColor(blend(colBar, 0xFF000000, 0.25f));
        c.drawRect(0, -rowH, getWidth(), 0, paint);
        paint.setColor(colBar);
        c.drawRect(0, 0, getWidth(), rowH, paint);
        boolean upper = shift != SHIFT_OFF;
        for (int row = ROW_MARKS; row >= ROW_LETTERS; row--) {
            float top = row == ROW_MARKS ? -rowH : 0;
            boolean active = row == magnifierRow;
            paint.setTextSize(sp(active ? 20 : 16));
            for (int s = 0; s < MAGNIFIER_SLOTS; s++) {
                int rank = first + s;
                if (rank < 0 || rank >= Layout.LETTERS) continue;
                float cx = slot * s + slot / 2f;
                String label = row == ROW_MARKS ? MARKS[rank]
                        : String.valueOf((char) ((upper ? 'A' : 'a') + Layout.atRank(rank)));
                if (active && rank == magnifierRank) {
                    paint.setColor(colAccent);
                    c.drawRect(cx - slot / 2f, top, cx + slot / 2f, top + rowH, paint);
                    paint.setColor(colAccentText);
                } else {
                    paint.setColor(active ? colText : colTextDim);
                    paint.setAlpha(active ? 255 : 170);
                }
                drawCentred(c, label, cx, top + rowH / 2f);
                paint.setAlpha(255);
            }
        }
    }

    /** Holding a key with alternatives: its popup widens into a row of them. */
    private void openKeyChoices(Pointer p) {
        p.longPress = null;
        if (p.cancelled || p.swiping) return;
        String[] alts = ALTERNATES.getOrDefault(p.key.text, new String[0]);
        String digit = digitFor(p.key);
        boolean upper = shift != SHIFT_OFF;
        // A top-row letter's digit comes first, over the key, as on Gboard.
        int at = digit == null ? 0 : 1;
        String[] row = new String[alts.length + 1 + at];
        if (digit != null) row[0] = digit;
        row[at] = shown(p.key.text);
        for (int i = 0; i < alts.length; i++) {
            row[at + i + 1] = upper && alts[i].length() == 1
                    ? String.valueOf(Character.toUpperCase(alts[i].charAt(0))) : alts[i];
        }
        choiceIsKey = true;
        choiceKeyAt = at;
        float cell = Math.max(dp(36), Math.min(dp(44), p.key.rect.width()));
        openChoices(p, row, 0, p.key.rect, cell);
    }

    /** Holding an emoji that takes a skin tone: a row of its six tones. */
    private void openToneChoices(Pointer p) {
        p.longPress = null;
        if (p.cancelled || p.scrolling) return;
        int i = emojiIndexAt(p.downX, p.downY);
        if (i < 0) return;
        EmojiTones tones = EmojiTones.get(getContext());
        String[] forms = tones.forms(emojiItems[i]);
        if (forms == null) return; // no tones: an ordinary tap when it lifts
        RectF g = emojiGridArea;
        float cw = g.width() / emojiColumns, rh = emojiRowHeight();
        int row = i / emojiColumns, col = i % emojiColumns;
        float l = g.left + col * cw, t = g.top + row * rh - emojiScroll;
        rect.set(l, Math.max(g.top, t), l + cw, t + rh);
        choiceIsKey = false;
        openChoices(p, forms, tones.toneOf(emojiItems[i]), rect, Math.max(dp(44), cw));
    }

    private void openChoices(Pointer p, String[] row, int selected, RectF anchor, float cell) {
        clearPreview();
        choices = row;
        choice = selected;
        choiceOwner = p;
        choiceAnchor.set(anchor);
        choiceCell = cell;
        // The first choice over the anchor, the rest to its right, kept on screen.
        float pad = dp(4), total = row.length * cell + 2 * pad;
        float left = anchor.centerX() - cell / 2f - pad;
        choiceLeft = Math.max(dp(2), Math.min(getWidth() - total - dp(2), left));
        updateChoice(p.x);
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    /** The choice under the finger, along the row; past either end, that end. */
    private void updateChoice(float x) {
        if (choices == null) return;
        int i = (int) Math.floor((x - choiceLeft - dp(4)) / choiceCell);
        i = Math.max(0, Math.min(choices.length - 1, i));
        if (i != choice) {
            choice = i;
            invalidate();
        }
    }

    /** The finger holding the row lifted: type what it was on. */
    private void commitChoice(Pointer p) {
        String pick = choices[choice];
        int picked = choice;
        boolean key = choiceIsKey;
        ClipHistory.Item clip = choiceClip;
        closeChoices();
        invalidate();
        if (listener == null || p.cancelled) return;
        click();
        if (clip != null) {
            if (picked == 0) clipHistory.setPinned(clip, !clip.pinned);
            else clipHistory.remove(clip);
            clipHistory.save();
            refreshClips();
            return;
        }
        if (key) {
            if (picked == choiceKeyAt) keyUp(p.key);
            else listener.onText(pick);
            return;
        }
        // A tone picked is the tone from now on, for every emoji that takes one.
        if (!incognito) {
            Prefs.setSkinTone(getContext(), picked);
            emojiData.use(getContext(), pick);
        }
        if (searchShown) emojiItems = emojiData.search(getContext(), searchQuery.toString());
        else if (emojiTab != 0) emojiItems = emojiData.items(getContext(), emojiTab);
        listener.onEmoji(pick);
    }

    private void closeChoices() {
        choiceClip = null;
        choices = null;
        choiceOwner = null;
    }

    /**
     * The row of choices. For a key, the popup grown wide, still joined to the
     * key by its sloping neck; for an emoji, a box just above it. The choice
     * under the finger is lit in the accent.
     */
    private void drawChoices(Canvas c) {
        RectF r = choiceAnchor;
        float pad = dp(4), w = choices.length * choiceCell + 2 * pad;
        float l = choiceLeft, rgt = l + w;
        float t, b;
        path.reset();
        if (choiceIsKey) {
            t = Math.max(-overlay, r.top - dp(68));
            float neck = Math.max(dp(8), Math.min(dp(22), r.top - t - dp(40)));
            b = r.top - neck;
            path.moveTo(l, t);
            path.lineTo(rgt, t);
            path.lineTo(rgt, b);
            path.lineTo(Math.min(rgt, r.right + dp(8)), b);
            path.lineTo(r.right, r.top);
            path.lineTo(r.right, r.bottom);
            path.lineTo(r.left, r.bottom);
            path.lineTo(r.left, r.top);
            path.lineTo(Math.max(l, r.left - dp(8)), b);
            path.lineTo(l, b);
            path.close();
        } else {
            b = r.top - dp(4);
            t = Math.max(-overlay, b - dp(54));
            b = t + dp(54);
            path.addRect(l, t, rgt, b, Path.Direction.CW);
        }
        paint.setColor(colPreview);
        paint.setShadowLayer(dp(8), 0, dp(3), 0x80000000);
        paint.setPathEffect(previewCorners);
        c.drawPath(path, paint);
        paint.setPathEffect(null);
        paint.clearShadowLayer();

        paint.setTextSize(sp(choiceClip != null ? 16 : choiceIsKey ? 24 : 26));
        paint.setTypeface(medium);
        for (int i = 0; i < choices.length; i++) {
            float cl = l + pad + i * choiceCell;
            boolean on = i == choice;
            if (on) {
                paint.setColor(colAccent);
                c.drawRect(cl + dp(2), t + dp(4), cl + choiceCell - dp(2), b - dp(4), paint);
            }
            paint.setColor(on ? colAccentText : colText); // colour emoji ignore it
            drawCentred(c, choices[i], cl + choiceCell / 2f, (t + b) / 2f);
        }
        paint.setTypeface(regular);
    }

    /** Shows the popup for a key just pressed by {@code p}, if it has one. */
    private void showPreview(Pointer p) {
        if (p.key == null || p.key.style != Style.BARE || numberPad()) return;
        previewKey = p.key;
        previewOwner = p;
        previewDown = SystemClock.uptimeMillis();
        previewUp = 0;
    }

    /** The finger that brought up the popup lifted or slid off: it lingers, then fades. */
    private void releasePreview(Pointer p) {
        if (p != previewOwner || previewUp != 0) return;
        previewUp = SystemClock.uptimeMillis();
        invalidate();
    }

    private void clearPreview() {
        previewKey = null;
        previewOwner = null;
    }

    /**
     * The pressed key rising out of the keyboard: one shape, the key itself and a
     * wider box above it joined by sloping sides, corners slightly softened, in a
     * lighter key colour with the letter large in the
     * text colour, over a soft shadow. It grows in, and stays a moment after the finger
     * lifts so fast typing still shows each key, then fades. The top row's reaches
     * into the see-through band above the keyboard.
     */
    private void drawKeyPreview(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float grow = Math.min(1f, (now - previewDown) / (float) PREVIEW_GROW_MS);
        float alpha = 1f;
        if (previewUp != 0) {
            long since = now - previewUp;
            if (since >= PREVIEW_LINGER_MS + PREVIEW_FADE_MS) {
                clearPreview();
                return;
            }
            if (since > PREVIEW_LINGER_MS) alpha = 1f - (since - PREVIEW_LINGER_MS) / (float) PREVIEW_FADE_MS;
        }
        if (grow < 1f || previewUp != 0) postInvalidateOnAnimation();
        grow = 1f - (1f - grow) * (1f - grow); // ease out
        alpha *= Math.min(1f, 0.6f + grow);

        Key k = previewKey;
        RectF r = k.rect;
        float w = Math.max(r.width() + dp(16), dp(52));
        float l = Math.max(0, Math.min(getWidth() - w, r.centerX() - w / 2f));
        // The box, then a neck sloping in to the key's top. Short of room (the
        // symbols' top row), the neck gives way first.
        float t = Math.max(-overlay, r.top - dp(68));
        float neck = Math.max(dp(8), Math.min(dp(22), r.top - t - dp(40)));
        float b = r.top - neck; // the box's bottom, where the neck starts
        path.reset();
        path.moveTo(l, t);
        path.lineTo(l + w, t);
        path.lineTo(l + w, b);
        path.lineTo(r.right, r.top);
        path.lineTo(r.right, r.bottom);
        path.lineTo(r.left, r.bottom);
        path.lineTo(r.left, r.top);
        path.lineTo(l, b);
        path.close();

        c.save();
        float scale = 0.9f + 0.1f * grow;
        c.scale(scale, scale, r.centerX(), r.bottom);
        int a = (int) (255 * alpha);
        paint.setColor(colPreview);
        paint.setAlpha(a);
        paint.setShadowLayer(dp(8), 0, dp(3), ((int) (0x80 * alpha) << 24));
        paint.setPathEffect(previewCorners);
        c.drawPath(path, paint);
        paint.setPathEffect(null);
        paint.clearShadowLayer();
        paint.setColor(colPreviewText);
        paint.setAlpha(a);
        paint.setTypeface(medium);
        paint.setTextSize(sp(32));
        drawCentred(c, shown(k.text), l + w / 2f, (t + b) / 2f);
        paint.setTypeface(regular);
        paint.setAlpha(255);
        c.restore();
    }

    /**
     * Text size, in sp, of a key without a background: the full keyboard's letters a
     * little larger than its number row; symbols between; the comma and period,
     * small marks, larger again.
     */
    private static boolean isLetter(String text) {
        return text.length() == 1 && text.charAt(0) >= 'a' && text.charAt(0) <= 'z';
    }

    private int bareTextSize(String text) {
        char ch = text.charAt(0);
        if (text.equals(",") || text.equals(".")) return 24;
        if (base == BASE_FULL && !symbols) {
            if (ch >= 'a' && ch <= 'z') return 24;
            if (ch >= '0' && ch <= '9') return 21;
        }
        return 22;
    }

    private boolean numberPad() {
        return base == BASE_NUMBER && !symbols && !emoji;
    }

    /** A finger moving on the strip, not holding for the magnifier. */
    private Pointer guidePointer() {
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (p.region == Region.STRIP && !p.magnifying && !p.cancelled) return p;
            if (p.region == Region.KEY && p.swiping && !p.cancelled) return p;
        }
        return null;
    }

    private static final int GUIDE_LEFT = 0, GUIDE_RIGHT = 1, GUIDE_UP = 2, GUIDE_ENTER = 3;

    /** How far past a tap's slop the finger goes up for the guide to be in full, in dp. */
    private static final float GUIDE_IN_DP = 20;

    /** More than 25 degrees above level, either way. */
    private static boolean headingUp(float dx, float dy) {
        return dy < 0 && -dy > Math.abs(dx) * 0.47f; // tan 25 degrees
    }

    /**
     * The swipe the finger is heading for, by the same rules as letting go, or -1;
     * {@link #guideReach} says whether it is far enough yet.
     */
    private int guideHeading(float dx, float dy, boolean up) {
        if (Math.hypot(dx, dy) <= touchSlop) return -1;
        double angle = Math.toDegrees(Math.atan2(-dy, dx));
        if (enterGesture && angle >= 25 && angle <= 70) return GUIDE_ENTER; // as isUpRight
        if (Math.abs(dx) > Math.abs(dy)) return dx < 0 ? GUIDE_LEFT : GUIDE_RIGHT;
        return up && dy < 0 ? GUIDE_UP : -1;
    }

    /** How near the finger is to making swipe {@code i}: 1 once letting go would do it. */
    private float guideReach(int i, float dx, float dy) {
        float d = i == GUIDE_ENTER ? (float) Math.hypot(dx, dy) : i == GUIDE_UP ? -dy : Math.abs(dx);
        return Math.max(0f, Math.min(1f, (d - touchSlop) / (swipeThreshold - touchSlop)));
    }

    /**
     * Lines out from where the finger went down, each ending in a circle with what
     * that swipe does: delete a word, space, the full keyboard, and enter if that
     * swipe is on. Cyan runs along the line the finger is heading down, and its
     * circle swells and lights once letting go there would act. The rest stay faint.
     *
     * It appears only once the finger heads up, the swipes that are easy to mix up;
     * quick swipes left and right for delete and space don't bring it up. The
     * circles open outward as it fades in, then it stays until the finger lifts.
     */
    private void drawSwipeGuide(Canvas c, Pointer p) {
        float dx = p.x - p.downX, dy = p.y - p.downY;
        if (headingUp(dx, dy) || p.guide > 0f) {
            float grow = ((float) Math.hypot(dx, dy) - touchSlop) / dp(GUIDE_IN_DP);
            p.guide = Math.max(p.guide, Math.max(0f, Math.min(1f, grow)));
        }
        float a = p.guide;
        if (a <= 0f) return;
        boolean up = p.region == Region.STRIP; // only the strip has a swipe up
        int heading = guideHeading(dx, dy, up);
        float reach = heading < 0 ? 0f : guideReach(heading, dx, dy);

        // Ease each line and circle toward where it should be.
        long now = SystemClock.uptimeMillis();
        float dt = p.guideAt == 0 ? 0f : Math.min(48, now - p.guideAt) / 1000f;
        p.guideAt = now;
        for (int i = 0; i < 4; i++) {
            p.guideLit[i] = ease(p.guideLit[i], i == heading && reach >= 1f ? 1f : 0f, dt * 18);
            p.guideRun[i] = ease(p.guideRun[i], i == heading ? reach : 0f, dt * 24);
        }

        // The letters recede behind it.
        paint.setColor(colBackground);
        paint.setAlpha((int) (210 * a));
        c.drawRect(0, 0, getWidth(), keyboardHeight(), paint);
        paint.setAlpha(255);

        float small = dp(24), big = dp(29), pad = big + dp(4), w = getWidth();
        float d45 = (float) Math.sqrt(0.5);
        float[] ex = new float[4], ey = new float[4];
        float[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {d45, -d45}};
        for (int i = 0; i < 4; i++) {
            ex[i] = Math.max(pad, Math.min(w - pad, p.downX + dirs[i][0] * dp(92)));
            ey[i] = Math.max(-overlay + pad, p.downY + dirs[i][1] * dp(92));
        }
        if (enterGesture && up) {
            // Near the right edge, the keyboard's circle moves aside for enter's.
            float apart = big + small + dp(9), y = ey[GUIDE_ENTER] - ey[GUIDE_UP];
            if (Math.abs(y) < apart) {
                float x = (float) Math.sqrt(apart * apart - y * y);
                ex[GUIDE_UP] = Math.min(ex[GUIDE_UP], ex[GUIDE_ENTER] - x);
            }
        }
        float room = swipeThreshold + dp(12); // less than this to the edge, and there is no swiping that way
        float open = 1f - (1f - a) * (1f - a) * (1f - a);
        for (int i = 0; i < 4; i++) {
            if (i == GUIDE_UP && !up || i == GUIDE_ENTER && !enterGesture) continue;
            if (i == GUIDE_LEFT && p.downX < room || i == GUIDE_RIGHT && p.downX > w - room) continue;
            float lit = p.guideLit[i], r = small + (big - small) * lit;
            float lx = (ex[i] - p.downX) * (0.55f + 0.45f * open), ly = (ey[i] - p.downY) * (0.55f + 0.45f * open);
            float cx = p.downX + lx, cy = p.downY + ly;
            float l = Math.max(1f, (float) Math.hypot(lx, ly)), ux = lx / l, uy = ly / l;

            // The line, from just off the finger to the circle, and the cyan along it.
            float from = dp(18), to = l - r - dp(5);
            if (to > from) {
                float x0 = p.downX + ux * from, y0 = p.downY + uy * from;
                stroke.setStrokeCap(Paint.Cap.ROUND);
                stroke.setStrokeWidth(dp(1.5f));
                stroke.setColor(colText);
                stroke.setAlpha((int) (72 * a));
                c.drawLine(x0, y0, p.downX + ux * to, p.downY + uy * to, stroke);
                if (p.guideRun[i] > 0.02f) {
                    float end = from + (to - from) * p.guideRun[i];
                    stroke.setStrokeWidth(dp(3));
                    stroke.setColor(colAccent);
                    stroke.setAlpha((int) (255 * a));
                    c.drawLine(x0, y0, p.downX + ux * end, p.downY + uy * end, stroke);
                }
                stroke.setStrokeCap(Paint.Cap.BUTT);
                stroke.setStrokeWidth(dp(1.6f));
            }

            // The circle, and its icon, larger than on the keys.
            paint.setColor(blend(colBar, colAccent, lit));
            paint.setAlpha((int) (255 * a));
            c.drawCircle(cx, cy, r, paint);
            int fg = blend(colText, colAccentText, lit);
            paint.setColor(fg);
            paint.setAlpha((int) (255 * a));
            stroke.setColor(fg);
            stroke.setAlpha((int) (255 * a));
            float scale = 1.25f + 0.2f * lit;
            c.save();
            c.scale(scale, scale, cx, cy);
            switch (i) {
                case GUIDE_LEFT: drawBackspace(c, cx, cy); break;
                case GUIDE_RIGHT: drawSpaceIcon(c, cx, cy); break;
                case GUIDE_UP: drawKeyboardIcon(c, cx, cy); break;
                default: drawEnterIcon(c, cx, cy);
            }
            c.restore();
            paint.setAlpha(255);
            stroke.setAlpha(255);
        }
    }

    /** {@code v} moved part of the way to {@code to}, asking for another frame until it's there. */
    private float ease(float v, float to, float part) {
        v += (to - v) * Math.min(1f, part);
        if (Math.abs(to - v) < 0.01f) return to;
        animating = true;
        return v;
    }

    /** Space: an open bracket lying on its back. */
    private void drawSpaceIcon(Canvas c, float cx, float cy) {
        float s = dp(8);
        path.reset();
        path.moveTo(cx - s, cy - s * 0.35f);
        path.lineTo(cx - s, cy + s * 0.35f);
        path.lineTo(cx + s, cy + s * 0.35f);
        path.lineTo(cx + s, cy - s * 0.35f);
        c.drawPath(path, stroke);
    }

    /** A keyboard: an outline with two rows of keys and a space bar. */
    private void drawKeyboardIcon(Canvas c, float cx, float cy) {
        float w = dp(9.5f), h = dp(6.5f);
        c.drawRect(cx - w, cy - h, cx + w, cy + h, stroke);
        float k = dp(1.6f);
        for (int r = 0; r < 2; r++) {
            float y = cy - h + dp(3.2f) + r * dp(3.4f);
            for (int i = 0; i < 4; i++) {
                float x = cx - w + dp(4) + i * dp(3.8f);
                c.drawRect(x - k / 2f, y - k / 2f, x + k / 2f, y + k / 2f, paint);
            }
        }
        c.drawLine(cx - dp(4.5f), cy + h - dp(2.6f), cx + dp(4.5f), cy + h - dp(2.6f), stroke);
    }

    /** A key's text as shown: letters in capitals while shift is on. */
    private String shown(String text) {
        boolean letter = text.length() == 1 && text.charAt(0) >= 'a' && text.charAt(0) <= 'z';
        // Searches are lowercase, whatever the shift.
        boolean upper = shift != SHIFT_OFF && !(emoji && emojiSearch);
        return letter && upper ? text.toUpperCase(java.util.Locale.ROOT) : text;
    }

    private void drawKey(Canvas c, Key k, boolean pressed) {
        if (magnifier != null && k.rect.top < suggestionHeight) return; // under the magnifier
        if (k.style == Style.BARE) {
            if (numberPad()) {
                // Big digits, and the key lit while pressed instead of a preview above it.
                if (pressed) {
                    paint.setColor(colKey);
                    c.drawRect(k.rect, paint);
                }
                paint.setColor(colText);
                paint.setTextSize(sp(30));
                drawCentred(c, k.text, k.rect.centerX(), k.rect.centerY());
                return;
            }
            paint.setColor(colText);
            if (cursoring()) paint.setAlpha(60); // a trackpad while the cursor moves
            paint.setTextSize(sp(bareTextSize(k.text)));
            boolean letter = isLetter(k.text);
            if (letter) paint.setTypeface(light);
            float kx = k.rect.centerX(), ky = k.rect.centerY();
            drawCentred(c, shown(k.text), kx + leanAt(kx, ky), ky);
            paint.setTypeface(regular);
            paint.setAlpha(255);
            // A hint of the digit a top-row letter gives when held.
            String digit = digitFor(k);
            if (digit != null) {
                paint.setTextSize(sp(10));
                paint.setColor(colTextDim);
                paint.setAlpha(150);
                drawCentred(c, digit, k.rect.right - dp(8), k.rect.top + dp(10));
                paint.setAlpha(255);
            }
            return;
        }
        int bg, fg;
        switch (k.style) {
            case ACCENT:
                bg = colEnter;
                fg = colEnterText;
                break;
            case CONTROL:
                bg = colKeyAlt; // shift on shows as a filled arrow, not a lit key
                fg = colText;
                break;
            default:
                bg = colKey;
                fg = colText;
        }
        if (k.flat) {
            // No box: enter shows in the accent colour instead.
            if (pressed) {
                paint.setColor(colKey);
                c.drawRect(k.rect, paint);
            }
            fg = k.style == Style.ACCENT || SHIFT.equals(k.action) ? colAccent : colText;
        } else {
            paint.setColor(pressed ? blend(bg, fg, 0.18f) : bg);
            c.drawRect(k.rect, paint);
        }

        paint.setColor(fg);
        stroke.setColor(fg);
        float cx = k.rect.centerX(), cy = k.rect.centerY();
        if (k.text != null) {
            paint.setTextSize(sp(k.text.equals(",") || k.text.equals(".") ? 19 : 17));
            drawCentred(c, k.text, cx, cy);
            return;
        }
        switch (k.action) {
            case MODE:
                paint.setTextSize(sp(13));
                drawCentred(c, !symbols ? "?123" : base == BASE_NUMBER ? "123" : "abc", cx, cy);
                break;
            case PAGE:
                paint.setTextSize(sp(13));
                drawCentred(c, symbolPage == 0 ? "=\\<" : "?123", cx, cy);
                break;
            case LETTERS:
                paint.setTextSize(sp(13));
                drawCentred(c, "ABC", cx, cy);
                break;
            case EMOJI_KEY:
                paint.setTextSize(sp(k.flat ? 27 : 20));
                drawCentred(c, EMOJI_MARK, cx, cy);
                break;
            case SHIFT:
                drawShift(c, cx, cy);
                break;
            case DEL:
                if (k.flat) {
                    // Without a box around it, the icon alone has to read as the key.
                    c.save();
                    c.scale(1.17f, 1.17f, cx, cy);
                    stroke.setStrokeWidth(dp(1.6f) / 1.17f * 1.15f); // only a little bolder
                    drawBackspace(c, cx, cy);
                    stroke.setStrokeWidth(dp(1.6f));
                    c.restore();
                } else {
                    drawBackspace(c, cx, cy);
                }
                break;
            case SPACE:
                if (k.flat && cursoring()) {
                    // ◂ ▸ : the cursor goes either way.
                    float a = dp(5);
                    path.reset();
                    path.moveTo(cx - dp(14), cy);
                    path.lineTo(cx - dp(14) + a, cy - a);
                    path.lineTo(cx - dp(14) + a, cy + a);
                    path.close();
                    path.moveTo(cx + dp(14), cy);
                    path.lineTo(cx + dp(14) - a, cy - a);
                    path.lineTo(cx + dp(14) - a, cy + a);
                    path.close();
                    paint.setColor(colAccent);
                    c.drawPath(path, paint);
                    break;
                }
                if (k.flat) {
                    // A thin bracket, in place of a box.
                    float hw = Math.min(k.rect.width() * 0.28f, dp(48)), h = dp(6);
                    float y = cy + dp(4);
                    stroke.setColor(blend(colBackground, colText, 0.6f));
                    stroke.setStrokeWidth(dp(1.4f));
                    path.reset();
                    path.moveTo(cx - hw, y - h);
                    path.lineTo(cx - hw, y);
                    path.lineTo(cx + hw, y);
                    path.lineTo(cx + hw, y - h);
                    c.drawPath(path, stroke);
                    stroke.setStrokeWidth(dp(1.6f));
                }
                break;
            case SEARCH_GO:
                drawSearch(c, cx, cy);
                break;
            case ENTER:
                drawEnterIcon(c, cx, cy);
                break;
            default:
                break;
        }
    }

    /** Shift: an outlined arrow, filled when on, with a bar under it when locked. */
    private void drawShift(Canvas c, float cx, float cy) {
        float s = dp(7);
        cy -= dp(1);
        path.reset();
        path.moveTo(cx, cy - s);
        path.lineTo(cx + s, cy + s * 0.05f);
        path.lineTo(cx + s * 0.42f, cy + s * 0.05f);
        path.lineTo(cx + s * 0.42f, cy + s * 0.8f);
        path.lineTo(cx - s * 0.42f, cy + s * 0.8f);
        path.lineTo(cx - s * 0.42f, cy + s * 0.05f);
        path.lineTo(cx - s, cy + s * 0.05f);
        path.close();
        if (shift != SHIFT_OFF) c.drawPath(path, paint);
        c.drawPath(path, stroke);
        if (shift == SHIFT_LOCK) c.drawLine(cx - s * 0.6f, cy + s * 1.3f, cx + s * 0.6f, cy + s * 1.3f, stroke);
    }

    /** Backspace: a solid key cap pointing left, with a cross cut out of it. */
    private void drawBackspace(Canvas c, float cx, float cy) {
        // About 16 dp wide: solid, with the cross cut out, it reads smaller than
        // the outline it replaced, so it is drawn a little larger.
        float s = dp(7.4f);
        path.reset();
        path.moveTo(cx - s * 1.15f, cy);
        path.lineTo(cx - s * 0.45f, cy - s * 0.75f);
        path.lineTo(cx + s * 1.05f, cy - s * 0.75f);
        path.lineTo(cx + s * 1.05f, cy + s * 0.75f);
        path.lineTo(cx - s * 0.45f, cy + s * 0.75f);
        path.close();
        float x = cx + s * 0.3f, d = s * 0.34f;
        cut.reset();
        cut.moveTo(x - d, cy - d);
        cut.lineTo(x + d, cy + d);
        cut.moveTo(x - d, cy + d);
        cut.lineTo(x + d, cy - d);
        cutOutline.reset();
        stroke.getFillPath(cut, cutOutline); // the cross as an area, stroke-wide
        path.op(cutOutline, Path.Op.DIFFERENCE);
        Paint.Style style = paint.getStyle();
        paint.setStyle(Paint.Style.FILL);
        c.drawPath(path, paint);
        paint.setStyle(style);
    }

    /** Search: a magnifying glass, the same size as the other icons. */
    private void drawSearch(Canvas c, float cx, float cy) {
        float s = dp(7.5f);
        float r = s * 0.62f, ox = cx - s * 0.22f, oy = cy - s * 0.22f;
        c.drawCircle(ox, oy, r, stroke);
        float d = r * 0.7071f;
        c.drawLine(ox + d, oy + d, cx + s * 0.85f, cy + s * 0.85f, stroke);
    }

    /** Enter's icon for the field's action: search, go, send, next, previous, done or return. */
    private void drawEnterIcon(Canvas c, float cx, float cy) {
        switch (enterLabel) {
            case SEARCH: drawSearch(c, cx, cy); break;
            case GO: drawGo(c, cx, cy); break;
            case SEND: drawSend(c, cx, cy); break;
            case NEXT: drawNext(c, cx, cy, 1); break;
            case PREVIOUS: drawNext(c, cx, cy, -1); break;
            case DONE: drawDone(c, cx, cy); break;
            default: drawEnter(c, cx, cy); break;
        }
    }

    /** Send: a filled paper plane pointing right, notched at the back. */
    private void drawSend(Canvas c, float cx, float cy) {
        float s = dp(7.5f);
        path.reset();
        path.moveTo(cx - s, cy - s * 0.85f);
        path.lineTo(cx + s, cy);
        path.lineTo(cx - s, cy + s * 0.85f);
        path.lineTo(cx - s * 0.6f, cy);
        path.close();
        paint.setColor(stroke.getColor());
        paint.setAlpha(stroke.getAlpha());
        c.drawPath(path, paint);
    }

    /** Next (or, with {@code dir} -1, previous): an arrow up to a bar. */
    private void drawNext(Canvas c, float cx, float cy, int dir) {
        float s = dp(7.5f);
        c.drawLine(cx - s * dir, cy, cx + s * 0.55f * dir, cy, stroke);
        path.reset();
        path.moveTo(cx - s * 0.05f * dir, cy - s * 0.6f);
        path.lineTo(cx + s * 0.55f * dir, cy);
        path.lineTo(cx - s * 0.05f * dir, cy + s * 0.6f);
        c.drawPath(path, stroke);
        c.drawLine(cx + s * dir, cy - s * 0.7f, cx + s * dir, cy + s * 0.7f, stroke);
    }

    /** Done: a check mark. */
    private void drawDone(Canvas c, float cx, float cy) {
        float s = dp(7.5f);
        path.reset();
        path.moveTo(cx - s * 0.9f, cy + s * 0.05f);
        path.lineTo(cx - s * 0.25f, cy + s * 0.65f);
        path.lineTo(cx + s * 0.95f, cy - s * 0.6f);
        c.drawPath(path, stroke);
    }

    /** Go: an arrow pointing right. */
    private void drawGo(Canvas c, float cx, float cy) {
        float s = dp(7.5f);
        c.drawLine(cx - s, cy, cx + s, cy, stroke);
        path.reset();
        path.moveTo(cx + s * 0.35f, cy - s * 0.65f);
        path.lineTo(cx + s, cy);
        path.lineTo(cx + s * 0.35f, cy + s * 0.65f);
        c.drawPath(path, stroke);
    }

    /** Enter: a return arrow. */
    private void drawEnter(Canvas c, float cx, float cy) {
        float s = dp(7.5f);
        path.reset();
        path.moveTo(cx + s, cy - s * 0.8f);
        path.lineTo(cx + s, cy + s * 0.25f);
        path.lineTo(cx - s, cy + s * 0.25f);
        c.drawPath(path, stroke);
        path.reset();
        path.moveTo(cx - s * 0.5f, cy - s * 0.3f);
        path.lineTo(cx - s, cy + s * 0.25f);
        path.lineTo(cx - s * 0.5f, cy + s * 0.8f);
        c.drawPath(path, stroke);
    }

    /** A finger currently holding a key, if any. */
    private Pointer pressedKey() {
        for (int i = 0; i < pointers.size(); i++) {
            Pointer p = pointers.valueAt(i);
            if (p.region == Region.KEY && !p.cancelled && !p.swiping) return p;
        }
        return null;
    }

    static int blend(int a, int b, float t) {
        int r = (int) (((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = (int) (((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = (int) ((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private void drawCentred(Canvas c, String s, float cx, float cy) {
        paint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = paint.getFontMetrics();
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, paint);
    }

    private String ellipsize(String s, float maxWidth) {
        if (paint.measureText(s) <= maxWidth) return s;
        while (s.length() > 1 && paint.measureText(s + "…") > maxWidth) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    // ---------------------------------------------------------------- touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        // Work in keyboard coordinates, from the keyboard's top below the band.
        e.offsetLocation(0, -overlay);
        try {
            return handleTouch(e);
        } finally {
            e.offsetLocation(0, overlay);
        }
    }

    private boolean handleTouch(MotionEvent e) {
        int action = e.getActionMasked();
        if (slide != null) return true; // no typing mid-slide
        int idx = e.getActionIndex();
        int id = e.getPointerId(idx);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                // The band above the keyboard takes no touches (the service passes them to
                // the app); one that gets here anyway is ignored.
                if (e.getY(idx) < 0) return action != MotionEvent.ACTION_DOWN || pointers.size() > 0;
                // A new finger settles any strip tap still in progress, so fast
                // two-thumb typing keeps its order.
                for (int i = 0; i < pointers.size(); i++) settleStripTap(pointers.valueAt(i));
                down(id, e.getX(idx), e.getY(idx));
                invalidate();
                break;
            case MotionEvent.ACTION_MOVE:
                if (velocity != null) velocity.addMovement(e);
                for (int i = 0; i < e.getPointerCount(); i++) {
                    Pointer p = pointers.get(e.getPointerId(i));
                    if (p != null) move(p, e.getX(i), e.getY(i));
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                Pointer p = pointers.get(id);
                if (p != null) {
                    p.x = e.getX(idx);
                    p.y = e.getY(idx);
                    pointers.remove(id);
                    if (velocity != null && (p.region == Region.SUGGESTIONS || p.region == Region.EMOJI_GRID)) {
                        velocity.addMovement(e);
                    }
                    up(p);
                    invalidate();
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                for (int i = 0; i < pointers.size(); i++) {
                    cancelTimers(pointers.valueAt(i));
                    stopWordRepeat(pointers.valueAt(i));
                }
                pointers.clear();
                clearPreview();
                closeChoices();
                magnifier = null;
                recycleVelocity();
                invalidate();
                break;
            default:
                break;
        }
        return true;
    }

    private void down(int id, float x, float y) {
        Pointer p = new Pointer();
        p.region = regionAt(x, y);
        p.key = p.region == Region.KEY ? keyAt(x, y) : null;
        p.downX = p.x = x;
        p.downY = p.y = y;
        p.downAt = SystemClock.uptimeMillis();
        pointers.put(id, p);
        if (p.region == Region.KEY) showPreview(p);
        if (listener == null) return;

        if (p.region == Region.SEARCH_RESULTS) {
            resultsScroller.forceFinished(true);
            p.scrollStart = resultsScroll;
            recycleVelocity();
            velocity = VelocityTracker.obtain();
        } else if (p.region == Region.EMOJI_GRID) {
            finishPaging();
            emojiScroller.forceFinished(true);
            p.scrollStart = emojiScroll;
            recycleVelocity();
            velocity = VelocityTracker.obtain();
            p.longPress = () -> {
                if (clipPanel) openClipChoices(p);
                else openToneChoices(p);
            };
            handler.postDelayed(p.longPress, CHOICES_MS);
        } else if (p.region == Region.SUGGESTIONS) {
            scroller.forceFinished(true);
            p.scrollStart = suggestionScroll;
            recycleVelocity();
            velocity = VelocityTracker.obtain();
            p.longPress = () -> {
                p.longPress = null;
                int slot = suggestionAt(p.downX);
                if (slot < 0 || p.scrolling) return;
                p.cancelled = true;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                listener.onSuggestionLongPress(slot);
            };
            handler.postDelayed(p.longPress, SUGGESTION_LONG_PRESS_MS);
        } else if (p.region == Region.KEY && p.key != null && p.key.text != null
                && (ALTERNATES.containsKey(p.key.text) || digitFor(p.key) != null) && !numberPad()
                && !(emoji && emojiSearch)) {
            p.longPress = () -> openKeyChoices(p);
            handler.postDelayed(p.longPress, CHOICES_MS);
        } else if (p.region == Region.STRIP) {
            p.longPress = () -> startMagnifier(p);
            handler.postDelayed(p.longPress, LONG_PRESS_MS);
        } else if (p.key != null && DEL.equals(p.key.action)) {
            click();
            backspace();
            repeat = new Runnable() {
                @Override public void run() {
                    backspace();
                    handler.postDelayed(this, REPEAT_MS);
                }
            };
            handler.postDelayed(repeat, REPEAT_START_MS);
        } else if (p.key != null && EMOJI_KEY.equals(p.key.action)) {
            // Held, the emoji key switches keyboards (as the globe does on Gboard).
            p.longPress = () -> {
                p.longPress = null;
                p.cancelled = true;
                clearPreview();
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                listener.onSpaceLongPress();
            };
            handler.postDelayed(p.longPress, SPACE_LONG_PRESS_MS);
        } else if (p.key != null && SPACE.equals(p.key.action) && keySwipes() && !emoji && !numberPad()) {
            // Held a moment, then slid: the cursor.
            p.longPress = () -> startCursor(p);
            handler.postDelayed(p.longPress, CURSOR_HOLD_MS);
        } else if (p.key != null && SPACE.equals(p.key.action)) {
            p.longPress = () -> {
                p.cancelled = true;
                listener.onSpaceLongPress();
            };
            handler.postDelayed(p.longPress, SPACE_LONG_PRESS_MS);
        }
    }

    private void move(Pointer p, float x, float y) {
        p.x = x;
        p.y = y;
        if (p == choiceOwner) {
            updateChoice(x);
            return;
        }
        if (p.region == Region.EMOJI_GRID) {
            float dx = x - p.downX, dy = y - p.downY;
            if (!p.scrolling && !p.paging) {
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) && !searchShown && !clipPanel) {
                    // Sideways: the tabs' pages, with their neighbours ready.
                    p.paging = true;
                    cancelTimers(p);
                    pageAt = -1;
                    pagePrev = emojiTab > 0 ? emojiData.items(getContext(), emojiTab - 1) : null;
                    pageNext = emojiTab < emojiData.tabs() - 1 ? emojiData.items(getContext(), emojiTab + 1) : null;
                } else if (Math.abs(dy) > touchSlop) {
                    p.scrolling = true;
                    cancelTimers(p); // scrolling, not holding for tones
                }
                invalidate(); // drops the pressed look
            }
            if (p.paging) {
                // Past the first or last tab it gives a little, and no more.
                boolean edge = dx > 0 ? pagePrev == null : pageNext == null;
                pageOffset = edge ? dx * 0.25f : dx;
                invalidate();
            } else if (p.scrolling) {
                emojiScroll = Math.max(0, Math.min(maxEmojiScroll(), p.scrollStart - dy));
                invalidate();
            }
            return;
        }
        if (p.region == Region.SEARCH_RESULTS) {
            if (!p.scrolling && Math.abs(x - p.downX) > touchSlop) {
                p.scrolling = true;
                invalidate(); // drops the pressed highlight
            }
            if (p.scrolling) {
                resultsScroll = Math.max(0, Math.min(maxResultsScroll(), p.scrollStart - (x - p.downX)));
                invalidate();
            }
            return;
        }
        if (p.region == Region.SUGGESTIONS) {
            if (!p.scrolling && Math.abs(x - p.downX) > touchSlop && maxScroll() > 0) {
                p.scrolling = true;
                cancelTimers(p);
            }
            if (p.scrolling) {
                suggestionScroll = Math.max(0, Math.min(maxScroll(), p.scrollStart - (x - p.downX)));
                invalidate();
            }
            return;
        }
        if (p.region == Region.KEY && p.cursoring) {
            moveCursor(p);
            return;
        }
        if (p.region == Region.KEY) {
            if (!p.cancelled && keySwipes() && p.key != null && !DEL.equals(p.key.action)) moveOnKey(p);
            return;
        }
        if (p.region != Region.STRIP || p.cancelled) return;
        if (!p.magnifying) invalidate(); // the swipe guide and the keys' lean follow the finger
        if (p.magnifying) {
            updateMagnifierChoice(p);
            return;
        }
        float dx = x - p.downX;
        float dy = y - p.downY;
        if (Math.abs(dx) > swipeThreshold || Math.abs(dy) > swipeThreshold) {
            cancelTimers(p); // a swipe, not a hold
        }
        // Sideways by a swipe's length, or up until the guide is in full: no longer a tap.
        if (Math.abs(dx) > swipeThreshold
                || headingUp(dx, dy) && Math.hypot(dx, dy) >= touchSlop + dp(GUIDE_IN_DP)) {
            p.strayed = true;
        }
        maybeDeleteWords(p);
    }

    /**
     * Whether swipes that start on a key work: on the full, symbol and number
     * keyboards, but not the emoji panel, where dragging scrolls.
     */
    private boolean keySwipes() {
        return emoji ? emojiSearch : symbols || base != BASE_STRIP;
    }

    /**
     * A finger that went down on a key: once it moves a swipe's length it is a
     * swipe, not a key press, with the strip's swipes (delete a word, space,
     * enter). On the full keyboard a clear swipe down goes back to the strip.
     */
    private void moveOnKey(Pointer p) {
        float dx = p.x - p.downX, dy = p.y - p.downY;
        if (dy > swipeThreshold * 1.5f && dy > Math.abs(dx) * 1.5f) {
            if (emoji && emojiSearch) {
                // Back to the emoji panel.
                click();
                slideSearch(false);
                return;
            }
            // A clear swipe down: from symbols back to the keyboard they opened over,
            // from the full keyboard back to the strip.
            if (symbols) {
                click();
                slideSymbols(false);
                return;
            }
            if (base == BASE_FULL) {
                click();
                slideTo(false);
                return;
            }
        }
        if (!p.swiping && (Math.abs(dx) > swipeThreshold || Math.abs(dy) > swipeThreshold)) {
            p.swiping = true;
            clearPreview(); // a swipe, not this key
            cancelTimers(p); // no long press on space once it's a swipe
            invalidate(); // drops the key's pressed look
        }
        if (!p.swiping) return;
        invalidate(); // the swipe guide and the keys' lean follow the finger
        maybeDeleteWords(p);
    }

    /** A left swipe deletes a word at once, then keeps deleting while held out there. */
    private void maybeDeleteWords(Pointer p) {
        float dx = p.x - p.downX, dy = p.y - p.downY;
        if (!p.deletingWords && dx < -swipeThreshold && Math.abs(dx) > Math.abs(dy)) {
            p.deletingWords = true;
            click();
            deleteWord();
            p.wordRepeat = new Runnable() {
                /** Speeds up while held out there; sliding back pauses and starts it slow again. */
                long delay = WORD_REPEAT_MS;

                @Override public void run() {
                    if (p.x - p.downX < -swipeThreshold) { // not while slid back
                        click();
                        deleteWord();
                        delay = Math.max(WORD_REPEAT_MIN_MS, (long) (delay * WORD_REPEAT_SPEEDUP));
                    } else {
                        delay = WORD_REPEAT_MS;
                    }
                    handler.postDelayed(this, delay);
                }
            };
            handler.postDelayed(p.wordRepeat, WORD_REPEAT_START_MS);
        }
    }

    private void up(Pointer p) {
        cancelTimers(p);
        stopWordRepeat(p);
        releasePreview(p);
        if (p == choiceOwner) {
            commitChoice(p);
            return;
        }
        if (listener == null || p.cancelled) return;
        float dx = p.x - p.downX;
        float dy = p.y - p.downY;
        switch (p.region) {
            case EMOJI_TABS: {
                if (clipPanel) {
                    if (p.downX < emojiTabsArea.left + dp(48)) back();
                    break;
                }
                if (searchShown) {
                    if (p.downX < emojiTabsArea.left + dp(48)) {
                        back(); // ←: the tabs again
                    } else {
                        click();
                        slideSearch(true); // the query: to change it
                    }
                    break;
                }
                // The magnifier first, then the tabs.
                int cell = (int) ((p.downX - emojiTabsArea.left) / (emojiTabsArea.width() / (emojiData.tabs() + 1)));
                if (cell == 0) {
                    click();
                    slideSearch(true);
                } else if (cell - 1 != emojiTab) {
                    click();
                    selectEmojiTab(cell - 1);
                }
                break;
            }
            case CLIP_BAR: {
                ClipHistory.Item latest = latestClip();
                if (p.downX < clipBarArea.left + dp(56) || latest == null) {
                    click();
                    openClips();
                } else {
                    click();
                    listener.onPaste(latest.text);
                }
                break;
            }
            case SEARCH_BAR:
                if (p.downX < searchBarArea.left + dp(48)) {
                    back(); // ←: the tabs again
                } else if (searchQuery.length() > 0 && p.downX > searchBarArea.right - dp(48)) {
                    click();
                    searchQuery.setLength(0);
                    updateResults();
                }
                break;
            case SEARCH_RESULTS: {
                if (p.scrolling) {
                    if (velocity != null) {
                        velocity.computeCurrentVelocity(1000);
                        resultsScroller.fling((int) resultsScroll, 0, (int) -velocity.getXVelocity(), 0,
                                0, (int) maxResultsScroll(), 0, 0);
                        postInvalidateOnAnimation();
                    }
                    recycleVelocity();
                    break;
                }
                recycleVelocity();
                int i = resultAt(p.downX);
                if (i >= 0) {
                    click();
                    String e = searchResults[i];
                    if (!incognito) emojiData.use(getContext(), e);
                    listener.onEmoji(e);
                    invalidate();
                }
                break;
            }
            case EMOJI_GRID: {
                if (p.paging) {
                    // On to the neighbouring tab if dragged a third of the way, or flicked.
                    float vx = 0;
                    if (velocity != null) {
                        velocity.computeCurrentVelocity(1000);
                        vx = velocity.getXVelocity();
                    }
                    recycleVelocity();
                    float w = emojiGridArea.width();
                    int dir = 0;
                    if ((pageOffset < -w / 3 || vx < -dp(600)) && pageOffset < 0 && pageNext != null) dir = 1;
                    if ((pageOffset > w / 3 || vx > dp(600)) && pageOffset > 0 && pagePrev != null) dir = -1;
                    pageFrom = pageOffset;
                    pageTo = -dir * w;
                    pageAt = SystemClock.uptimeMillis();
                    invalidate();
                    break;
                }
                if (p.scrolling) {
                    if (velocity != null) {
                        velocity.computeCurrentVelocity(1000);
                        emojiScroller.fling(0, (int) emojiScroll, 0, (int) -velocity.getYVelocity(),
                                0, 0, 0, (int) maxEmojiScroll());
                        postInvalidateOnAnimation();
                    }
                    recycleVelocity();
                    break;
                }
                recycleVelocity();
                if (clipPanel) {
                    int ci = clipIndexAt(p.downX, p.downY);
                    if (ci >= 0) {
                        click();
                        listener.onPaste(clipItems.get(ci).text);
                    }
                    break;
                }
                int i = emojiIndexAt(p.downX, p.downY);
                if (i >= 0) {
                    click();
                    popIndex = i;
                    popAt = SystemClock.uptimeMillis();
                    invalidate();
                    String e = emojiItems[i];
                    if (!incognito) emojiData.use(getContext(), e);
                    listener.onEmoji(e);
                }
                break;
            }
            case SUGGESTIONS: {
                if (p.scrolling) {
                    if (velocity != null) {
                        velocity.computeCurrentVelocity(1000);
                        scroller.fling((int) suggestionScroll, 0, (int) -velocity.getXVelocity(), 0,
                                0, (int) maxScroll(), 0, 0);
                        postInvalidateOnAnimation();
                    }
                    recycleVelocity();
                    break;
                }
                recycleVelocity();
                int slot = suggestionAt(p.downX);
                if (slot >= 0) {
                    click();
                    listener.onSuggestion(slot);
                }
                break;
            }
            case STRIP:
                if (p.magnifying) {
                    int letter = magnifierChoice;
                    int rank = magnifierRank;
                    boolean mark = magnifierRow == ROW_MARKS;
                    magnifier = null;
                    magnifierChoice = -1;
                    magnifierRank = -1;
                    magnifierRow = ROW_LETTERS;
                    if (mark && rank >= 0 && MARKS[rank].equals(EMOJI_STAR)) {
                        click();
                        slideEmoji(true);
                    } else if (mark && rank >= 0) {
                        click();
                        listener.onText(MARKS[rank]);
                    } else if (letter >= 0) {
                        click();
                        listener.onExactLetter(letter);
                    }
                } else if (p.deletingWords && dx < -swipeThreshold && Math.abs(dx) > Math.abs(dy)) {
                    break; // deleted while the finger moved
                } else if (enterGesture && isUpRight(dx, dy)) {
                    // From any swipe, even after deleting: where the finger lets go counts.
                    click();
                    listener.onEnter();
                } else if (dx > swipeThreshold && Math.abs(dx) > Math.abs(dy)) {
                    listener.onSpace();
                } else if (dy < -swipeThreshold) {
                    click();
                    slideTo(true);
                } else if (!p.deletingWords && !p.strayed) {
                    click();
                    listener.onLetterTap(toKeys(p.downX));
                }
                break;
            case KEY:
                if (p.cursoring) {
                    listener.onCursorDone();
                    invalidate();
                } else if (!p.swiping) {
                    keyUp(p.key);
                } else if (p.deletingWords && dx < -swipeThreshold && Math.abs(dx) > Math.abs(dy)) {
                    break; // deleted while the finger moved
                } else if (enterGesture && isUpRight(dx, dy)) {
                    click();
                    if (emoji && emojiSearch) showSearchResults();
                    else listener.onEnter();
                } else if (dx > swipeThreshold && Math.abs(dx) > Math.abs(dy)) {
                    if (emoji && emojiSearch) searchSpace();
                    else listener.onSpace();
                }
                break;
            default:
                break;
        }
    }

    /**
     * A clear diagonal up and to the right: 25 to 70 degrees above horizontal.
     * Flatter is space; steeper, or up and to the left, stays shift.
     */
    private boolean isUpRight(float dx, float dy) {
        if (dx <= 0 || dy >= 0 || Math.hypot(dx, dy) < swipeThreshold) return false;
        double angle = Math.toDegrees(Math.atan2(-dy, dx));
        return angle >= 25 && angle <= 70;
    }

    private void keyUp(Key k) {
        if (emoji && emojiSearch) {
            click();
            if (k.text != null) {
                searchQuery.append(k.text);
                updateResults();
            } else if (SPACE.equals(k.action)) {
                searchSpace();
            } else if (SEARCH_GO.equals(k.action)) {
                showSearchResults();
            } else if (LETTERS.equals(k.action)) {
                slideSymbols(false);
            }
            return;
        }
        if (k.text != null) {
            click();
            char ch = k.text.charAt(0);
            if (k.text.length() == 1 && ch >= 'a' && ch <= 'z') listener.onKeyLetter(ch);
            else listener.onText(k.text);
            return;
        }
        switch (k.action) {
            case MODE: click(); slideSymbols(!symbols); break;
            case PAGE:
                click();
                symbolPage = 1 - symbolPage;
                relayout();
                break;
            case LETTERS: click(); slideSymbols(false); break;
            case EMOJI_KEY: click(); slideEmoji(true); break;
            case SHIFT: click(); listener.onShift(); break;
            case SPACE: click(); listener.onSpace(); break;
            case ENTER: click(); listener.onEnter(); break;
            default: break; // DEL acts on press, with repeat
        }
    }

    /** If {@code p} is an ordinary strip tap in progress, type it now. */
    private void settleStripTap(Pointer p) {
        if (p.region != Region.STRIP || p.magnifying || p.cancelled) return;
        if (Math.abs(p.x - p.downX) > swipeThreshold || Math.abs(p.y - p.downY) > swipeThreshold) return;
        cancelTimers(p);
        p.cancelled = true;
        click();
        if (listener != null) listener.onLetterTap(toKeys(p.downX));
    }

    private void startMagnifier(Pointer p) {
        p.longPress = null;
        if (magnifier != null) return; // one at a time
        p.magnifying = true;
        magnifier = p;
        int rank = Layout.rankOf(Layout.nearest(toKeys(p.downX)));
        p.magnifierCentre = Math.max(MAGNIFIER_SLOTS / 2, Math.min(Layout.LETTERS - 1 - MAGNIFIER_SLOTS / 2, rank));
        updateMagnifierChoice(p);
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    /**
     * The finger's movement steps through the magnifier: sideways along the row,
     * and up about a row's height to the marks (back down for letters).
     *
     * Sideways, the pick isn't tied to the spot under the finger: reaching the
     * screen's edge always reaches the last option on that side, however near the
     * edge the hold began (see {@link #magnifierSteps}). The magnifier scrolls to
     * keep the pick in view.
     */
    private void updateMagnifierChoice(Pointer p) {
        int start = Layout.rankOf(Layout.nearest(toKeys(p.downX)));
        float dx = p.x - p.downX;
        float margin = dp(12);
        int rank;
        if (dx >= 0) {
            float room = Math.max(1f, getWidth() - margin - p.downX);
            rank = start + magnifierSteps(dx, room, Layout.LETTERS - 1 - start);
        } else {
            float room = Math.max(1f, p.downX - margin);
            rank = start - magnifierSteps(-dx, room, start);
        }
        rank = Math.max(0, Math.min(Layout.LETTERS - 1, rank));
        p.magnifierCentre = Math.max(MAGNIFIER_SLOTS / 2,
                Math.min(Layout.LETTERS - 1 - MAGNIFIER_SLOTS / 2, rank));
        int row = p.y - p.downY < -suggestionHeight * 0.6f ? ROW_MARKS : ROW_LETTERS;
        if (rank != magnifierRank || row != magnifierRow) {
            magnifierRank = rank;
            magnifierRow = row;
            magnifierChoice = Layout.atRank(rank);
            invalidate();
        }
    }

    /**
     * How many options a move of {@code d} goes past, when {@code room} is the space
     * to the screen's edge and {@code remaining} the options left that way.
     *
     * Steady steps of {@link #magnifierStep} near the finger. If they wouldn't reach
     * the last option by the edge, they cover only the first 60% of the room, and the
     * options left are spread evenly over the rest, so the edge still reaches the end.
     * A step needs 60% of its distance before it counts.
     */
    private int magnifierSteps(float d, float room, int remaining) {
        if (remaining <= 0) return 0;
        float step = magnifierStep;
        if (room >= remaining * step) return Math.min(remaining, (int) Math.floor(d / step + 0.4f));
        int near = Math.min(remaining - 1, (int) Math.floor(room * 0.6f / step));
        float nearRoom = near * step;
        if (d <= nearRoom) return (int) Math.floor(d / step + 0.4f);
        float far = (room - nearRoom) / (remaining - near);
        return Math.min(remaining, near + (int) Math.floor((d - nearRoom) / far + 0.4f));
    }

    private void cancelTimers(Pointer p) {
        if (p.longPress != null) {
            handler.removeCallbacks(p.longPress);
            p.longPress = null;
        }
        if (repeat != null && p.key != null && DEL.equals(p.key.action)) {
            handler.removeCallbacks(repeat);
            repeat = null;
        }
    }

    private void recycleVelocity() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    private void stopWordRepeat(Pointer p) {
        if (p.wordRepeat != null) {
            handler.removeCallbacks(p.wordRepeat);
            p.wordRepeat = null;
        }
    }

    /** Tells whether a shift tap lands soon enough after the last one to lock caps. */
    public boolean isDoubleShiftTap() {
        long now = System.currentTimeMillis();
        boolean dbl = now - lastShiftTap < DOUBLE_TAP_MS;
        lastShiftTap = now;
        return dbl;
    }

    private void click() {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    /** The bundled font: Host Grotesk, variable. */
    static final String FONT_FILE = "fonts/HostGrotesk.ttf";

    /** The bundled font at {@code weight}, or the system font if it can't be loaded. */
    static Typeface font(Context context, int weight, String fallback) {
        try {
            Typeface t = new Typeface.Builder(context.getAssets(), FONT_FILE)
                    .setFontVariationSettings("'wght' " + weight)
                    .build();
            if (t != null) return t;
        } catch (RuntimeException ignored) {
            // fall back below
        }
        return Typeface.create(fallback, Typeface.NORMAL);
    }

    private float dp(float v) {
        return v * density;
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacksAndMessages(null);
        if (slide != null) slide.cancel();
        pointers.clear();
        magnifier = null;
        repeat = null;
    }
}
