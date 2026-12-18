package com.keyline.ime

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import com.keyline.engine.Layout
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The whole keyboard, drawn on one canvas. The standard layout:
 *
 * ```
 *   [ BEST | suggestion | suggestion … ]  scrolls sideways; while holding the strip, the magnifier
 *   [ q a z w s x e d c r f v t g b … ]  one line of letters (or the symbol grid)
 *   [ ?123  ⇧  ,  ───space───  .  ⌫  ⏎ ]
 * ```
 *
 * The compact layout drops the bottom row and moves its keys into the top bar:
 *
 * ```
 *   [⇧] [ BEST | suggestion … ] [⏎][⌫]
 *   [ q a z w s x e d c r f v t g b … ]
 * ```
 *
 * On the strip: tap to type, hold to magnify and slide to pick an exact letter,
 * swipe left to delete a word, right for space, up for the full keyboard.
 *
 * The full keyboard, for web addresses, email and passwords, or a swipe up on
 * the strip (a swipe down goes back):
 *
 * ```
 *   [ 1 2 3 4 5 6 7 8 9 0 ]  if turned on
 *   [ q w e r t y u i o p ]
 *   [  a s d f g h j k l  ]
 *   [ ⇧  z x c v b n m  ⌫ ]
 *   [ ?123 , ☺ ─space─ . ⏎ ]
 * ```
 *
 * The number pad, for number, phone and date fields:
 *
 * ```
 *   [ 1 ][ 2 ][ 3 ][ - ]
 *   [ 4 ][ 5 ][ 6 ][ ␣ ]
 *   [ 7 ][ 8 ][ 9 ][ ⌫ ]
 *   [?123][ 0 ][ . ][ ⏎ ]
 * ```
 *
 * The emoji panel, opened from the last option of the magnifier's marks row or
 * the full keyboard's emoji key (the clipboard's history takes its place, opened
 * from symbols):
 *
 * ```
 *   [ search | recent | smileys | … ]  tabs
 *   [ grid of emoji ]                  scrolls up and down, and sideways to the next tab
 *   [ ABC | ───space─── | ⌫ ]
 * ```
 */
internal class KeylineView(context: Context) : View(context) {

    interface Listener {
        /** A tap on the strip at [x], in key widths (0 to [Layout.WIDTH]). */
        fun onLetterTap(x: Float)

        fun onExactLetter(letter: Int)

        fun onSuggestion(slot: Int)

        /** A suggestion held down: offer to forget it. */
        fun onSuggestionLongPress(slot: Int)

        fun onSpace()

        fun onSpaceLongPress()

        fun onBackspace()

        fun onDeleteWord()

        fun onEnter()

        fun onShift()

        fun onText(text: String)

        /** An emoji picked in the emoji panel. */
        fun onEmoji(emoji: String)

        /** A letter key on the full keyboard, typed exactly, in the case shift gives. */
        fun onKeyLetter(letter: Char)

        /** Space held, then slid: the cursor one character left (-1) or right (1). */
        fun onCursor(dir: Int)

        /** The finger that was moving the cursor let go. */
        fun onCursorDone()

        /** Text from the clipboard, to paste. */
        fun onPaste(text: String)
    }

    // ---- what it is drawn with

    private val pen = Pen(context)
    private val paint = pen.paint
    private val stroke = pen.stroke
    private val colors = KeylineColors(context)
    private val icons = KeyIcons(pen)
    private val path = Path()
    private val fade = Paint()

    /** Softens the popup's corners a little. */
    private val popupCorners = CornerPathEffect(dp(3))

    // ---- its measures

    private val suggestionHeight = dp(44)
    private val fnHeight = dp(54)
    private val barKeyWidth = dp(50)

    /** Rows of the full keyboard, and of symbols, so they are as tall as each other. */
    private val rowHeight = dp(55)
    private val numberRowHeight = dp(56)

    /** The smallest an emoji grid cell may be. */
    private val emojiCell = dp(50)
    private val gap = dp(5)
    private val swipeThreshold = dp(36)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    /** Finger travel per magnifier option, near where the hold began. */
    private val magnifierStep = dp(38)

    /**
     * A see-through band on top of the view, above the keyboard itself, where the
     * magnifier's marks row is drawn. The service keeps the app laid out as if it
     * weren't there, and lets touches through it. Everything else is drawn and
     * measured from the keyboard's top, below it.
     */
    private val band = suggestionHeight.toInt()

    /** Height of the system navigation area (gesture pill or buttons) under the keyboard. */
    private var bottomInset = 0

    // ---- what the service sets

    var listener: Listener? = null

    /** The clipboard's history, for the symbols bar and the clipboard panel. */
    var clipHistory: ClipHistory? = null

    /** An incognito field: emoji used here aren't added to recent, nor a tone picked saved. */
    var incognito = false

    /** Compact: no bottom row; shift, enter and backspace move into the top bar. */
    var compact = false
        set(on) = change(field != on) { field = on }

    /** Enter is an up-right swipe on the strip, and has no key in the compact top bar. */
    var enterGesture = false
        set(on) = change(field != on) { field = on }

    /** The full keyboard's number row; off, the top row's digits are a hold away. */
    var numberRow = false
        set(on) = change(field != on) { field = on }

    /** The full keyboard without its comma key, which the suggestion bar offers. */
    var hideComma = false
        set(on) = change(field != on) { field = on }

    /** While a finger moves on the strip, show where each swipe goes. */
    var swipeGuide = true
        set(on) {
            field = on
            invalidate()
        }

    var shift = SHIFT_OFF
        set(state) {
            field = state
            invalidate()
        }

    /** What enter does: one of [GO], [SEARCH] and so on, or anything else for a plain return. */
    var enterLabel = "⏎"
        set(label) {
            field = label
            invalidate()
        }

    /** Makes a change that moves keys, if it is one. */
    private inline fun change(isChange: Boolean, set: () -> Unit) {
        if (!isChange) return
        set()
        relayout()
    }

    // ---- which keyboard is showing

    private var base = BASE_STRIP

    /** On the full keyboard: the key left of space (a comma, or / or @ to suit the field). */
    private var altKey = ","

    /** On the number pad: the key top right (- or, for phones, +). */
    private var numberKey = "-"
    private var symbols = false

    /** Which page of symbols is showing: 0 or 1. */
    private var symbolPage = 0

    /** The emoji panel, or what takes its place: search, or the clipboard. */
    private var emoji = false

    /**
     * Emoji search, opened from the magnifier on the emoji tabs: the query on top,
     * the emoji found in a row under it (recent ones before anything is typed),
     * and letter keys to type with. What's typed goes into the query, not the app.
     */
    private var emojiSearch = false

    /** The panel's grid holds the results of the search in the query, not a tab. */
    private var searchShown = false

    /** The clipboard's history, in the emoji panel's place. */
    private var clipPanel = false

    /** Typing an emoji search. */
    private val searching get() = emoji && emojiSearch

    /** The number pad itself, not symbols or emoji over it. */
    private val numberPad get() = base == BASE_NUMBER && !symbols && !emoji

    /**
     * A change of keyboard under way: a picture of it before and after, their
     * heights, and how far along it is. While it runs the view is as tall as the
     * taller, the app stays laid out for the shorter, and both are drawn,
     * cross-fading, anchored to the moving top edge.
     */
    private class Slide(val from: Bitmap, val to: Bitmap?, val fromH: Float, val toH: Float) {
        val animator: ValueAnimator = ValueAnimator.ofFloat(0f, 1f)
        var progress = 0f
    }

    private var slide: Slide? = null

    // ---- where things are

    private val keys = ArrayList<Key>()
    private val suggestionArea = RectF()
    private val stripArea = RectF()
    private val emojiTabsArea = RectF()
    private val emojiGridArea = RectF()
    private val searchBarArea = RectF()
    private val resultsArea = RectF()
    private val clipBarArea = RectF()

    // ---- the suggestion bar

    private var suggestions = emptyArray<String>()
    private var highlighted = -1

    /** Narrowest a suggestion may be: the bar's width over this. */
    private var suggestionSlots = 3

    /** The suggestion that is the clipboard's copy, drawn with its icon, or -1. */
    private var clipSlot = -1

    /** Each suggestion's span along the scrolling bar, from its start. */
    private var slotLeft = FloatArray(0)
    private var slotRight = FloatArray(0)
    private var suggestionWidth = 0f
    private var suggestionScroll = 0f
    private val scroller = OverScroller(context)

    /** Positions of the current word's taps, in key widths, marked on the strip. */
    private var tapMarks: List<Float> = emptyList()

    // ---- the emoji panel

    /** Loaded when the panel first opens. */
    private val emojiData by lazy(LazyThreadSafetyMode.NONE) { EmojiData.load(context) }
    private var emojiTab = -1

    /** The open tab's emoji, fixed while it's open so recent doesn't reorder under the finger. */
    private var emojiItems = emptyArray<String>()
    private var emojiColumns = 8
    private var emojiScroll = 0f
    private val emojiScroller = OverScroller(context)

    /**
     * The emoji grid dragged sideways toward a neighbouring tab, by this much;
     * and, let go, settling from [pageFrom] to [pageTo] since [pageAt] (-1 when
     * not), with the neighbours' emoji ready.
     */
    private var pageOffset = 0f
    private var pageFrom = 0f
    private var pageTo = 0f
    private var pageAt = -1L
    private var pagePrev: Array<String>? = null
    private var pageNext: Array<String>? = null

    /** The emoji just tapped, shrinking back to size, and since when. */
    private var popIndex = -1
    private var popAt = 0L

    private val searchQuery = StringBuilder()
    private var searchResults = emptyArray<String>()
    private var resultsScroll = 0f
    private val resultsScroller = OverScroller(context)

    /** What the clipboard panel lists. */
    private var clipItems: List<ClipHistory.Item> = emptyList()

    // ---- fingers, and what they hold open

    private val handler = Handler(Looper.getMainLooper())

    /** The fingers down, by their ids. */
    private val pointers = sortedMapOf<Int, Pointer>()
    private var velocity: VelocityTracker? = null

    /** Backspace, held. */
    private var deleteRepeat: Runnable? = null
    private var lastShiftTap = 0L

    /** The key popup: its key, the finger that pressed it, and when it went down and up (0: held). */
    private class Preview(val key: Key, val owner: Pointer, val down: Long) {
        var up = 0L
    }

    private var preview: Preview? = null

    /**
     * A row of choices a finger holds open: a key's accents, an emoji's skin
     * tones, or a copy's pin and delete. The finger slides along it and lets go
     * on one.
     */
    private class Choices(
        val owner: Pointer,
        val items: List<String>,
        /** What was held, which the row opens above. */
        val anchor: RectF,
        val left: Float,
        val cell: Float,
        var selected: Int,
        /** For a key: where the key itself is in the row (after its digit, on the top row). */
        val keyAt: Int?,
        /** For a copy: the copy. */
        val clip: ClipHistory.Item?,
    )

    private var choices: Choices? = null

    /** The strip held: a finger picking from its letters, or the marks above them. */
    private class Magnifier(val owner: Pointer) {
        /** The letter's place along the strip. */
        var rank = -1

        /** Which row the finger is on: the marks, or the letters. */
        var onMarks = false

        /** The rank in the middle of what it shows. */
        val centre get() = rank.coerceIn(MAGNIFIER_SLOTS / 2, Layout.LETTERS - 1 - MAGNIFIER_SLOTS / 2)
    }

    private var magnifier: Magnifier? = null

    private val guide = SwipeGuide(pen, icons, colors, touchSlop, swipeThreshold, band)
    private val lean = Lean(pen)

    /** Set while drawing if anything is still moving, to ask for another frame. */
    private var animating = false

    init {
        isHapticFeedbackEnabled = true
        // Keep the keys clear of the gesture pill or navigation buttons.
        setOnApplyWindowInsetsListener { _, insets ->
            val bottom = navigationHeight(insets)
            if (bottom != bottomInset) {
                bottomInset = bottom
                requestLayout()
            }
            insets
        }
    }

    private fun navigationHeight(insets: WindowInsets): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Whichever is taller: the navigation bar, or its buttons (the keyboard
            // switcher and back), which some phones report separately.
            max(
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                insets.getInsets(WindowInsets.Type.tappableElement()).bottom,
            )
        } else {
            @Suppress("DEPRECATION")
            insets.systemWindowInsetBottom
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
        slide?.animator?.cancel()
        pointers.clear()
        magnifier = null
        deleteRepeat = null
    }

    // ---------------------------------------------------- changing keyboards

    /**
     * The keyboard to show, at once (no slide): [BASE_STRIP], [BASE_FULL] or
     * [BASE_NUMBER]. Closes symbols and emoji.
     */
    fun setBase(b: Int) {
        slide?.animator?.cancel()
        base = b
        symbols = false
        closeEmoji()
        relayout()
    }

    /** The full keyboard's key left of space, and the number pad's top-right key. */
    fun setFieldKeys(alt: String, number: String) = change(alt != altKey || number != numberKey) {
        altKey = alt
        numberKey = number
    }

    fun setSymbols(on: Boolean) {
        if (symbols == on && !emoji) return
        symbols = on
        symbolPage = 0
        closeEmoji()
        relayout()
    }

    /** Opens or closes the emoji panel, which opens on recent, or smileys if none yet. */
    fun setEmoji(on: Boolean) {
        if (emoji == on) return
        closeEmoji()
        emoji = on
        if (on) selectEmojiTab(if (emojiData.items(context, 0).isNotEmpty()) 0 else 1)
        relayout()
    }

    private fun closeEmoji() {
        emoji = false
        emojiSearch = false
        searchShown = false
        clipPanel = false
    }

    /** Slides between the strip and the full keyboard. */
    private fun slideTo(full: Boolean) {
        if (slide != null || symbols || emoji) return
        if (full == (base == BASE_FULL) || base == BASE_NUMBER) return
        animateChange {
            base = if (full) BASE_FULL else BASE_STRIP
            relayout()
        }
    }

    /**
     * Makes a change of keyboard, then slides to it: the top edge moves from the
     * old height to the new one while the old keyboard fades into the new. Both
     * are drawn from pictures taken before and after, and touches wait for the
     * end. Between keyboards of the same height it just switches.
     */
    private fun animateChange(change: () -> Unit) {
        val w = width
        if (w == 0 || slide != null || !isAttachedToWindow) {
            change()
            return
        }
        cancelAllPointers()
        val fromH = contentHeight()
        val from = snapshot(w, fromH)
        change()
        layoutKeys(w)
        val toH = contentHeight()
        if (from == null) return // no picture to slide from: just the change
        if (abs(toH - fromH) < 1f) {
            from.recycle()
            invalidate()
            return
        }
        val s = Slide(from, snapshot(w, toH), fromH, toH)
        slide = s
        s.animator.duration = SLIDE_MS
        s.animator.interpolator = DecelerateInterpolator(1.5f)
        s.animator.addUpdateListener {
            s.progress = it.animatedValue as Float
            invalidate()
        }
        s.animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                slide = null
                s.from.recycle()
                s.to?.recycle()
                relayout()
            }
        })
        requestLayout() // as tall as the taller of the two for the slide
        s.animator.start()
    }

    /** A picture of the keyboard as it is now, [h] tall, or null if it can't be made. */
    private fun snapshot(w: Int, h: Float): Bitmap? = try {
        Bitmap.createBitmap(w, max(1, ceil(h).toInt()), Bitmap.Config.ARGB_8888).also { drawKeyboard(Canvas(it)) }
    } catch (_: OutOfMemoryError) {
        null
    }

    /**
     * Where the app's area ends, from the view's top: below the see-through band
     * and, while sliding, the room the keyboard is growing or shrinking in.
     */
    fun insetTop(): Int {
        val stable = slide?.let { min(it.fromH, it.toH) } ?: contentHeight()
        // From the view's actual height, which may lag a requested change by a frame.
        return max(band, height - bottomInset - stable.toInt())
    }

    /** The bar colour for the navigation area, so it blends with the keyboard. */
    fun backgroundColour(): Int = colors.background

    /** Whether back would leave emoji search (typing it, or its results) or the clipboard. */
    fun canGoBack(): Boolean = emoji && (emojiSearch || searchShown || clipPanel)

    /**
     * Back, as ← or the phone's back does: out of the clipboard, or out of emoji
     * search (from typing it, or from its results) to the tabs. True if it did.
     */
    fun back(): Boolean {
        if (!canGoBack()) return false
        click()
        when {
            clipPanel -> animateChange { setSymbols(true) } // where it was opened from
            emojiSearch -> slideSearch(false)
            else -> {
                searchShown = false
                searchQuery.setLength(0)
                selectEmojiTab(emojiTab)
            }
        }
        return true
    }

    // ---------------------------------------------------------------- layout

    private fun relayout() {
        requestLayout()
        if (width > 0) layoutKeys(width)
        invalidate()
    }

    /** Height of the keyboard itself, without the navigation area under it. */
    private fun contentHeight(): Float {
        slide?.let { return max(it.fromH, it.toH) }
        val full = suggestionHeight + fullRows().size * rowHeight + fnHeight + gap
        return when {
            searching -> 2 * suggestionHeight + KeySets.LETTER_ROWS.size * rowHeight + fnHeight + gap
            emoji -> full + emojiExtra
            symbols -> suggestionHeight + KeySets.SYMBOL_PAGES[0].size * rowHeight + fnHeight + gap
            base == BASE_FULL -> full
            base == BASE_NUMBER -> 4 * numberRowHeight + gap
            // The bottom row keeps the same margin above the navigation area as the standard one.
            else -> suggestionHeight + stripHeight() + (if (compact) 0f else fnHeight) + gap
        }
    }

    /**
     * The strip's height. Compact's is shorter: the letters sit in one narrow
     * band, and with no bottom row the whole keyboard can be smaller.
     */
    private fun stripHeight(): Float = dp(if (compact) 68 else 76)

    /**
     * How much taller the emoji panel is than the full keyboard: a bar's height,
     * for nearly five rows of emoji, and as tall as emoji search (which has a
     * bar more), so going between them moves nothing.
     */
    private val emojiExtra get() = suggestionHeight

    private fun fullRows() = if (numberRow) KeySets.FULL_ROWS else KeySets.LETTER_ROWS

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            band + contentHeight().toInt() + bottomInset,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys(w)
    }

    /** Places every key, the suggestion area and the strip for width [w]. */
    private fun layoutKeys(w: Int) {
        keys.clear()
        preview = null // its key is gone
        choices = null
        for (area in listOf(
            emojiTabsArea, emojiGridArea, searchBarArea, resultsArea, clipBarArea, suggestionArea, stripArea,
        )) area.setEmpty()
        when {
            searching -> layoutEmojiSearch(w)
            emoji -> layoutEmoji(w)
            symbols -> layoutSymbols(w)
            base == BASE_FULL -> layoutFull(w)
            base == BASE_NUMBER -> layoutNumber(w)
            else -> layoutStrip(w)
        }
    }

    private fun layoutStrip(w: Int) {
        val wide = w.toFloat()
        val bottom = suggestionHeight + stripHeight()
        if (compact) {
            // Edge to edge and flush: no background shows between them or around them.
            // Shift and backspace, alike, at either end. Symbols are on the full keyboard
            // (swipe up), and numbers and punctuation in the hold-and-slide-up row.
            addKey(Action.SHIFT, null, 0f, 0f, barKeyWidth, suggestionHeight, flat = false)
            var right = w - barKeyWidth // left edge of the keys on the right
            if (!enterGesture) {
                right -= barKeyWidth
                addKey(Action.ENTER, null, right, 0f, right + barKeyWidth, suggestionHeight, flat = false)
            }
            addKey(Action.DELETE, null, w - barKeyWidth, 0f, wide, suggestionHeight, flat = false)
            suggestionArea.set(barKeyWidth, 0f, right, suggestionHeight)
            // The strip also runs to the bottom, so it reads as the keyboard itself
            // rather than a box inside it.
            stripArea.set(0f, suggestionHeight, wide, bottom)
        } else {
            suggestionArea.set(0f, 0f, wide, suggestionHeight)
            stripArea.set(0f, suggestionHeight, wide, bottom - gap)
            addBottomRow(
                w, bottom, flat = false, textStyle = Style.PLAIN,
                cells = listOf(
                    Cell(1.3f, Action.MODE), Cell(1.1f, Action.SHIFT), Cell(0.9f, text = ","),
                    Cell(4.2f, Action.SPACE), Cell(0.9f, text = "."), Cell(1.3f, Action.DELETE),
                    Cell(1.3f, Action.ENTER),
                ),
            )
        }
        layoutSuggestions()
    }

    /** The full keyboard, below the suggestion bar: a number row, QWERTY, and a bottom row. */
    private fun layoutFull(w: Int) {
        suggestionArea.set(0f, 0f, w.toFloat(), suggestionHeight)
        val bottom = addLetterRows(w, fullRows(), suggestionHeight, shift = true)
        // The comma can be hidden (it's in the suggestion bar); a / or @ for addresses stays.
        addFullBottomRow(w, bottom + gap, if (hideComma && altKey == ",") null else altKey, ".")
        layoutSuggestions()
    }

    /**
     * The symbol keyboard, laid out like the full one but with no suggestion bar
     * or shift: rows of symbols, backspace at the end of the last, and a bottom
     * row with the way back at the left and enter at the right.
     */
    private fun layoutSymbols(w: Int) {
        // The clipboard in the suggestion bar's place, so the keys sit where the letters' do.
        clipBarArea.set(0f, 0f, w.toFloat(), suggestionHeight)
        val page = KeySets.SYMBOL_PAGES[symbolPage]
        val cell = w / 10f
        var y = suggestionHeight
        for (row in page.dropLast(1)) {
            addCharacters(row, 0f, cell, y)
            y += rowHeight
        }
        // The other page's key and backspace, where shift and backspace are on letters.
        val side = 1.5f * cell
        addKey(Action.PAGE, null, gap, y + gap, side - gap, y + rowHeight)
        addCharacters(page.last(), side, (w - 2 * side) / page.last().length, y)
        addKey(Action.DELETE, null, w - side + gap, y + gap, w - gap, y + rowHeight)
        val (alt, end) = KeySets.SYMBOL_ENDS[symbolPage]
        addFullBottomRow(w, y + rowHeight + gap, alt, end)
    }

    /** The number pad: digits in a 3 by 4 block, with a column of other keys. */
    private fun layoutNumber(w: Int) {
        val cw = (w - gap) / 4f
        val grid: List<List<Any>> = listOf(
            listOf("1", "2", "3", numberKey),
            listOf("4", "5", "6", Action.SPACE),
            listOf("7", "8", "9", Action.DELETE),
            listOf(Action.MODE, "0", ".", Action.ENTER),
        )
        grid.forEachIndexed { r, row ->
            row.forEachIndexed { c, id ->
                val l = gap + c * cw
                val t = gap + r * numberRowHeight
                addKey(id as? Action, id as? String, l, t, l + cw - gap, t + numberRowHeight - gap, flat = false)
            }
        }
    }

    /**
     * Emoji search: the query bar, the row of results, the letter rows (backspace
     * but no shift: searches are lowercase), and ABC, space, and search, which
     * shows the results in the panel's grid.
     */
    private fun layoutEmojiSearch(w: Int) {
        searchBarArea.set(0f, 0f, w.toFloat(), suggestionHeight)
        resultsArea.set(0f, suggestionHeight, w.toFloat(), 2 * suggestionHeight)
        val bottom = addLetterRows(w, KeySets.LETTER_ROWS, 2 * suggestionHeight, shift = false)
        addBottomRow(
            w, bottom + gap,
            listOf(Cell(1.5f, Action.LETTERS), Cell(7f, Action.SPACE), Cell(1.5f, Action.SEARCH)),
        )
    }

    /**
     * Tabs on top, the grid where the full keyboard's letter rows are, and a
     * bottom row like its: ABC where ?123 is, backspace where enter is.
     */
    private fun layoutEmoji(w: Int) {
        emojiTabsArea.set(0f, 0f, w.toFloat(), suggestionHeight)
        val rows = fullRows().size * rowHeight + emojiExtra
        emojiGridArea.set(0f, suggestionHeight, w.toFloat(), suggestionHeight + rows)
        emojiColumns = max(6, (w / emojiCell).toInt())
        addBottomRow(
            w, emojiGridArea.bottom + gap,
            listOf(Cell(1.5f, Action.LETTERS), Cell(7f, Action.SPACE), Cell(1.5f, Action.DELETE)),
        )
    }

    /** Rows of keys from [top], with backspace, and maybe shift, either side of the last. Returns their bottom. */
    private fun addLetterRows(w: Int, rows: List<String>, top: Float, shift: Boolean): Float {
        val cell = w / 10f
        rows.forEachIndexed { r, row ->
            val y = top + r * rowHeight
            val left = (w - row.length * cell) / 2f
            if (r == rows.lastIndex) {
                if (shift) addKey(Action.SHIFT, null, gap, y + gap, left - gap, y + rowHeight)
                addKey(Action.DELETE, null, w - left + gap, y + gap, w - gap, y + rowHeight)
            }
            addCharacters(row, left, cell, y)
        }
        return top + rows.size * rowHeight
    }

    /** A key for each character of [row], [cell] wide, from [left]. */
    private fun addCharacters(row: String, left: Float, cell: Float, y: Float) = row.forEachIndexed { i, ch ->
        val l = left + i * cell
        addKey(null, ch.toString(), l, y + gap, l + cell, y + rowHeight)
    }

    /** A key in a bottom row, by how wide it is beside the others. */
    private class Cell(val weight: Float, val action: Action? = null, val text: String? = null)

    /**
     * The full and symbol keyboards' bottom row: the mode key, a field key (or
     * none), emoji, space, [end] and enter.
     */
    private fun addFullBottomRow(w: Int, y: Float, alt: String?, end: String) = addBottomRow(
        w, y,
        listOfNotNull(
            Cell(1.5f, Action.MODE),
            alt?.let { Cell(1f, text = it) },
            Cell(1f, Action.EMOJI),
            // With no comma, space takes its room, and the row balances (?123 ☺ | . ⏎).
            Cell(if (alt == null) 5f else 4f, Action.SPACE),
            Cell(1f, text = end),
            Cell(1.5f, Action.ENTER),
        ),
    )

    private fun addBottomRow(
        w: Int, y: Float, cells: List<Cell>, flat: Boolean = true, textStyle: Style = Style.BARE,
    ) {
        val unit = (w - gap) / cells.fold(0f) { sum, it -> sum + it.weight }
        var left = gap
        for (cell in cells) {
            val right = left + cell.weight * unit
            addKey(cell.action, cell.text, left, y, right - gap, y + fnHeight - gap, flat, textStyle)
            left = right
        }
    }

    private fun addKey(
        action: Action?, text: String?, l: Float, t: Float, r: Float, b: Float,
        flat: Boolean = true, textStyle: Style = Style.BARE,
    ) {
        val style = when (action) {
            null -> textStyle
            Action.ENTER, Action.SEARCH -> Style.ACCENT
            Action.SPACE -> Style.PLAIN
            else -> Style.CONTROL
        }
        keys += Key(action, text, style, RectF(l, t, r, b), flat)
    }

    /** The key at a point, using the space around keys too, so gaps don't swallow taps. */
    private fun keyAt(x: Float, y: Float): Key? {
        fun distance(k: Key): Float {
            val dx = max(0f, max(k.rect.left - x, x - k.rect.right))
            val dy = max(0f, max(k.rect.top - y, y - k.rect.bottom))
            return dx * dx + dy * dy
        }
        return keys.minByOrNull(::distance)?.takeIf { distance(it) <= gap * gap * 4 }
    }

    private fun regionAt(x: Float, y: Float): Region = when {
        emojiTabsArea.contains(x, y) -> Region.EMOJI_TABS
        clipBarArea.contains(x, y) -> Region.CLIP_BAR
        searchBarArea.contains(x, y) -> Region.SEARCH_BAR
        resultsArea.contains(x, y) -> Region.SEARCH_RESULTS
        emojiGridArea.contains(x, y) -> Region.EMOJI_GRID
        suggestionArea.contains(x, y) -> Region.SUGGESTIONS
        !stripArea.isEmpty && y >= stripArea.top - gap && y <= stripArea.bottom + gap / 2 -> Region.STRIP
        keyAt(x, y) != null -> Region.KEY
        else -> Region.NONE
    }

    /**
     * Room kept at each end of the strip, so the first and last letters aren't
     * against the edge. Taps out there still count, as the nearest end.
     */
    private val stripMargin = dp(10)

    /** Strip pixel x to key widths, and back. */
    private fun toKeys(px: Float): Float =
        ((px - stripMargin) / (width - 2 * stripMargin) * Layout.WIDTH).coerceIn(0f, Layout.WIDTH)

    private fun toPx(keys: Float): Float = stripMargin + keys / Layout.WIDTH * (width - 2 * stripMargin)

    // --------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        slide?.let {
            drawSlide(c, it)
            return
        }
        animating = lean.step(pointers.values.lastOrNull(::swipingSideways))
        c.save()
        c.translate(0f, band.toFloat()) // the keyboard starts below the see-through band
        drawKeyboard(c)
        c.restore()
        if (animating) postInvalidateOnAnimation()
    }

    /** [t] of [length] milliseconds as 0 to 1, noting a frame is wanted until 1. */
    private fun progress(t: Long, length: Long): Float {
        if (t < length) animating = true
        return (t / length.toFloat()).coerceIn(0f, 1f)
    }

    /** The keyboard, from its top below the band, with whatever the fingers are doing. */
    private fun drawKeyboard(c: Canvas) {
        paint.color = colors.background
        c.drawRect(0f, 0f, width.toFloat(), keyboardHeight().toFloat(), paint)
        when {
            searching -> drawEmojiSearch(c)
            emoji -> drawEmoji(c)
            magnifier == null && !suggestionArea.isEmpty -> drawSuggestions(c)
            symbols -> drawClipBar(c)
        }
        if (!stripArea.isEmpty) drawStrip(c)
        if (searching || !emoji && (symbols || base == BASE_FULL)) drawBands(c)
        val down = pointers.values.firstOrNull { it.region == Region.KEY && !it.cancelled && !it.swiping }
        for (k in keys) drawKey(c, k, down?.key === k)
        preview?.let { drawPreview(c, it) }
        choices?.let { drawChoices(c, it) }
        val held = magnifier
        if (held != null) {
            drawMagnifier(c, held)
        } else if (swipeGuide) {
            val p = pointers.values.firstOrNull {
                !it.cancelled && (it.region == Region.STRIP || it.region == Region.KEY && it.swiping)
            }
            if (p != null && guide.draw(
                    c, p, width.toFloat(), keyboardHeight().toFloat(), enterLabel.takeIf { enterGesture },
                )
            ) animating = true
        }
    }

    /** The keyboard's height, navigation area included, without the band above it. */
    private fun keyboardHeight(): Int = height - band

    /**
     * Mid-slide: the keyboard's top edge moves from the old height to the new,
     * the old keyboard fading into the new. Where both are alike (the suggestion
     * bar), nothing changes.
     */
    private fun drawSlide(c: Canvas, s: Slide) {
        val w = width.toFloat()
        val bottom = band + max(s.fromH, s.toH)
        val edge = bottom - (s.fromH + (s.toH - s.fromH) * s.progress)
        paint.color = colors.background
        c.drawRect(0f, edge, w, height.toFloat(), paint)
        c.save()
        c.clipRect(0f, edge, w, bottom)
        // The old one as it was, the new one over it, and the old one's extra
        // height fading to background: old (1 - t) plus new t everywhere.
        c.drawBitmap(s.from, 0f, edge, null)
        paint.alpha = (255 * s.progress).toInt()
        if (s.to != null) c.drawBitmap(s.to, 0f, edge, paint)
        if (s.fromH > s.toH) c.drawRect(0f, edge + s.toH, w, edge + s.fromH, paint)
        paint.alpha = 255
        c.restore()
    }

    /**
     * The full and symbol keyboards' rows, as bands of shade, alternating, the
     * middle letter row lighter: no boxes or lines between keys.
     */
    private fun drawBands(c: Canvas) {
        val top = if (searching) 2 * suggestionHeight else suggestionHeight
        val rows = when {
            searching -> KeySets.LETTER_ROWS.size
            symbols -> KeySets.SYMBOL_PAGES[symbolPage].size
            else -> fullRows().size
        }
        // Counted from the last row, so the middle letter row is light with or without numbers.
        for (r in 0 until rows) {
            paint.color = if ((rows - r) % 2 == 0) colors.bandLight else colors.bandDark
            val t = top + r * rowHeight
            c.drawRect(0f, t, width.toFloat(), t + rowHeight, paint)
        }
    }

    // ------------------------------------------------------------------ keys

    private fun drawKey(c: Canvas, k: Key, pressed: Boolean) {
        if (magnifier != null && k.rect.top < suggestionHeight) return // under the magnifier
        if (k.style == Style.BARE && k.text != null) {
            if (numberPad) drawDigit(c, k, k.text, pressed) else drawCharacter(c, k, k.text)
            return
        }
        var bg = colors.key
        var fg = colors.text
        if (k.style == Style.ACCENT) {
            bg = colors.enter
            fg = colors.enterText
        } else if (k.style == Style.CONTROL) {
            bg = colors.keyAlt // shift on shows as a filled arrow, not a lit key
        }
        if (k.flat) {
            // No box: enter shows in the accent colour instead.
            if (pressed) {
                paint.color = colors.key
                c.drawRect(k.rect, paint)
            }
            fg = if (k.style == Style.ACCENT || k.action == Action.SHIFT) colors.accent else colors.text
        } else {
            paint.color = if (pressed) blend(bg, fg, 0.18f) else bg
            c.drawRect(k.rect, paint)
        }
        paint.color = fg
        stroke.color = fg
        val x = k.rect.centerX()
        val y = k.rect.centerY()
        if (k.text != null) {
            paint.textSize = sp(if (k.text == "," || k.text == ".") 19 else 17)
            pen.centred(c, k.text, x, y)
        } else if (k.action != null) {
            drawAction(c, k, k.action, x, y)
        }
    }

    /** The number pad's: big, and lit while pressed instead of a preview above it. */
    private fun drawDigit(c: Canvas, k: Key, text: String, pressed: Boolean) {
        if (pressed) {
            paint.color = colors.key
            c.drawRect(k.rect, paint)
        }
        paint.color = colors.text
        paint.textSize = sp(30)
        pen.centred(c, text, k.rect.centerX(), k.rect.centerY())
    }

    /** A letter or symbol on the full or symbol keyboard. */
    private fun drawCharacter(c: Canvas, k: Key, text: String) {
        paint.color = colors.text
        if (pointers.values.any { it.cursoring }) paint.alpha = 60 // a trackpad while the cursor moves
        paint.textSize = sp(
            when {
                // Letters a little larger than the number row, the comma and period as large; symbols between.
                text == "," || text == "." -> 24
                symbols || base != BASE_FULL -> 22
                isLetter(text) -> 24
                text[0] in '0'..'9' -> 21
                else -> 22
            },
        )
        if (isLetter(text)) paint.typeface = pen.light
        val x = k.rect.centerX()
        val y = k.rect.centerY()
        pen.centred(c, shown(text), x + lean.at(x, y), y)
        paint.typeface = pen.regular
        paint.alpha = 255
        // A hint of the digit a top-row letter gives when held.
        val digit = digitFor(k) ?: return
        paint.textSize = sp(10)
        paint.color = colors.textDim
        paint.alpha = 150
        pen.centred(c, digit, k.rect.right - dp(8), k.rect.top + dp(10))
        paint.alpha = 255
    }

    private fun drawAction(c: Canvas, k: Key, action: Action, x: Float, y: Float) {
        when (action) {
            Action.MODE -> drawKeyLabel(c, if (!symbols) "?123" else if (base == BASE_NUMBER) "123" else "abc", x, y)
            Action.PAGE -> drawKeyLabel(c, if (symbolPage == 0) "=\\<" else "?123", x, y)
            Action.LETTERS -> drawKeyLabel(c, "ABC", x, y)
            Action.EMOJI -> {
                paint.textSize = sp(if (k.flat) 27 else 20)
                pen.centred(c, KeySets.EMOJI_MARK, x, y)
            }
            Action.SHIFT -> icons.shift(c, x, y, on = shift != SHIFT_OFF, locked = shift == SHIFT_LOCK)
            Action.DELETE -> if (k.flat) {
                // Without a box around it, the icon alone has to read as the key.
                c.save()
                c.scale(1.17f, 1.17f, x, y)
                stroke.strokeWidth = dp(Pen.LINE_DP) / 1.17f * 1.15f // only a little bolder
                icons.backspace(c, x, y)
                stroke.strokeWidth = dp(Pen.LINE_DP)
                c.restore()
            } else {
                icons.backspace(c, x, y)
            }
            Action.SPACE -> if (k.flat) drawFlatSpace(c, k, x, y)
            Action.SEARCH -> icons.search(c, x, y)
            Action.ENTER -> icons.enter(c, x, y, enterLabel)
        }
    }

    private fun drawKeyLabel(c: Canvas, text: String, x: Float, y: Float) {
        paint.textSize = sp(13)
        pen.centred(c, text, x, y)
    }

    /** Space without a box: a thin bracket, or arrows while it moves the cursor. */
    private fun drawFlatSpace(c: Canvas, k: Key, x: Float, y: Float) {
        if (pointers.values.any { it.cursoring }) {
            paint.color = colors.accent
            icons.cursorArrows(c, x, y)
            return
        }
        val half = min(k.rect.width() * 0.28f, dp(48))
        val h = dp(6)
        val bottom = y + dp(4)
        stroke.color = blend(colors.background, colors.text, 0.6f)
        stroke.strokeWidth = dp(1.4f)
        path.reset()
        path.moveTo(x - half, bottom - h)
        path.lineTo(x - half, bottom)
        path.lineTo(x + half, bottom)
        path.lineTo(x + half, bottom - h)
        c.drawPath(path, stroke)
        stroke.strokeWidth = dp(Pen.LINE_DP)
    }

    /** A key's text as shown: letters in capitals while shift is on. Searches are lowercase, whatever the shift. */
    private fun shown(text: String): String =
        if (isLetter(text) && shift != SHIFT_OFF && !searching) text.uppercase() else text

    /** The digit a top-row letter offers when held, with the number row hidden; else null. */
    private fun digitFor(k: Key): String? {
        if (numberRow || symbols || k.text?.length != 1) return null
        return KeySets.NUMBER_ROW.getOrNull(KeySets.TOP_ROW.indexOf(k.text[0]))?.toString()
    }

    // ------------------------------------------------------- the key popup

    /** Shows the popup for a key just pressed by [p], if it has one. */
    private fun showPreview(p: Pointer) {
        if (p.key?.style == Style.BARE && !numberPad) preview = Preview(p.key, p, SystemClock.uptimeMillis())
    }

    /** The finger that brought up the popup lifted or slid off: it lingers, then fades. */
    private fun releasePreview(p: Pointer) {
        val preview = preview ?: return
        if (p !== preview.owner || preview.up != 0L) return
        preview.up = SystemClock.uptimeMillis()
        invalidate()
    }

    /**
     * The pressed key rising out of the keyboard: one shape, the key itself and a
     * wider box above it joined by sloping sides, corners slightly softened, in a
     * lighter key colour with the letter large in the text colour, over a soft
     * shadow. It grows in, and stays a moment after the finger lifts so fast
     * typing still shows each key, then fades. The top row's reaches into the
     * see-through band above the keyboard.
     */
    private fun drawPreview(c: Canvas, shownKey: Preview) {
        val now = SystemClock.uptimeMillis()
        val grown = min(1f, (now - shownKey.down) / PREVIEW_GROW_MS.toFloat())
        var alpha = 1f
        if (shownKey.up != 0L) {
            val since = now - shownKey.up
            if (since >= PREVIEW_LINGER_MS + PREVIEW_FADE_MS) {
                preview = null
                return
            }
            if (since > PREVIEW_LINGER_MS) alpha = 1f - (since - PREVIEW_LINGER_MS) / PREVIEW_FADE_MS.toFloat()
        }
        if (grown < 1f || shownKey.up != 0L) postInvalidateOnAnimation()
        val grow = 1f - (1f - grown) * (1f - grown) // ease out
        alpha *= min(1f, 0.6f + grow)

        val r = shownKey.key.rect
        val w = max(r.width() + dp(16), dp(52))
        val l = max(0f, min(width - w, r.centerX() - w / 2f))
        val t = popupTop(r)
        val b = r.top - popupNeck(r, t) // the box's bottom, where the neck starts
        path.reset()
        path.moveTo(l, t)
        path.lineTo(l + w, t)
        path.lineTo(l + w, b)
        path.lineTo(r.right, r.top)
        path.lineTo(r.right, r.bottom)
        path.lineTo(r.left, r.bottom)
        path.lineTo(r.left, r.top)
        path.lineTo(l, b)
        path.close()

        c.save()
        val scale = 0.9f + 0.1f * grow
        c.scale(scale, scale, r.centerX(), r.bottom)
        drawPopup(c, alpha)
        paint.color = colors.text
        paint.alpha = (255 * alpha).toInt()
        paint.typeface = pen.medium
        paint.textSize = sp(32)
        pen.centred(c, shown(shownKey.key.text.orEmpty()), l + w / 2f, (t + b) / 2f)
        paint.typeface = pen.regular
        paint.alpha = 255
        c.restore()
    }

    /**
     * A popup's box reaches up to here from key [r], then a neck slopes in to the
     * key's top. Short of room (the symbols' top row), the neck gives way first.
     */
    private fun popupTop(r: RectF): Float = max(-band.toFloat(), r.top - dp(68))

    private fun popupNeck(r: RectF, top: Float): Float = (r.top - top - dp(40)).coerceIn(dp(8), dp(22))

    /** The popup's shape, in [path], over its shadow. */
    private fun drawPopup(c: Canvas, alpha: Float) {
        paint.color = colors.preview
        paint.alpha = (255 * alpha).toInt()
        paint.setShadowLayer(dp(8), 0f, dp(3), (0x80 * alpha).toInt() shl 24)
        paint.pathEffect = popupCorners
        c.drawPath(path, paint)
        paint.pathEffect = null
        paint.clearShadowLayer()
    }

    // ---------------------------------------------------- choices, held open

    /** Holding a key with alternatives: its popup widens into a row of them. */
    private fun openKeyChoices(p: Pointer) {
        p.longPress = null
        val key = p.key ?: return
        if (p.cancelled || p.swiping || key.text == null) return
        val upper = shift != SHIFT_OFF
        val alternates = KeySets.ALTERNATES[key.text].orEmpty().map {
            if (upper && it.length == 1) it[0].uppercaseChar().toString() else it
        }
        // A top-row letter's digit comes first, over the key, as on Gboard.
        val digit = digitFor(key)
        openChoices(
            p, listOfNotNull(digit, shown(key.text)) + alternates, 0, key.rect,
            cell = key.rect.width().coerceIn(dp(36), dp(44)),
            keyAt = if (digit == null) 0 else 1,
        )
    }

    /** Holding an emoji that takes a skin tone: a row of its six tones. */
    private fun openToneChoices(p: Pointer) {
        p.longPress = null
        if (p.cancelled || p.scrolling) return
        val i = emojiIndexAt(p.downX, p.downY)
        if (i < 0) return
        val tones = EmojiTones.get(context)
        val forms = tones.forms(emojiItems[i]) ?: return // no tones: an ordinary tap when it lifts
        val g = emojiGridArea
        val cw = g.width() / emojiColumns
        val l = g.left + i % emojiColumns * cw
        val t = g.top + i / emojiColumns * emojiRowHeight - emojiScroll
        val anchor = RectF(l, max(g.top, t), l + cw, t + emojiRowHeight)
        openChoices(p, forms.asList(), tones.toneOf(emojiItems[i]), anchor, cell = max(dp(44), cw))
    }

    /** Held on a copy: pin (or unpin) it, or delete it. */
    private fun openClipChoices(p: Pointer) {
        p.longPress = null
        if (p.cancelled || p.scrolling) return
        val i = clipIndexAt(p.downX, p.downY)
        if (i < 0) return
        val item = clipItems[i]
        val t = emojiGridArea.top + i * clipRowHeight - emojiScroll
        val anchor = RectF(p.downX - dp(1), max(emojiGridArea.top, t), p.downX + dp(1), t + clipRowHeight)
        openChoices(p, listOf(if (item.pinned) "Unpin" else "Pin", "Delete"), 0, anchor, cell = dp(84), clip = item)
    }

    private fun openChoices(
        p: Pointer, items: List<String>, selected: Int, anchor: RectF, cell: Float,
        keyAt: Int? = null, clip: ClipHistory.Item? = null,
    ) {
        preview = null
        // The first choice over the anchor, the rest to its right, kept on screen.
        val total = items.size * cell + 2 * dp(4)
        val left = max(dp(2), min(width - total - dp(2), anchor.centerX() - cell / 2f - dp(4)))
        choices = Choices(p, items, RectF(anchor), left, cell, selected, keyAt, clip).also { updateChoice(it, p.x) }
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    /** The choice under the finger, along the row; past either end, that end. */
    private fun updateChoice(row: Choices, x: Float) {
        val i = floor((x - row.left - dp(4)) / row.cell).toInt().coerceIn(row.items.indices)
        if (i == row.selected) return
        row.selected = i
        invalidate()
    }

    /** The finger holding the row lifted: do what it was on. */
    private fun commitChoice(row: Choices) {
        choices = null
        invalidate()
        val listener = listener ?: return
        val p = row.owner
        if (p.cancelled) return
        click()
        val pick = row.items[row.selected]
        if (row.clip != null) {
            val history = clipHistory ?: return
            if (row.selected == 0) history.setPinned(row.clip, !row.clip.pinned) else history.remove(row.clip)
            history.save()
            refreshClips()
        } else if (row.keyAt != null) {
            if (row.selected == row.keyAt) p.key?.let(::keyUp) else listener.onText(pick)
        } else {
            // A tone picked is the tone from now on, for every emoji that takes one.
            if (!incognito) {
                Prefs.setSkinTone(context, row.selected)
                emojiData.use(context, pick)
            }
            if (searchShown) {
                emojiItems = emojiData.search(context, searchQuery.toString())
            } else if (emojiTab != 0) {
                emojiItems = emojiData.items(context, emojiTab)
            }
            listener.onEmoji(pick)
        }
    }

    /**
     * The row of choices. For a key, the popup grown wide, still joined to the
     * key by its sloping neck; for an emoji or a copy, a box just above it. The
     * choice under the finger is lit in the accent.
     */
    private fun drawChoices(c: Canvas, row: Choices) {
        val r = row.anchor
        val pad = dp(4)
        val l = row.left
        val right = l + row.items.size * row.cell + 2 * pad
        val t: Float
        val b: Float
        path.reset()
        if (row.keyAt != null) {
            t = popupTop(r)
            b = r.top - popupNeck(r, t)
            path.moveTo(l, t)
            path.lineTo(right, t)
            path.lineTo(right, b)
            path.lineTo(min(right, r.right + dp(8)), b)
            path.lineTo(r.right, r.top)
            path.lineTo(r.right, r.bottom)
            path.lineTo(r.left, r.bottom)
            path.lineTo(r.left, r.top)
            path.lineTo(max(l, r.left - dp(8)), b)
            path.lineTo(l, b)
            path.close()
        } else {
            t = max(-band.toFloat(), r.top - dp(4) - dp(54))
            b = t + dp(54)
            path.addRect(l, t, right, b, Path.Direction.CW)
        }
        drawPopup(c, 1f)

        paint.textSize = sp(if (row.clip != null) 16 else if (row.keyAt != null) 24 else 26)
        paint.typeface = pen.medium
        row.items.forEachIndexed { i, item ->
            val left = l + pad + i * row.cell
            val on = i == row.selected
            if (on) {
                paint.color = colors.accent
                c.drawRect(left + dp(2), t + dp(4), left + row.cell - dp(2), b - dp(4), paint)
            }
            paint.color = if (on) colors.accentText else colors.text // colour emoji ignore it
            pen.centred(c, item, left + row.cell / 2f, (t + b) / 2f)
        }
        paint.typeface = pen.regular
    }

    // ---------------------------------------------------- the suggestion bar

    /**
     * What the suggestion bar shows, left to right; empty strings are skipped.
     * [highlight] is the item drawn boxed and bold (what space will type), or -1.
     * Items are as wide as their text, but at least the bar's width over [slots];
     * past the bar's width, it scrolls. The item at [clip] (or none, -1) is a
     * copy to paste, shown with an icon.
     */
    fun setSuggestions(items: Array<String>, highlight: Int, slots: Int, clip: Int = -1) {
        clipSlot = clip
        suggestions = items.clone()
        highlighted = highlight
        suggestionSlots = max(1, slots)
        suggestionScroll = 0f
        scroller.forceFinished(true)
        layoutSuggestions()
        invalidate()
    }

    private fun layoutSuggestions() {
        val n = suggestions.size
        slotLeft = FloatArray(n)
        slotRight = FloatArray(n)
        val area = suggestionArea.width()
        if (area <= 0) return
        paint.textSize = sp(17)
        val widths = FloatArray(n) { i ->
            if (suggestions[i].isEmpty()) return@FloatArray 0f
            paint.typeface = if (i == highlighted) pen.medium else pen.regular
            max(area / suggestionSlots, paint.measureText(suggestions[i]) + dp(28) + if (i == clipSlot) dp(26) else 0f)
        }
        paint.typeface = pen.regular
        // Share out any room left, so a short list still fills the bar.
        val total = widths.fold(0f, Float::plus)
        val count = widths.count { it > 0 }
        val extra = if (total < area && count > 0) (area - total) / count else 0f
        var x = 0f
        for (i in 0 until n) {
            slotLeft[i] = x
            if (widths[i] > 0) x += widths[i] + extra
            slotRight[i] = x
        }
        suggestionWidth = x
    }

    /** The suggestion under screen x, or -1. */
    private fun suggestionAt(screenX: Float): Int {
        val x = screenX - suggestionArea.left + suggestionScroll
        return suggestions.indices.indexOfFirst {
            x >= slotLeft[it] && x < slotRight[it] && suggestions[it].isNotEmpty()
        }
    }

    private fun maxSuggestionScroll(): Float = max(0f, suggestionWidth - suggestionArea.width())

    private fun drawSuggestions(c: Canvas) {
        val area = suggestionArea
        paint.color = colors.bar
        c.drawRect(area, paint)
        if (suggestions.isEmpty()) return
        c.save()
        c.clipRect(area)
        paint.textSize = sp(17)
        for (i in suggestions.indices) {
            val left = area.left + slotLeft[i] - suggestionScroll
            val right = area.left + slotRight[i] - suggestionScroll
            if (suggestions[i].isEmpty() || right < area.left || left > area.right) continue
            drawSuggestion(c, i, left, right)
        }
        paint.typeface = pen.regular

        // Fade the edges where there is more to scroll to.
        val clear = colors.bar and 0x00FFFFFF
        if (suggestionScroll < maxSuggestionScroll() - 1) fadeEdge(c, area.right - dp(28), clear, colors.bar)
        if (suggestionScroll > 1) fadeEdge(c, area.left, colors.bar, clear)
        c.restore()
    }

    private fun drawSuggestion(c: Canvas, i: Int, left: Float, right: Float) {
        val text = suggestions[i]
        val x = (left + right) / 2f
        val y = suggestionHeight / 2f
        val best = i == highlighted
        paint.typeface = if (best) pen.medium else pen.regular
        if (best) {
            // What space will type sits in a box.
            paint.color = colors.tonal
            c.drawRect(left, 0f, right, suggestionHeight, paint)
            paint.color = colors.tonalText
        } else {
            paint.color = if (suggestionSlots > 3) colors.text else colors.textDim
        }
        if (i == clipSlot) {
            // A copy to paste: the clipboard icon, then the text.
            val shown = pen.ellipsize(text, suggestionArea.width() - dp(60))
            val cx = x + dp(13)
            paint.color = colors.text
            pen.centred(c, shown, cx, y + dp(0.5f))
            stroke.color = colors.textDim
            icons.clipboard(c, cx - paint.measureText(shown) / 2f - dp(16), y, dp(8), colors.bar)
            stroke.color = colors.text
        } else {
            pen.centred(c, pen.ellipsize(text, suggestionArea.width() - dp(28)), x, y + dp(0.5f))
        }
    }

    private fun fadeEdge(c: Canvas, left: Float, from: Int, to: Int) {
        val right = left + dp(28)
        fade.shader = LinearGradient(left, 0f, right, 0f, from, to, Shader.TileMode.CLAMP)
        c.drawRect(left, 0f, right, suggestionHeight, fade)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            suggestionScroll = scroller.currX.toFloat()
            postInvalidateOnAnimation()
        }
        if (emojiScroller.computeScrollOffset()) {
            emojiScroll = emojiScroller.currY.toFloat()
            postInvalidateOnAnimation()
        }
        if (resultsScroller.computeScrollOffset()) {
            resultsScroll = resultsScroller.currX.toFloat()
            postInvalidateOnAnimation()
        }
    }

    // ------------------------------------------------------------- the strip

    /** Positions of the current word's taps, in key widths, to mark them on the strip. */
    fun setTapMarks(xs: List<Float>) {
        tapMarks = xs.toList()
        invalidate()
    }

    private fun drawStrip(c: Canvas) {
        val s = stripArea
        paint.color = colors.strip
        c.drawRect(s, paint)
        // In compact, the strip's colour carries on under the gesture pill.
        if (compact) c.drawRect(s.left, s.bottom, s.right, keyboardHeight().toFloat(), paint)

        // Small marks along the top, each above the letter whose magnifier slot holds it,
        // to show where to hold for them. Only a guide: a tap there types a letter.
        paint.textSize = sp(11)
        paint.color = blend(colors.strip, colors.textDim, 0.6f)
        // As much room above them as the strip keeps at its sides.
        val marksY = s.top + stripMargin + dp(4)
        KeySets.MARKS.forEachIndexed { rank, mark ->
            pen.centred(c, mark, toPx(Layout.x(Layout.atRank(rank))), marksY)
        }

        // The nearest letter to a finger tapping the strip, in the accent colour.
        val tapping = pointers.values.lastOrNull { isStripTap(it) }
        val pressed = if (tapping == null) -1 else Layout.nearest(toKeys(tapping.downX))

        // One line of letters. Each keeps its QWERTY row as a small stagger, about a
        // third of a letter, and a colour (light at the top, toward the accent at
        // the bottom), to help find it without reading as three rows.
        // Centred between the marks above and the tap dots below.
        val middle = (marksY + dp(5) + s.bottom - dp(10.5f)) / 2f
        paint.textSize = sp(19)
        val a = if (shift != SHIFT_OFF) 'A' else 'a'
        for (letter in 0 until Layout.LETTERS) {
            val row = Layout.row(letter)
            if (letter == pressed) {
                paint.color = colors.accent
                paint.typeface = pen.medium
            } else {
                paint.color = colors.rows[row]
            }
            val x = toPx(Layout.x(letter))
            val y = middle + (row - 1) * dp(6.5f)
            pen.centred(c, (a + letter).toString(), x + lean.at(x, y), y)
            paint.typeface = pen.regular
        }

        // Where this word's taps landed, as dots along the bottom of the strip.
        paint.color = colors.accent
        tapMarks.forEachIndexed { i, x ->
            paint.alpha = 90 + 165 * (i + 1) / tapMarks.size
            c.drawCircle(toPx(x), s.bottom - dp(7), dp(3.5f), paint)
        }
        paint.alpha = 255
    }

    /** A finger on the strip that would type a letter if let go now. */
    private fun isStripTap(p: Pointer) = p.region == Region.STRIP && !p.cancelled && magnifier?.owner !== p &&
        abs(p.dx) <= swipeThreshold && abs(p.dy) <= swipeThreshold

    /** A finger swiping sideways (on the strip, or from a key), so the characters lean after it. */
    private fun swipingSideways(p: Pointer): Boolean {
        if (p.cancelled || magnifier?.owner === p) return false
        if (if (p.region == Region.KEY) !p.swiping else p.region != Region.STRIP) return false
        return abs(p.dx) > touchSlop && abs(p.dx) > abs(p.dy)
    }

    // --------------------------------------------------------- the magnifier

    private fun startMagnifier(p: Pointer) {
        p.longPress = null
        if (magnifier != null) return // one at a time
        magnifier = Magnifier(p).also(::updateMagnifier)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    /**
     * The finger's movement steps through the magnifier: sideways along the row,
     * and up about a row's height to the marks (back down for letters).
     *
     * Sideways, the pick isn't tied to the spot under the finger: reaching the
     * screen's edge always reaches the last option on that side, however near the
     * edge the hold began (see [magnifierSteps]). The magnifier scrolls to keep
     * the pick in view.
     */
    private fun updateMagnifier(m: Magnifier) {
        val p = m.owner
        val start = Layout.rankOf(Layout.nearest(toKeys(p.downX)))
        val margin = dp(12)
        val rank = if (p.dx >= 0) {
            start + magnifierSteps(p.dx, max(1f, width - margin - p.downX), Layout.LETTERS - 1 - start)
        } else {
            start - magnifierSteps(-p.dx, max(1f, p.downX - margin), start)
        }.coerceIn(0, Layout.LETTERS - 1)
        val onMarks = p.dy < -suggestionHeight * 0.6f
        if (rank == m.rank && onMarks == m.onMarks) return
        m.rank = rank
        m.onMarks = onMarks
        invalidate()
    }

    /**
     * How many options a move of [d] goes past, when [room] is the space to the
     * screen's edge and [remaining] the options left that way.
     *
     * Steady steps of [magnifierStep] near the finger. If they wouldn't reach
     * the last option by the edge, they cover only the first 60% of the room, and the
     * options left are spread evenly over the rest, so the edge still reaches the end.
     * A step needs 60% of its distance before it counts.
     */
    private fun magnifierSteps(d: Float, room: Float, remaining: Int): Int {
        if (remaining <= 0) return 0
        val step = magnifierStep
        if (room >= remaining * step) return min(remaining, floor(d / step + 0.4f).toInt())
        val near = min(remaining - 1, floor(room * 0.6f / step).toInt())
        val nearRoom = near * step
        if (d <= nearRoom) return floor(d / step + 0.4f).toInt()
        val far = (room - nearRoom) / (remaining - near)
        return min(remaining, near + floor((d - nearRoom) / far + 0.4f).toInt())
    }

    /** The finger holding the magnifier lifted: type what it was on. */
    private fun commitMagnifier(m: Magnifier) {
        magnifier = null
        click()
        when {
            !m.onMarks -> listener?.onExactLetter(Layout.atRank(m.rank))
            KeySets.MARKS[m.rank] == KeySets.EMOJI_STAR -> animateChange { setEmoji(true) }
            else -> listener?.onText(KeySets.MARKS[m.rank])
        }
    }

    /**
     * Two rows: letters over the top bar, and the marks above them in the
     * see-through band above the keyboard, nine of each around where the strip
     * was held. The row the finger is on is bright, with its pick in the accent
     * colour; the other row is dimmed.
     */
    private fun drawMagnifier(c: Canvas, m: Magnifier) {
        val h = suggestionHeight
        paint.color = blend(colors.bar, 0xFF000000.toInt(), 0.25f)
        c.drawRect(0f, -h, width.toFloat(), 0f, paint)
        paint.color = colors.bar
        c.drawRect(0f, 0f, width.toFloat(), h, paint)
        val a = if (shift != SHIFT_OFF) 'A' else 'a'
        drawMagnifierRow(c, m, -h, m.onMarks) { KeySets.MARKS[it] }
        drawMagnifierRow(c, m, 0f, !m.onMarks) { (a + Layout.atRank(it)).toString() }
    }

    private fun drawMagnifierRow(c: Canvas, m: Magnifier, top: Float, active: Boolean, label: (Int) -> String) {
        val slot = width / MAGNIFIER_SLOTS.toFloat()
        paint.textSize = sp(if (active) 20 else 16)
        for (s in 0 until MAGNIFIER_SLOTS) {
            val rank = m.centre - MAGNIFIER_SLOTS / 2 + s
            val x = slot * s + slot / 2f
            if (active && rank == m.rank) {
                paint.color = colors.accent
                c.drawRect(x - slot / 2f, top, x + slot / 2f, top + suggestionHeight, paint)
                paint.color = colors.accentText
            } else {
                paint.color = if (active) colors.text else colors.textDim
                paint.alpha = if (active) 255 else 170
            }
            pen.centred(c, label(rank), x, top + suggestionHeight / 2f)
            paint.alpha = 255
        }
    }

    // ------------------------------------------------------- the emoji panel

    private fun selectEmojiTab(tab: Int) {
        emojiTab = tab.coerceIn(0, emojiData.tabs() - 1)
        showInGrid(emojiData.items(context, emojiTab))
    }

    private fun showInGrid(items: Array<String>) {
        emojiItems = items
        emojiScroll = 0f
        emojiScroller.forceFinished(true)
        invalidate()
    }

    /** A little under the cell width, so a part of the next row shows: there's more below. */
    private val emojiRowHeight = dp(48)

    private fun maxEmojiScroll(): Float {
        val content = if (clipPanel) {
            clipItems.size * clipRowHeight
        } else {
            (emojiItems.size + emojiColumns - 1) / emojiColumns * emojiRowHeight
        }
        return max(0f, content - emojiGridArea.height())
    }

    private fun emojiIndexAt(x: Float, y: Float): Int {
        val g = emojiGridArea
        if (!g.contains(x, y)) return -1
        val col = ((x - g.left) / (g.width() / emojiColumns)).toInt()
        val row = ((y - g.top + emojiScroll) / emojiRowHeight).toInt()
        val i = row * emojiColumns + min(col, emojiColumns - 1)
        return if (i < emojiItems.size) i else -1
    }

    /** A finger held still on the emoji grid or clipboard, to highlight what it will pick. */
    private fun pressedInGrid(): Pointer? =
        pointers.values.firstOrNull { it.region == Region.EMOJI_GRID && !it.scrolling && !it.paging && !it.cancelled }

    /** The tabs, the open tab in the accent colour (or the search's query), and the grid under them. */
    private fun drawEmoji(c: Canvas) {
        paint.color = colors.bar
        c.drawRect(emojiTabsArea, paint)
        if (clipPanel) {
            drawClipPanel(c)
            return
        }
        if (searchShown) drawQueryBar(c, emojiTabsArea, typing = false) else drawTabs(c, emojiTabsArea)
        // The grid on the lighter band, so the flat bottom row stands apart.
        paint.color = colors.bandLight
        c.drawRect(emojiGridArea, paint)
        drawEmojiGrid(c, emojiGridArea)
    }

    /** The emoji tabs: the magnifier for search first, then a cell per tab, as line icons. */
    private fun drawTabs(c: Canvas, t: RectF) {
        val n = emojiData.tabs()
        val tw = t.width() / (n + 1)
        val dim = blend(colors.bar, colors.textDim, 0.75f)
        pen.roundLines(true)
        stroke.color = dim
        icons.search(c, t.left + tw / 2f, t.centerY())
        for (i in 0 until n) {
            val color = if (i == emojiTab) colors.accent else dim
            stroke.color = color
            paint.color = color
            icons.tab(c, i, t.left + (i + 1.5f) * tw, t.centerY(), dp(9))
        }
        pen.roundLines(false)
        stroke.color = colors.text
    }

    /** The grid of the open tab's emoji (or the search's), scrolled, the pressed one larger. */
    private fun drawEmojiGrid(c: Canvas, g: RectF) {
        val now = SystemClock.uptimeMillis()
        if (pageAt >= 0) {
            // Settling after a sideways drag: on to the next tab, or back.
            val t = progress(now - pageAt, PAGE_MS)
            val eased = 1f - (1f - t) * (1f - t) * (1f - t)
            pageOffset = pageFrom + (pageTo - pageFrom) * eased
            if (t >= 1f) finishPaging()
        }
        c.save()
        c.clipRect(g)
        drawGridPage(c, g, emojiItems, emojiScroll, pageOffset, now)
        val offset = pageOffset
        pageNext?.let { if (offset < 0) drawGridPage(c, g, it, 0f, offset + g.width(), now) }
        pagePrev?.let { if (offset > 0) drawGridPage(c, g, it, 0f, offset - g.width(), now) }
        c.restore()
    }

    /** Ends a sideways settle at once: on the tab it was heading for. */
    private fun finishPaging() {
        if (pageAt < 0) return
        val dir = if (pageTo < 0) 1 else if (pageTo > 0) -1 else 0
        pageAt = -1
        pageOffset = 0f
        pagePrev = null
        pageNext = null
        if (dir != 0) selectEmojiTab(emojiTab + dir)
    }

    /**
     * One tab's emoji (or a search's), scrolled and shifted sideways by [dx]. On
     * the open one, the emoji held grows a little; one just tapped shrinks back
     * from it.
     */
    private fun drawGridPage(c: Canvas, g: RectF, items: Array<String>, scroll: Float, dx: Float, now: Long) {
        if (items.isEmpty()) {
            drawEmpty(c, g, if (searchShown) "No emoji found" else RECENT_HINT, dx)
            return
        }
        var pressed = -1
        var grow = 0f
        var pop = 0f
        if (items === emojiItems) {
            pressedInGrid()?.let {
                pressed = emojiIndexAt(it.downX, it.downY)
                grow = progress(now - it.downAt, 70)
            }
            if (popIndex >= 0) pop = 1f - progress(now - popAt, 140)
            if (pop <= 0f) popIndex = -1
        }
        val cw = g.width() / emojiColumns
        val rh = emojiRowHeight
        paint.textSize = sp(30)
        paint.color = colors.text // colour emoji ignore it
        val first = (scroll / rh).toInt() * emojiColumns
        val end = min(items.size, (((scroll + g.height()) / rh).toInt() + 1) * emojiColumns)
        for (i in first until end) {
            val x = g.left + dx + (i % emojiColumns + 0.5f) * cw
            val y = g.top + i / emojiColumns * rh - scroll + rh / 2f
            if (x < g.left - cw || x > g.right + cw) continue
            val scale = 1f + 0.25f * if (i == pressed) grow else if (i == popIndex) pop else 0f
            c.save()
            c.scale(scale, scale, x, y)
            pen.centred(c, items[i], x, y)
            c.restore()
        }
    }

    /** A note in the middle of an empty panel. */
    private fun drawEmpty(c: Canvas, area: RectF, text: String, dx: Float = 0f) {
        paint.textSize = sp(14)
        paint.color = colors.textDim
        pen.centred(c, text, area.centerX() + dx, area.centerY())
    }

    // ---------------------------------------------------------- emoji search

    /**
     * Opens or closes emoji search. Opened from results in the grid, it keeps
     * their query, to change it.
     */
    private fun slideSearch(on: Boolean) = animateChange {
        if (!on || !searchShown) searchQuery.setLength(0)
        emojiSearch = on
        searchShown = false
        if (!on) selectEmojiTab(emojiTab)
        updateResults()
        relayout()
    }

    /**
     * The search key: the emoji found fill the panel's grid, to scroll through,
     * with the query in place of the tabs. Nothing typed: back to the panel.
     */
    private fun showSearchResults() {
        if (searchQuery.isBlank()) {
            slideSearch(false)
            return
        }
        animateChange {
            emojiSearch = false
            searchShown = true
            showInGrid(emojiData.search(context, searchQuery.toString()))
            relayout()
        }
    }

    /** The results for the query; before one is typed, recent emoji. */
    private fun updateResults() {
        searchResults = if (searchQuery.isBlank()) {
            emojiData.items(context, 0)
        } else {
            emojiData.search(context, searchQuery.toString())
        }
        resultsScroller.forceFinished(true)
        resultsScroll = 0f
        invalidate()
    }

    /** Space in search: one between words. */
    private fun searchSpace() {
        if (searchQuery.isEmpty() || searchQuery.endsWith(' ')) return
        searchQuery.append(' ')
        updateResults()
    }

    private val resultCell = dp(46)

    private fun maxResultsScroll(): Float = max(0f, searchResults.size * resultCell + dp(8) - resultsArea.width())

    private fun resultAt(x: Float): Int {
        val along = x - resultsArea.left - dp(4) + resultsScroll
        val i = (along / resultCell).toInt()
        return if (along < 0 || i >= searchResults.size) -1 else i
    }

    private fun drawEmojiSearch(c: Canvas) {
        drawQueryBar(c, searchBarArea, typing = true)
        paint.color = colors.bandLight
        c.drawRect(resultsArea, paint)
        if (searchResults.isEmpty()) {
            drawEmpty(c, resultsArea, if (searchQuery.isBlank()) RECENT_HINT else "No emoji found")
        } else {
            drawResultsRow(c, resultsArea)
        }
    }

    /**
     * The query bar: ← back to the tabs, the query (or a hint) with a caret while
     * typing, and × to clear it.
     */
    private fun drawQueryBar(c: Canvas, b: RectF, typing: Boolean) {
        val query = searchQuery.toString()
        val y = b.centerY()
        paint.color = colors.bar
        c.drawRect(b, paint)
        stroke.color = colors.text
        pen.roundLines(true)
        icons.back(c, b.left + dp(24), y)
        paint.textSize = sp(17)
        val x = b.left + dp(48)
        paint.color = if (query.isEmpty()) colors.textDim else colors.text
        pen.fromLeft(c, query.ifEmpty { "Search emoji" }, x, y)
        if (typing) {
            val caret = x + paint.measureText(query) + dp(1.5f)
            paint.color = colors.accent
            c.drawRect(caret, y - dp(10), caret + dp(1.5f), y + dp(10), paint)
            if (query.isNotEmpty()) {
                stroke.color = colors.textDim
                icons.clear(c, b.right - dp(24), y)
            }
        }
        stroke.color = colors.text
        pen.roundLines(false)
    }

    /** The search's results in a row, scrolled sideways, the pressed one lit. */
    private fun drawResultsRow(c: Canvas, a: RectF) {
        c.save()
        c.clipRect(a)
        val down = pointers.values.firstOrNull { it.region == Region.SEARCH_RESULTS && !it.scrolling && !it.cancelled }
        val pressed = if (down == null) -1 else resultAt(down.downX)
        val cw = resultCell
        paint.textSize = sp(26)
        val first = max(0, ((resultsScroll - dp(4)) / cw).toInt())
        for (i in first until searchResults.size) {
            val l = a.left + dp(4) + i * cw - resultsScroll
            if (l > a.right) break
            if (i == pressed) {
                paint.color = colors.key
                c.drawRect(l, a.top, l + cw, a.bottom, paint)
            }
            paint.color = colors.text // colour emoji ignore it
            pen.centred(c, searchResults[i], l + cw / 2f, a.centerY())
        }
        c.restore()
    }

    // --------------------------------------------------------- the clipboard

    private fun latestClip(): ClipHistory.Item? = clipHistory?.latest(System.currentTimeMillis())

    private fun refreshClips() {
        clipItems = clipHistory?.items(System.currentTimeMillis())?.toList().orEmpty()
        emojiScroll = min(emojiScroll, maxEmojiScroll())
        invalidate()
    }

    /** Opens the clipboard panel, the emoji panel's size, over symbols. */
    private fun openClips() = animateChange {
        closeEmoji()
        emoji = true
        clipPanel = true
        emojiScroll = 0f
        emojiScroller.forceFinished(true)
        refreshClips()
        relayout()
    }

    private val clipRowHeight = dp(56)

    private fun clipIndexAt(x: Float, y: Float): Int {
        val g = emojiGridArea
        if (!g.contains(x, y)) return -1
        val i = ((y - g.top + emojiScroll) / clipRowHeight).toInt()
        return if (i in clipItems.indices) i else -1
    }

    /**
     * The symbols bar, in the suggestion bar's place, so switching from letters
     * moves nothing: the clipboard icon, then the latest copy, to paste.
     */
    private fun drawClipBar(c: Canvas) {
        val b = clipBarArea
        paint.color = colors.bar
        c.drawRect(b, paint)
        stroke.color = colors.textDim
        icons.clipboard(c, b.left + dp(28), b.centerY(), dp(9), colors.bar)
        stroke.color = colors.text
        val latest = latestClip() ?: return
        paint.textSize = sp(16)
        paint.color = colors.text
        val x = b.left + dp(56)
        pen.fromLeft(c, pen.ellipsize(oneLine(latest.text), b.right - x - dp(16)), x, b.centerY())
    }

    /** The clipboard panel: ← and its name on top, the copies listed, newest first. */
    private fun drawClipPanel(c: Canvas) {
        val t = emojiTabsArea
        stroke.color = colors.text
        pen.roundLines(true)
        icons.back(c, t.left + dp(24), t.centerY())
        pen.roundLines(false)
        paint.textSize = sp(17)
        paint.color = colors.text
        pen.fromLeft(c, "Clipboard", t.left + dp(48), t.centerY())
        paint.textSize = sp(13)
        paint.color = colors.textDim
        pen.toRight(c, "Hold to pin or delete", t.right - dp(16), t.centerY())

        val g = emojiGridArea
        paint.color = colors.bandLight
        c.drawRect(g, paint)
        if (clipItems.isEmpty()) {
            drawEmpty(c, g, "Text you copy will show here")
            return
        }
        c.save()
        c.clipRect(g)
        val down = pressedInGrid()
        val pressed = if (down == null) -1 else clipIndexAt(down.downX, down.downY)
        paint.textSize = sp(16)
        for (i in (emojiScroll / clipRowHeight).toInt() until clipItems.size) {
            val top = g.top + i * clipRowHeight - emojiScroll
            if (top > g.bottom) break
            drawClip(c, clipItems[i], g, top, lit = i == pressed || clipItems[i] === choices?.clip)
        }
        c.restore()
    }

    private fun drawClip(c: Canvas, item: ClipHistory.Item, g: RectF, top: Float, lit: Boolean) {
        val bottom = top + clipRowHeight
        val y = top + clipRowHeight / 2f
        val left = g.left + dp(16)
        val right = g.right - dp(16)
        if (lit) {
            paint.color = colors.key
            c.drawRect(g.left, top, g.right, bottom, paint)
        }
        paint.color = blend(colors.bandLight, colors.text, 0.08f)
        c.drawRect(left, bottom - dp(1), right, bottom, paint)
        paint.color = colors.text
        val room = right - left - if (item.pinned) dp(28) else 0f
        pen.fromLeft(c, pen.ellipsize(oneLine(item.text), room), left, y)
        if (item.pinned) {
            paint.color = colors.accent
            icons.pin(c, g.right - dp(28), y, dp(7))
        }
    }

    // ----------------------------------------------------------------- touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Work in keyboard coordinates, from the keyboard's top below the band.
        e.offsetLocation(0f, -band.toFloat())
        try {
            return handleTouch(e)
        } finally {
            e.offsetLocation(0f, band.toFloat())
        }
    }

    private fun handleTouch(e: MotionEvent): Boolean {
        if (slide != null) return true // no typing mid-slide
        val index = e.actionIndex
        val id = e.getPointerId(index)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // The band above the keyboard takes no touches (the service passes them to
                // the app); one that gets here anyway is ignored.
                if (e.getY(index) < 0) return e.actionMasked != MotionEvent.ACTION_DOWN || pointers.isNotEmpty()
                // A new finger settles any strip tap still in progress, so fast
                // two-thumb typing keeps its order.
                pointers.values.filter(::isStripTap).forEach(::settleStripTap)
                down(id, e.getX(index), e.getY(index))
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                for (i in 0 until e.pointerCount) {
                    val p = pointers[e.getPointerId(i)] ?: continue
                    p.x = e.getX(i)
                    p.y = e.getY(i)
                    move(p)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val p = pointers.remove(id) ?: return true
                p.x = e.getX(index)
                p.y = e.getY(index)
                if (p.region == Region.SUGGESTIONS || p.region == Region.EMOJI_GRID) velocity?.addMovement(e)
                up(p)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelAllPointers()
                pointers.clear()
                recycleVelocity()
                invalidate()
            }
        }
        return true
    }

    private fun cancelAllPointers() {
        preview = null
        choices = null
        for (p in pointers.values) {
            cancelTimers(p)
            stopWordRepeat(p)
            p.cancelled = true
        }
        magnifier = null
    }

    /** Types a strip tap still in progress now. */
    private fun settleStripTap(p: Pointer) {
        cancelTimers(p)
        p.cancelled = true
        click()
        listener?.onLetterTap(toKeys(p.downX))
    }

    /** Runs [action] if [p] is held for [ms]. */
    private fun onHold(p: Pointer, ms: Long, action: () -> Unit) {
        val r = Runnable {
            p.longPress = null
            action()
        }
        p.longPress = r
        handler.postDelayed(r, ms)
    }

    private fun down(id: Int, x: Float, y: Float) {
        val region = regionAt(x, y)
        val key = if (region == Region.KEY) keyAt(x, y) else null
        val p = Pointer(region, key, x, y, SystemClock.uptimeMillis())
        pointers[id] = p
        if (region == Region.KEY) showPreview(p)
        if (listener == null) return
        when (region) {
            Region.SEARCH_RESULTS -> p.scrollStart = startDrag(resultsScroller) { resultsScroll }
            Region.EMOJI_GRID -> {
                finishPaging()
                p.scrollStart = startDrag(emojiScroller) { emojiScroll }
                onHold(p, CHOICES_MS) { if (clipPanel) openClipChoices(p) else openToneChoices(p) }
            }
            Region.SUGGESTIONS -> {
                p.scrollStart = startDrag(scroller) { suggestionScroll }
                onHold(p, SUGGESTION_LONG_PRESS_MS) {
                    val slot = suggestionAt(p.downX)
                    if (slot >= 0 && !p.scrolling) {
                        p.cancelled = true
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        listener?.onSuggestionLongPress(slot)
                    }
                }
            }
            Region.STRIP -> onHold(p, LONG_PRESS_MS) { startMagnifier(p) }
            Region.KEY -> if (key != null) downOnKey(p, key)
            else -> {}
        }
    }

    /** A finger on something that scrolls: stops it, and follows its speed. Returns where it is. */
    private inline fun startDrag(scroller: OverScroller, scroll: () -> Float): Float {
        scroller.forceFinished(true)
        recycleVelocity()
        velocity = VelocityTracker.obtain()
        return scroll()
    }

    private fun downOnKey(p: Pointer, key: Key) {
        when (key.action) {
            null -> {
                val offers = key.text in KeySets.ALTERNATES || digitFor(key) != null
                if (offers && !numberPad && !searching) onHold(p, CHOICES_MS) { openKeyChoices(p) }
            }
            Action.DELETE -> {
                click()
                backspace()
                val again = object : Runnable {
                    override fun run() {
                        backspace()
                        handler.postDelayed(this, REPEAT_MS)
                    }
                }
                deleteRepeat = again
                handler.postDelayed(again, REPEAT_START_MS)
            }
            // Held, the emoji key switches keyboards (as the globe does on Gboard).
            Action.EMOJI -> onHold(p, SPACE_LONG_PRESS_MS) {
                p.cancelled = true
                preview = null
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                listener?.onSpaceLongPress()
            }
            Action.SPACE -> if (keySwipes() && !emoji && !numberPad) {
                // Held a moment, then slid: the cursor.
                onHold(p, CURSOR_HOLD_MS) { startCursor(p) }
            } else {
                onHold(p, SPACE_LONG_PRESS_MS) {
                    p.cancelled = true
                    listener?.onSpaceLongPress()
                }
            }
            else -> {}
        }
    }

    private fun move(p: Pointer) {
        val held = choices
        if (held?.owner === p) {
            updateChoice(held, p.x)
            return
        }
        when (p.region) {
            Region.EMOJI_GRID -> moveOnGrid(p)
            Region.SEARCH_RESULTS -> {
                if (!p.scrolling && abs(p.dx) > touchSlop) {
                    p.scrolling = true
                    invalidate() // drops the pressed highlight
                }
                if (p.scrolling) {
                    resultsScroll = (p.scrollStart - p.dx).coerceIn(0f, maxResultsScroll())
                    invalidate()
                }
            }
            Region.SUGGESTIONS -> {
                if (!p.scrolling && abs(p.dx) > touchSlop && maxSuggestionScroll() > 0) {
                    p.scrolling = true
                    cancelTimers(p)
                }
                if (p.scrolling) {
                    suggestionScroll = (p.scrollStart - p.dx).coerceIn(0f, maxSuggestionScroll())
                    invalidate()
                }
            }
            Region.KEY -> if (p.cursoring) {
                moveCursor(p)
            } else if (!p.cancelled && keySwipes() && p.key?.action != Action.DELETE) {
                moveOnKey(p)
            }
            Region.STRIP -> if (!p.cancelled) moveOnStrip(p)
            else -> {}
        }
    }

    private fun moveOnGrid(p: Pointer) {
        val dx = p.dx
        if (!p.scrolling && !p.paging) {
            if (abs(dx) > touchSlop && abs(dx) > abs(p.dy) && !searchShown && !clipPanel) {
                // Sideways: the tabs' pages, with their neighbours ready.
                p.paging = true
                cancelTimers(p)
                pageAt = -1
                pagePrev = if (emojiTab > 0) emojiData.items(context, emojiTab - 1) else null
                pageNext = if (emojiTab < emojiData.tabs() - 1) emojiData.items(context, emojiTab + 1) else null
            } else if (abs(p.dy) > touchSlop) {
                p.scrolling = true
                cancelTimers(p) // scrolling, not holding for tones
            }
            invalidate() // drops the pressed look
        }
        if (p.paging) {
            // Past the first or last tab it gives a little, and no more.
            val edge = if (dx > 0) pagePrev == null else pageNext == null
            pageOffset = if (edge) dx * 0.25f else dx
            invalidate()
        } else if (p.scrolling) {
            emojiScroll = (p.scrollStart - p.dy).coerceIn(0f, maxEmojiScroll())
            invalidate()
        }
    }

    private fun moveOnStrip(p: Pointer) {
        val m = magnifier
        if (m?.owner === p) {
            updateMagnifier(m)
            return
        }
        invalidate() // the swipe guide and the keys' lean follow the finger
        if (abs(p.dx) > swipeThreshold || abs(p.dy) > swipeThreshold) cancelTimers(p) // a swipe, not a hold
        // Sideways by a swipe's length, or up until the guide is in full: no longer a tap.
        if (abs(p.dx) > swipeThreshold || guide.isFull(p.dx, p.dy)) p.strayed = true
        maybeDeleteWords(p)
    }

    /**
     * Whether swipes that start on a key work: on the full, symbol and number
     * keyboards, but not the emoji panel, where dragging scrolls.
     */
    private fun keySwipes(): Boolean = if (emoji) emojiSearch else symbols || base != BASE_STRIP

    /**
     * A finger that went down on a key: once it moves a swipe's length it is a
     * swipe, not a key press, with the strip's swipes (delete a word, space,
     * enter). A clear swipe down goes back: from emoji search to the panel, from
     * symbols to the keyboard they opened over, from the full keyboard to the strip.
     */
    private fun moveOnKey(p: Pointer) {
        if (p.dy > swipeThreshold * 1.5f && p.dy > abs(p.dx) * 1.5f && (searching || symbols || base == BASE_FULL)) {
            click()
            when {
                searching -> slideSearch(false)
                symbols -> animateChange { setSymbols(false) }
                else -> slideTo(full = false)
            }
            return
        }
        if (!p.swiping && (abs(p.dx) > swipeThreshold || abs(p.dy) > swipeThreshold)) {
            p.swiping = true
            preview = null // a swipe, not this key
            cancelTimers(p) // no long press on space once it's a swipe
        }
        if (!p.swiping) return
        invalidate() // drops the key's pressed look; the swipe guide and the keys' lean follow the finger
        maybeDeleteWords(p)
    }

    /** Swiped far enough left to delete a word. */
    private fun swipedLeft(p: Pointer) = p.dx < -swipeThreshold && abs(p.dx) > abs(p.dy)

    private fun swipedRight(p: Pointer) = p.dx > swipeThreshold && abs(p.dx) > abs(p.dy)

    /**
     * A clear diagonal up and to the right, for enter: flatter is space; steeper,
     * or up and to the left, stays the swipe up.
     */
    private fun swipedToEnter(p: Pointer) = enterGesture && hypot(p.dx, p.dy) >= swipeThreshold &&
        SwipeGuide.angleOf(p.dx, p.dy) in SwipeGuide.ENTER_ANGLES

    /** A left swipe deletes a word at once, then keeps deleting while held out there. */
    private fun maybeDeleteWords(p: Pointer) {
        if (p.deletingWords || !swipedLeft(p)) return
        p.deletingWords = true
        click()
        deleteWord()
        val again = object : Runnable {
            /** Speeds up while held out there; sliding back pauses and starts it slow again. */
            var delay = WORD_REPEAT_MS

            override fun run() {
                if (p.dx < -swipeThreshold) { // not while slid back
                    click()
                    deleteWord()
                    delay = max(WORD_REPEAT_MIN_MS, (delay * WORD_REPEAT_SPEEDUP).toLong())
                } else {
                    delay = WORD_REPEAT_MS
                }
                handler.postDelayed(this, delay)
            }
        }
        p.wordRepeat = again
        handler.postDelayed(again, WORD_REPEAT_START_MS)
    }

    /** A word deleted by a left swipe: in search, the query's last word. */
    private fun deleteWord() {
        if (!searching) {
            listener?.onDeleteWord()
            return
        }
        searchQuery.setLength(searchQuery.trimEnd(' ').dropLastWhile { it != ' ' }.length)
        updateResults()
    }

    /** Backspace: in search, the query's last letter. */
    private fun backspace() {
        if (!searching) {
            listener?.onBackspace()
        } else if (searchQuery.isNotEmpty()) {
            searchQuery.setLength(searchQuery.length - 1)
            updateResults()
        }
    }

    /** Space held still: from now, sliding moves the cursor; the keyboard dims to show it. */
    private fun startCursor(p: Pointer) {
        if (p.cancelled || p.swiping) return
        p.cursoring = true
        p.cursorX = p.x
        preview = null
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    /** A character per step of the finger, with a tick for each. */
    private fun moveCursor(p: Pointer) {
        val step = dp(9)
        while (abs(p.x - p.cursorX) >= step) {
            val dir = if (p.x > p.cursorX) 1 else -1
            listener?.onCursor(dir)
            p.cursorX += dir * step
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    private fun up(p: Pointer) {
        cancelTimers(p)
        stopWordRepeat(p)
        releasePreview(p)
        val held = choices
        if (held?.owner === p) {
            commitChoice(held)
            return
        }
        val listener = listener ?: return
        if (p.cancelled) return
        when (p.region) {
            Region.EMOJI_TABS -> upOnTabs(p)
            Region.CLIP_BAR -> {
                val latest = latestClip()
                click()
                if (p.downX < clipBarArea.left + dp(56) || latest == null) openClips() else listener.onPaste(latest.text)
            }
            Region.SEARCH_BAR -> if (p.downX < searchBarArea.left + dp(48)) {
                back() // ←: the tabs again
            } else if (searchQuery.isNotEmpty() && p.downX > searchBarArea.right - dp(48)) {
                click()
                searchQuery.setLength(0)
                updateResults()
            }
            Region.SEARCH_RESULTS -> {
                val speed = dragSpeed { xVelocity }
                if (p.scrolling) {
                    flingAcross(resultsScroller, resultsScroll, speed, maxResultsScroll())
                } else {
                    searchResults.getOrNull(resultAt(p.downX))?.let { pickEmoji(it, listener) }
                }
            }
            Region.EMOJI_GRID -> upOnGrid(p, listener)
            Region.SUGGESTIONS -> {
                val speed = dragSpeed { xVelocity }
                if (p.scrolling) {
                    flingAcross(scroller, suggestionScroll, speed, maxSuggestionScroll())
                } else {
                    val slot = suggestionAt(p.downX)
                    if (slot >= 0) {
                        click()
                        listener.onSuggestion(slot)
                    }
                }
            }
            Region.STRIP -> upOnStrip(p, listener)
            Region.KEY -> upOnKey(p, listener)
            Region.NONE -> {}
        }
    }

    private fun upOnTabs(p: Pointer) {
        val onBack = p.downX < emojiTabsArea.left + dp(48)
        if (clipPanel || searchShown) {
            if (onBack) {
                back()
            } else if (searchShown) {
                click()
                slideSearch(true) // the query: to change it
            }
            return
        }
        // The magnifier first, then the tabs.
        val tab = ((p.downX - emojiTabsArea.left) / (emojiTabsArea.width() / (emojiData.tabs() + 1))).toInt() - 1
        if (tab == emojiTab) return
        click()
        if (tab < 0) slideSearch(true) else selectEmojiTab(tab)
    }

    private fun upOnGrid(p: Pointer, listener: Listener) {
        if (p.paging) {
            // On to the neighbouring tab if dragged a third of the way, or flicked.
            val speed = dragSpeed { xVelocity } ?: 0f
            val w = emojiGridArea.width()
            val dir = when {
                pageNext != null && pageOffset < 0 && (pageOffset < -w / 3 || speed < -dp(600)) -> 1
                pagePrev != null && pageOffset > 0 && (pageOffset > w / 3 || speed > dp(600)) -> -1
                else -> 0
            }
            pageFrom = pageOffset
            pageTo = -dir * w
            pageAt = SystemClock.uptimeMillis()
            invalidate()
            return
        }
        val speed = dragSpeed { yVelocity }
        if (p.scrolling) {
            if (speed == null) return
            emojiScroller.fling(0, emojiScroll.toInt(), 0, (-speed).toInt(), 0, 0, 0, maxEmojiScroll().toInt())
            postInvalidateOnAnimation()
        } else if (clipPanel) {
            val item = clipItems.getOrNull(clipIndexAt(p.downX, p.downY)) ?: return
            click()
            listener.onPaste(item.text)
        } else {
            val i = emojiIndexAt(p.downX, p.downY)
            if (i < 0) return
            popIndex = i
            popAt = SystemClock.uptimeMillis()
            pickEmoji(emojiItems[i], listener)
        }
    }

    private fun pickEmoji(e: String, listener: Listener) {
        click()
        if (!incognito) emojiData.use(context, e)
        listener.onEmoji(e)
        invalidate()
    }

    private fun upOnStrip(p: Pointer, listener: Listener) {
        val m = magnifier
        when {
            m?.owner === p -> commitMagnifier(m)
            p.deletingWords && swipedLeft(p) -> {} // deleted while the finger moved
            swipedToEnter(p) -> {
                // From any swipe, even after deleting: where the finger lets go counts.
                click()
                listener.onEnter()
            }
            swipedRight(p) -> listener.onSpace()
            p.dy < -swipeThreshold -> {
                click()
                slideTo(full = true)
            }
            !p.deletingWords && !p.strayed -> {
                click()
                listener.onLetterTap(toKeys(p.downX))
            }
        }
    }

    private fun upOnKey(p: Pointer, listener: Listener) {
        when {
            p.cursoring -> listener.onCursorDone()
            !p.swiping -> p.key?.let(::keyUp)
            p.deletingWords && swipedLeft(p) -> {} // deleted while the finger moved
            swipedToEnter(p) -> {
                click()
                if (searching) showSearchResults() else listener.onEnter()
            }
            swipedRight(p) -> if (searching) searchSpace() else listener.onSpace()
        }
    }

    private fun keyUp(k: Key) {
        if (k.action != Action.DELETE) click()
        when (k.action) {
            Action.DELETE -> {} // acts on press, with repeat
            null -> {
                val text = k.text ?: return
                if (searching) {
                    searchQuery.append(text)
                    updateResults()
                } else if (isLetter(text)) {
                    listener?.onKeyLetter(text[0])
                } else {
                    listener?.onText(text)
                }
            }
            Action.MODE -> animateChange { setSymbols(!symbols) }
            Action.PAGE -> {
                symbolPage = 1 - symbolPage
                relayout()
            }
            Action.LETTERS -> animateChange { setSymbols(false) }
            Action.EMOJI -> animateChange { setEmoji(true) }
            Action.SHIFT -> listener?.onShift()
            Action.SPACE -> if (searching) searchSpace() else listener?.onSpace()
            Action.ENTER -> listener?.onEnter()
            Action.SEARCH -> showSearchResults()
        }
    }

    /** How fast the drag just let go was moving, in pixels a second; ends following it. */
    private inline fun dragSpeed(along: VelocityTracker.() -> Float): Float? {
        val speed = velocity?.run {
            computeCurrentVelocity(1000)
            along()
        }
        recycleVelocity()
        return speed
    }

    private fun flingAcross(scroller: OverScroller, from: Float, speed: Float?, end: Float) {
        if (speed == null) return
        scroller.fling(from.toInt(), 0, (-speed).toInt(), 0, 0, end.toInt(), 0, 0)
        postInvalidateOnAnimation()
    }

    private fun recycleVelocity() {
        velocity?.recycle()
        velocity = null
    }

    private fun cancelTimers(p: Pointer) {
        p.longPress?.let(handler::removeCallbacks)
        p.longPress = null
        if (p.key?.action == Action.DELETE) {
            deleteRepeat?.let(handler::removeCallbacks)
            deleteRepeat = null
        }
    }

    private fun stopWordRepeat(p: Pointer) {
        p.wordRepeat?.let(handler::removeCallbacks)
        p.wordRepeat = null
    }

    /** Tells whether a shift tap lands soon enough after the last one to lock caps. */
    fun isDoubleShiftTap(): Boolean {
        val now = System.currentTimeMillis()
        val double = now - lastShiftTap < DOUBLE_TAP_MS
        lastShiftTap = now
        return double
    }

    private fun click() {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun dp(v: Int): Float = pen.dp(v)

    private fun dp(v: Float): Float = pen.dp(v)

    private fun sp(v: Int): Float = pen.sp(v)

    companion object {
        /** The keyboard a field starts on; symbols and emoji open over it, and return to it. */
        const val BASE_STRIP = 0
        const val BASE_FULL = 1
        const val BASE_NUMBER = 2

        const val SHIFT_OFF = 0
        const val SHIFT_ONCE = 1
        const val SHIFT_LOCK = 2

        /** The enter labels for a field's action, each drawn as an icon, as on Gboard. */
        const val SEARCH = "⌕"
        const val GO = "→"
        const val SEND = "➤"
        const val NEXT = "→|"
        const val PREVIOUS = "|←"
        const val DONE = "✓"

        private const val RECENT_HINT = "Emoji you use will show here"

        /** How many options the magnifier shows at once. */
        private const val MAGNIFIER_SLOTS = 9

        /** Changing from one keyboard to another of a different height. */
        private const val SLIDE_MS = 200L

        /** Settling on an emoji tab after a sideways drag. */
        private const val PAGE_MS = 220L
        private const val PREVIEW_GROW_MS = 30L
        private const val PREVIEW_LINGER_MS = 25L
        private const val PREVIEW_FADE_MS = 45L

        private const val LONG_PRESS_MS = 300L
        private const val SPACE_LONG_PRESS_MS = 600L
        private const val SUGGESTION_LONG_PRESS_MS = 500L
        private const val CURSOR_HOLD_MS = 250L

        /** Holding a key this long opens its accents; an emoji, its skin tones. */
        private const val CHOICES_MS = 350L
        private const val REPEAT_START_MS = 400L
        private const val REPEAT_MS = 50L
        private const val DOUBLE_TAP_MS = 350L

        /** Holding a left swipe keeps deleting words: first after this, */
        private const val WORD_REPEAT_START_MS = 500L

        /** then this often, each gap shorter than the last by this factor, */
        private const val WORD_REPEAT_MS = 300L
        private const val WORD_REPEAT_SPEEDUP = 0.85f

        /** down to this. */
        private const val WORD_REPEAT_MIN_MS = 110L

        private fun isLetter(text: String) = text.length == 1 && text[0] in 'a'..'z'

        private fun oneLine(s: String) = s.trim().replace(Regex("\\s+"), " ")
    }
}
