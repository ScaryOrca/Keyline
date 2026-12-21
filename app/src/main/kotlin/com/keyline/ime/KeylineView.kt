package com.keyline.ime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.keyline.engine.Layout
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

/**
 * The whole keyboard, drawn on one canvas. This decides which keyboard shows,
 * places its parts, and gives each finger to the part it is on; the parts draw
 * themselves. The standard layout:
 *
 * ```
 *   [ BEST | suggestion | suggestion … ]  scrolls sideways; while holding the strip, the magnifier
 *   [ q a z w s x e d c r f v t g b … ]  one line of letters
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
 * swipe left to delete a word, right for space, up for the full keyboard, down
 * for numbers in place of the letters (up or down again goes back).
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

        fun onExactLetter(letter: Char)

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

    // ---- its parts

    private val look = Look(context)
    private val pen = look.pen
    private val paint = pen.paint
    private val colors get() = look.colors
    private val sizes = look.sizes

    private val lean = Lean(pen)
    private val layout = KeyLayout(sizes)
    private val keyPainter = KeyPainter(look, lean)
    private val popups = Popups(this, look)
    private val guide = SwipeGuide(look)
    private val suggestions = SuggestionBar(this, look)
    private val strip = Strip(this, look, lean)

    /** Loaded when the emoji panel first opens. */
    private val emojiData = lazy(LazyThreadSafetyMode.NONE) { EmojiData.load(context) }
    private val emoji = EmojiPanel(this, look, emojiData)
    private val search = EmojiSearch(this, look, emojiData)
    private val clips = ClipPanel(this, look)

    /** While the strip is held. */
    private var magnifier: Magnifier? = null

    // ---- what the service sets

    var listener: Listener? = null

    /** Called when [freeBar] or [barColor] may have changed. */
    var onBarChange: () -> Unit = {}

    /** The clipboard's history, for the symbols bar and the clipboard panel. */
    var clipHistory: ClipHistory? by clips::history

    /** Links lose their tracking when pasted: the clipboard shows them that way. */
    var cleanLinks: Boolean by clips::cleanLinks

    /** An incognito field: nothing used in it is remembered. */
    var incognito: Boolean by emoji::incognito

    /** Compact: no bottom row; shift, enter and backspace move into the top bar. */
    var compact = false
        set(on) = change(field != on) { field = on }

    /** Enter is an up-right swipe on the strip, and has no key in the compact top bar. */
    var enterGesture = false
        set(on) = change(field != on) { field = on }

    /** The full keyboard's number row; off, the top row's digits are a hold away. */
    var numberRow = false
        set(on) = change(field != on) { field = on }

    /** A letter of the language's own for the strip's picker, after its plain letter, with the mark above it. */
    var pickerExtra: Pair<Char, String>? = null

    /** The full keyboard's letters, row by row, as the language has them. */
    var letterRows = KeySets.LETTER_ROWS
        set(rows) = change(field != rows) { field = rows }

    /** The full keyboard without its comma key, which the suggestion bar offers. */
    var hideComma = false
        set(on) = change(field != on) { field = on }

    /** While a finger moves on the strip, show where each swipe goes. */
    var swipeGuide = true
        set(on) {
            field = on
            invalidate()
        }

    var shift = Shift.OFF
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

    /**
     * What the suggestion bar shows, left to right; empty strings are skipped.
     * [highlight] is the item drawn boxed and bold (what space will type), or -1.
     * Items are as wide as their text, but at least the bar's width over [slots];
     * past the bar's width, it scrolls. [icon] goes on the first item.
     */
    fun setSuggestions(items: Array<String>, highlight: Int, slots: Int, icon: SuggestionBar.Icon? = null) =
        suggestions.show(items, highlight, slots, icon)

    /** Positions of the current word's taps, in key widths, to mark them on the strip. */
    fun setTapMarks(xs: List<Float>) {
        strip.tapMarks = xs.toList()
        invalidate()
    }

    // ---- which keyboard is showing

    private var base = Base.STRIP

    /** On the full keyboard: the key left of space (a comma, or / or @ to suit the field). */
    private var altKey = ","

    /** On the number pad: the key top right (- or, for phones, +). */
    private var numberKey = "-"
    private var symbols = false

    /** Which page of symbols is showing: 0 or 1. */
    private var symbolPage = 0

    /** What is open over the keyboard, if anything. */
    private enum class Panel {
        NONE, EMOJI,

        /** Typing an emoji search, and then its results, in the panel's grid. */
        SEARCH, RESULTS,
        CLIPBOARD,
    }

    private var panel = Panel.NONE

    private val searching get() = panel == Panel.SEARCH

    /** The number pad itself, not symbols or emoji over it. */
    private val numberPad get() = base == Base.NUMBER && !symbols && panel == Panel.NONE

    /** Letters show as capitals. Searches are lowercase, whatever the shift. */
    private val upper get() = shift != Shift.OFF && !searching

    /** A change of keyboard under way. */
    private var slide: KeyboardSlide? = null

    /** Height of the system navigation area (gesture pill or buttons) under the keyboard. */
    private var bottomInset = 0

    // ---- fingers

    private val handler = Handler(Looper.getMainLooper())

    /** The fingers down, by their ids. */
    private val pointers = sortedMapOf<Int, Pointer>()
    private val dragSpeed = DragSpeed()

    /** Backspace, held. */
    private var deleteRepeat: Runnable? = null
    private var lastShiftTap = 0L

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

    val isDark get() = colors.isDark

    /** The full keyboard is showing, or is under symbols or emoji. */
    val isFull get() = base == Base.FULL

    private val fade = ColorFade()

    /** Fades to the theme now chosen. Calls [onFrame] for each step, for what is around the keyboard. */
    fun recolor(onFrame: () -> Unit) {
        val from = look.colors
        val to = KeylineColors.of(context)
        fade.start {
            look.colors = from.toward(to, it)
            invalidate()
            onBarChange()
            onFrame()
        }
    }

    /** Takes the place of [old], the same but for its measures: the same keyboard, clear of the same navigation area. */
    fun replace(old: KeylineView) {
        bottomInset = old.bottomInset
        if (base == Base.STRIP && old.base == Base.FULL) setBase(Base.FULL)
    }

    /** Shows the recent emoji as saved, after a backup has replaced them. */
    fun reloadRecentEmoji() {
        if (emojiData.isInitialized()) emojiData.value.reloadRecent(context)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
        slide?.cancel()
        fade.finish()
        pointers.clear()
        magnifier = null
        deleteRepeat = null
    }

    // ---------------------------------------------------- changing keyboards

    /**
     * The keyboard to show, at once (no slide): [Base.STRIP], [Base.FULL] or
     * [Base.NUMBER]. Closes symbols and emoji.
     */
    fun setBase(b: Base) {
        slide?.cancel()
        base = b
        symbols = false
        strip.showNumbers(false)
        panel = Panel.NONE
        relayout()
    }

    /** The full keyboard's key left of space, and the number pad's top-right key. */
    fun setFieldKeys(alt: String, number: String) = change(alt != altKey || number != numberKey) {
        altKey = alt
        numberKey = number
    }

    fun setSymbols(on: Boolean) = change(symbols != on || panel != Panel.NONE) {
        symbols = on
        strip.showNumbers(false)
        symbolPage = 0
        panel = Panel.NONE
    }

    fun setEmoji(on: Boolean) = change(on == (panel == Panel.NONE)) {
        panel = if (on) Panel.EMOJI else Panel.NONE
        if (on) emoji.open()
    }

    /** Swaps the strip's letters for numbers, or back, sliding the way the line moves: [down], or up. */
    private fun setNumbers(on: Boolean, down: Boolean = true) = strip.showNumbers(on, down)

    /** Slides between the strip and the full keyboard. */
    private fun slideTo(full: Boolean) {
        if (slide != null || symbols || panel != Panel.NONE) return
        if (full == (base == Base.FULL) || base == Base.NUMBER) return
        animateChange {
            base = if (full) Base.FULL else Base.STRIP
            relayout()
        }
    }

    /**
     * Opens or closes emoji search. Opened from results in the grid, it keeps
     * their query, to change it.
     */
    private fun slideSearch(on: Boolean) = animateChange {
        val keepsQuery = on && panel == Panel.RESULTS
        panel = if (on) Panel.SEARCH else Panel.EMOJI
        if (!on) emoji.reopen()
        if (keepsQuery) search.update() else search.clear()
        relayout()
    }

    /**
     * The search key: the emoji found fill the panel's grid, to scroll through,
     * with the query in place of the tabs. Nothing typed: back to the panel.
     */
    private fun showSearchResults() {
        if (search.isBlank) {
            slideSearch(false)
            return
        }
        animateChange {
            panel = Panel.RESULTS
            emoji.show(search.find())
            relayout()
        }
    }

    /** Opens the clipboard panel, the emoji panel's size, over symbols. */
    private fun openClips() = animateChange {
        panel = Panel.CLIPBOARD
        clips.open()
        relayout()
    }

    /** Whether back would leave emoji search (typing it, or its results) or the clipboard. */
    fun canGoBack(): Boolean = panel != Panel.NONE && panel != Panel.EMOJI

    /**
     * Back, as ← or the phone's back does: out of the clipboard, or out of emoji
     * search (from typing it, or from its results) to the tabs. True if it did.
     */
    fun back(): Boolean {
        if (!canGoBack()) return false
        click()
        when (panel) {
            Panel.CLIPBOARD -> animateChange { setSymbols(true) } // where it was opened from
            Panel.SEARCH -> slideSearch(false)
            else -> {
                panel = Panel.EMOJI
                search.clear()
                emoji.reopen()
            }
        }
        return true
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
        val fromHeight = contentHeight()
        val from = snapshot(w, fromHeight)
        change()
        layoutKeys(w)
        val toHeight = contentHeight()
        if (from == null) return // no picture to slide from: just the change
        if (abs(toHeight - fromHeight) < 1f) {
            from.recycle()
            invalidate()
            return
        }
        val s = KeyboardSlide(from, snapshot(w, toHeight), fromHeight, toHeight)
        slide = s
        onBarChange()
        requestLayout() // as tall as the taller of the two for the slide
        s.start(onFrame = ::invalidate) {
            slide = null
            relayout()
        }
    }

    /** A picture of the keyboard as it is now, [h] tall, or null if it can't be made. */
    private fun snapshot(w: Int, h: Float): Bitmap? = try {
        Bitmap.createBitmap(w, max(1, ceil(h).toInt()), Bitmap.Config.ARGB_8888).also { drawKeyboard(Canvas(it)) }
    } catch (_: OutOfMemoryError) {
        null
    }

    // ---------------------------------------------------------------- layout

    private fun relayout() {
        requestLayout()
        if (width > 0) layoutKeys(width)
        invalidate()
    }

    /** Height of the keyboard itself, without the navigation area under it. */
    private fun contentHeight(): Float {
        slide?.let { return it.tallest }
        fun rows(n: Int) = sizes.bar + n * sizes.row + sizes.bottomRow + sizes.gap
        return when {
            searching -> rows(KeySets.LETTER_ROWS.size) + sizes.bar
            panel != Panel.NONE -> rows(fullRows().size) + panelExtra
            symbols -> rows(KeySets.SYMBOL_PAGES[0].size)
            base == Base.FULL -> rows(fullRows().size)
            base == Base.NUMBER -> 4 * sizes.numberRow + sizes.gap
            // Compact keeps the same margin above the navigation area as the bottom row.
            else -> sizes.bar + stripHeight() + (if (compact) 0f else sizes.bottomRow) + sizes.gap
        }
    }

    private fun stripHeight(): Float = if (compact) sizes.compactStrip else sizes.strip

    /**
     * How much taller the emoji panel is than the full keyboard: a bar's height,
     * for nearly five rows of emoji, and as tall as emoji search (which has a
     * bar more), so going between them moves nothing.
     */
    private val panelExtra = sizes.bar

    private fun fullRows() = if (numberRow) listOf(KeySets.NUMBER_ROW) + letterRows else letterRows

    /** The keyboard's height, navigation area included, without the see-through band above it. */
    private fun keyboardHeight(): Float = (height - sizes.band).toFloat()

    /**
     * Where the app's area ends, from the view's top: below the see-through band
     * and, while sliding, the room the keyboard is growing or shrinking in.
     */
    fun insetTop(): Int {
        val stable = slide?.shortest ?: contentHeight()
        // From the view's actual height, which may lag a requested change by a frame.
        return max(sizes.band, height - bottomInset - stable.toInt())
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            sizes.band + contentHeight().toInt() + bottomInset,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys(w)
    }

    /** Places every key and part for width [w]; those not showing are left empty. */
    private fun layoutKeys(w: Int) {
        layout.clear(base, symbols, numberRow)
        popups.clear() // its key is gone
        for (area in listOf(
            suggestions.area, strip.area, emoji.tabsArea, emoji.gridArea, search.barArea, search.resultsArea,
            clips.barArea, clips.titleArea, clips.listArea,
        )) area.setEmpty()
        when {
            searching -> layout.addSearchKeys(w, search.layout(w))
            panel != Panel.NONE -> {
                // Where the full keyboard's letter rows are, and taller.
                val h = fullRows().size * sizes.row + panelExtra
                if (panel == Panel.CLIPBOARD) clips.layout(w, h) else emoji.layout(w, h)
                layout.addPanelRow(w, sizes.bar + h + sizes.gap, Action.DELETE)
            }
            symbols -> {
                clips.layoutBar(w)
                layout.addSymbols(w, symbolPage)
            }
            base == Base.FULL -> {
                suggestions.area.set(0f, 0f, w.toFloat(), sizes.bar)
                suggestions.layout()
                // The comma can be hidden (it's in the suggestion bar); a / or @ for addresses stays.
                layout.addFull(w, fullRows(), altKey.takeUnless { hideComma && it == "," })
            }
            base == Base.NUMBER -> layout.addNumberPad(w, numberKey)
            else -> layoutStrip(w)
        }
        onBarChange()
    }

    private fun layoutStrip(w: Int) {
        val wide = w.toFloat()
        val bottom = sizes.bar + stripHeight()
        if (compact) {
            suggestions.area.set(sizes.barKey, 0f, layout.addCompactKeys(w, enter = !enterGesture), sizes.bar)
            // The strip also runs to the bottom, so it reads as the keyboard itself
            // rather than a box inside it.
            strip.area.set(0f, sizes.bar, wide, bottom)
        } else {
            suggestions.area.set(0f, 0f, wide, sizes.bar)
            strip.area.set(0f, sizes.bar, wide, bottom - sizes.gap)
            layout.addStripRow(w, bottom)
        }
        suggestions.layout()
    }

    val barHeight get() = sizes.bar.toInt()

    val barColor get() = colors.bar

    /**
     * Puts in [into] where the suggestions are, in the view, and says whether other
     * views may cover them: not while a finger is on a letter, as its popup or the
     * magnifier goes there, nor mid-slide.
     */
    fun freeBar(into: Rect): Boolean {
        if (slide != null || suggestions.area.isEmpty) return false
        if (pointers.values.any { !it.canceled && (it.region == Region.STRIP || it.key?.style == Style.BARE) }) return false
        suggestions.area.round(into)
        into.offset(0, sizes.band)
        return true
    }

    /** The clipboard icon, as in the suggestion bar. */
    fun drawClipboard(c: Canvas, x: Float, y: Float) {
        pen.stroke.color = colors.textDim
        look.icons.clipboard(c, x, y, pen.dp(8), colors.bar)
        pen.stroke.color = colors.text
    }

    /** A copy tapped outside this view. */
    fun paste(text: String) {
        click()
        listener?.onPaste(text)
    }

    private fun regionAt(x: Float, y: Float): Region = when {
        emoji.tabsArea.contains(x, y) -> Region.EMOJI_TABS
        emoji.gridArea.contains(x, y) -> Region.EMOJI_GRID
        search.barArea.contains(x, y) -> Region.SEARCH_BAR
        search.resultsArea.contains(x, y) -> Region.SEARCH_RESULTS
        clips.barArea.contains(x, y) -> Region.CLIP_BAR
        clips.titleArea.contains(x, y) -> Region.CLIP_TITLE
        clips.listArea.contains(x, y) -> Region.CLIP_LIST
        suggestions.area.contains(x, y) -> Region.SUGGESTIONS
        !strip.area.isEmpty && y >= strip.area.top - sizes.gap && y <= strip.area.bottom + sizes.gap / 2 ->
            Region.STRIP
        layout.at(x, y) != null -> Region.KEY
        else -> Region.NONE
    }

    // --------------------------------------------------------------- drawing

    /** The bar color for the navigation area, so it blends with the keyboard. */
    fun backgroundColor(): Int = colors.background

    override fun onDraw(c: Canvas) {
        slide?.let {
            it.draw(c, paint, colors.background, sizes.band + it.tallest, width.toFloat(), height.toFloat())
            return
        }
        if (lean.step(pointers.values.lastOrNull(::swipingSideways))) postInvalidateOnAnimation()
        c.save()
        c.translate(0f, sizes.band.toFloat()) // the keyboard starts below the see-through band
        drawKeyboard(c)
        c.restore()
    }

    override fun computeScroll() {
        suggestions.scroll.step()
        emoji.scroll.step()
        search.scroll.step()
        clips.scroll.step()
    }

    /** The keyboard, from its top below the band, with whatever the fingers are doing. */
    private fun drawKeyboard(c: Canvas) {
        paint.color = colors.background
        c.drawRect(0f, 0f, width.toFloat(), keyboardHeight(), paint)
        when {
            panel != Panel.NONE -> drawPanel(c)
            magnifier == null && !suggestions.area.isEmpty -> suggestions.draw(c)
            symbols -> clips.drawBar(c)
        }
        if (!strip.area.isEmpty) drawStrip(c)
        if (searching || panel == Panel.NONE && (symbols || base == Base.FULL)) drawBands(c)
        drawKeys(c)
        popups.draw(c, upper)
        magnifier?.draw(c, upper) ?: drawGuide(c)
    }

    private fun drawPanel(c: Canvas) {
        when (panel) {
            Panel.NONE -> {}
            Panel.EMOJI -> {
                emoji.drawTabs(c)
                emoji.drawGrid(c, pressedIn(Region.EMOJI_GRID), EmojiSearch.RECENT_NOTE)
            }
            Panel.RESULTS -> {
                search.drawBar(c, emoji.tabsArea, typing = false)
                emoji.drawGrid(c, pressedIn(Region.EMOJI_GRID), EmojiSearch.NONE_NOTE)
            }
            Panel.SEARCH -> search.draw(c, pressedIn(Region.SEARCH_RESULTS))
            Panel.CLIPBOARD -> clips.draw(c, pressedIn(Region.CLIP_LIST), choosing = popups.choices != null)
        }
    }

    /** A finger held still in a part that scrolls, to light what it will pick. */
    private fun pressedIn(region: Region): Pointer? =
        pointers.values.firstOrNull { it.region == region && !it.scrolling && !it.paging && !it.canceled }

    private fun drawStrip(c: Canvas) {
        strip.draw(c, upper, tapping = pointers.values.lastOrNull(::isStripTap))
        if (!compact) return
        // In compact, the strip's color carries on under the gesture pill.
        paint.color = colors.strip
        c.drawRect(0f, strip.area.bottom, width.toFloat(), keyboardHeight(), paint)
    }

    /**
     * The full and symbol keyboards' rows, as bands of shade, alternating, the
     * middle letter row lighter: no boxes or lines between keys.
     */
    private fun drawBands(c: Canvas) {
        val top = if (searching) search.resultsArea.bottom else sizes.bar
        val rows = when {
            searching -> KeySets.LETTER_ROWS.size
            symbols -> KeySets.SYMBOL_PAGES[symbolPage].size
            else -> fullRows().size
        }
        // Counted from the last row, so the middle letter row is light with or without numbers.
        for (r in 0 until rows) {
            paint.color = if ((rows - r) % 2 == 0) colors.bandLight else colors.bandDark
            val t = top + r * sizes.row
            c.drawRect(0f, t, width.toFloat(), t + sizes.row, paint)
        }
    }

    private fun drawKeys(c: Canvas) {
        val pressed = pointers.values.firstOrNull { it.region == Region.KEY && !it.canceled && !it.swiping }?.key
        val state = KeyPainter.State(shift, upper, enterLabel, cursoring = pointers.values.any { it.cursoring })
        for (k in layout.keys) {
            if (magnifier != null && k.rect.top < sizes.bar) continue // under the magnifier
            keyPainter.draw(c, k, k === pressed, state)
        }
    }

    /** The swipe guide, for a finger moving on the strip or swiping from a key. */
    private fun drawGuide(c: Canvas) {
        if (!swipeGuide) return
        val p = pointers.values.firstOrNull {
            !it.canceled && (it.region == Region.STRIP || it.region == Region.KEY && it.swiping)
        } ?: return
        val enter = enterLabel.takeIf { enterGesture }
        if (guide.draw(c, p, width.toFloat(), keyboardHeight(), enter, toLetters = strip.numbers)) postInvalidateOnAnimation()
    }

    // ----------------------------------------------------------------- touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Work in keyboard coordinates, from the keyboard's top below the band.
        e.offsetLocation(0f, -sizes.band.toFloat())
        try {
            return handleTouch(e)
        } finally {
            if (e.actionMasked != MotionEvent.ACTION_MOVE) onBarChange()
            e.offsetLocation(0f, sizes.band.toFloat())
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
                dragSpeed.add(e)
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
                if (p.region in SCROLLS) dragSpeed.add(e)
                up(p)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelAllPointers()
                pointers.clear()
                dragSpeed.stop()
                invalidate()
            }
        }
        return true
    }

    private fun cancelAllPointers() {
        popups.clear()
        for (p in pointers.values) {
            cancelTimers(p)
            stopWordRepeat(p)
            p.canceled = true
        }
        magnifier = null
    }

    // ---- a finger goes down

    private fun down(id: Int, x: Float, y: Float) {
        val region = regionAt(x, y)
        val key = if (region == Region.KEY) layout.at(x, y) else null
        val p = Pointer(region, key, x, y, SystemClock.uptimeMillis())
        pointers[id] = p
        if (key?.style == Style.BARE) popups.showPreview(p, key)
        if (listener == null) return
        when (region) {
            Region.SUGGESTIONS -> {
                startDrag(p, suggestions.scroll)
                onHold(p, SUGGESTION_HOLD_MS) { holdSuggestion(p) }
            }
            Region.EMOJI_GRID -> {
                emoji.hold()
                startDrag(p, emoji.scroll)
                val results = { if (panel == Panel.RESULTS) search.find() else null }
                onHold(p, CHOICES_MS) { emoji.openTones(p, popups, results) { listener?.onEmoji(it) } }
            }
            Region.CLIP_LIST -> {
                startDrag(p, clips.scroll)
                onHold(p, CHOICES_MS) { clips.openChoices(p, popups) }
            }
            Region.SEARCH_RESULTS -> startDrag(p, search.scroll)
            Region.STRIP -> if (!strip.numbers) onHold(p, MAGNIFIER_MS) { startMagnifier(p) }
            Region.KEY -> if (key != null) downOnKey(p, key)
            else -> {}
        }
    }

    /** A finger on something that scrolls: stops it, and follows its speed. */
    private fun startDrag(p: Pointer, scroll: Scroll) {
        scroll.stop()
        p.scrollStart = scroll.position
        dragSpeed.start()
    }

    private fun downOnKey(p: Pointer, key: Key) {
        when (key.action) {
            null -> {
                val offers = key.digit != null || key.text in KeySets.ALTERNATES
                if (offers && key.style != Style.DIGIT && !searching) {
                    onHold(p, CHOICES_MS) { openKeyChoices(p, key) }
                }
            }
            Action.DELETE -> {
                click()
                backspace()
                repeatDelete()
            }
            // Held, the emoji key switches keyboards (as the globe does on Gboard).
            Action.EMOJI -> onHold(p, SWITCH_HOLD_MS) {
                p.canceled = true
                popups.hidePreview()
                bump()
                listener?.onSpaceLongPress()
            }
            Action.SPACE -> if (keySwipes() && !searching && !numberPad) {
                // Held a moment, then slid: the cursor.
                onHold(p, CURSOR_HOLD_MS) { startCursor(p) }
            } else {
                onHold(p, SWITCH_HOLD_MS) {
                    p.canceled = true
                    listener?.onSpaceLongPress()
                }
            }
            else -> {}
        }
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

    private fun holdSuggestion(p: Pointer) {
        val slot = suggestions.at(p.downX)
        if (slot < 0 || p.scrolling) return
        p.canceled = true
        bump()
        listener?.onSuggestionLongPress(slot)
    }

    private fun startMagnifier(p: Pointer) {
        if (magnifier != null) return // one at a time
        val held = Layout.nearest(strip.toKeys(p.downX))
        magnifier = Magnifier(this, look, p, held, pickerExtra).also { it.update() }
        bump()
        invalidate()
    }

    /** Holding a key with alternatives: its popup widens into a row of them. */
    private fun openKeyChoices(p: Pointer, key: Key) {
        if (p.canceled || p.swiping) return
        val alternates = KeySets.ALTERNATES[key.text].orEmpty().map {
            if (upper && it.length == 1) it[0].uppercaseChar().toString() else it
        }
        // A top-row letter's digit comes first, over the key, as on Gboard.
        val items = listOfNotNull(key.digit, key.shown(upper)) + alternates
        val own = if (key.digit == null) 0 else 1
        val cell = key.rect.width().coerceIn(pen.dp(36), pen.dp(44))
        popups.open(Popups.Kind.KEY, p, items, 0, key.rect, cell) {
            if (it == own) press(key) else listener?.onText(items[it])
        }
    }

    /** Space held still: from now, sliding moves the cursor; the keyboard dims to show it. */
    private fun startCursor(p: Pointer) {
        if (p.canceled || p.swiping) return
        p.cursoring = true
        p.cursorX = p.x
        popups.hidePreview()
        bump()
        invalidate()
    }

    // ---- it moves

    private fun move(p: Pointer) {
        if (popups.follow(p)) return
        when (p.region) {
            Region.SUGGESTIONS -> {
                val max = suggestions.maxScroll
                if ((max > 0 || p.scrolling) && suggestions.scroll.drag(p, max, sizes.touchSlop)) cancelTimers(p)
            }
            Region.EMOJI_GRID -> if (emoji.drag(p, canPage = panel == Panel.EMOJI)) cancelTimers(p)
            Region.CLIP_LIST -> if (clips.drag(p)) cancelTimers(p)
            Region.SEARCH_RESULTS -> search.drag(p)
            Region.KEY -> if (p.cursoring) {
                moveCursor(p)
            } else if (!p.canceled && keySwipes() && p.key?.action != Action.DELETE) {
                moveOnKey(p)
            }
            Region.STRIP -> if (!p.canceled) moveOnStrip(p)
            else -> {}
        }
    }

    /** A character per step of the finger, with a tick for each. */
    private fun moveCursor(p: Pointer) {
        val step = pen.dp(9)
        while (abs(p.x - p.cursorX) >= step) {
            val dir = if (p.x > p.cursorX) 1 else -1
            listener?.onCursor(dir)
            p.cursorX += dir * step
            tick()
        }
    }

    private fun moveOnStrip(p: Pointer) {
        val m = magnifier
        if (m?.owner === p) {
            m.update()
            return
        }
        invalidate() // the swipe guide and the keys' lean follow the finger
        if (abs(p.dx) > sizes.swipe || abs(p.dy) > sizes.swipe) cancelTimers(p) // a swipe, not a hold
        // Sideways or down by a swipe's length, or up until the guide is in full: no longer a tap.
        if (abs(p.dx) > sizes.swipe || p.dy > sizes.swipe || guide.isFull(p.dx, p.dy)) p.strayed = true
        maybeDeleteWords(p)
    }

    /**
     * Whether swipes that start on a key work: on the full, symbol and number
     * keyboards, but not the emoji panel, where dragging scrolls.
     */
    private fun keySwipes(): Boolean = if (panel == Panel.NONE) symbols || base != Base.STRIP else searching

    /**
     * A finger that went down on a key: once it moves a swipe's length it is a
     * swipe, not a key press, with the strip's swipes (delete a word, space,
     * enter). A clear swipe down goes back: from emoji search to the panel, from
     * symbols to the keyboard they opened over, from the full keyboard to the strip.
     */
    private fun moveOnKey(p: Pointer) {
        if (p.dy > sizes.swipe * 1.5f && p.dy > abs(p.dx) * 1.5f && (searching || symbols || base == Base.FULL)) {
            click()
            when {
                searching -> slideSearch(false)
                symbols -> animateChange { setSymbols(false) }
                else -> slideTo(full = false)
            }
            return
        }
        if (!p.swiping && (abs(p.dx) > sizes.swipe || abs(p.dy) > sizes.swipe)) {
            p.swiping = true
            popups.hidePreview() // a swipe, not this key
            cancelTimers(p) // no long press on space once it's a swipe
        }
        if (!p.swiping) return
        invalidate() // drops the key's pressed look; the swipe guide and the keys' lean follow the finger
        maybeDeleteWords(p)
    }

    /** A finger on the strip that would type a letter (or number) if let go now. */
    private fun isStripTap(p: Pointer) = p.region == Region.STRIP && !p.canceled && magnifier?.owner !== p &&
        abs(p.dx) <= sizes.swipe && abs(p.dy) <= sizes.swipe

    /** A finger swiping sideways (on the strip, or from a key), so the characters lean after it. */
    private fun swipingSideways(p: Pointer): Boolean {
        if (p.canceled || magnifier?.owner === p) return false
        if (if (p.region == Region.KEY) !p.swiping else p.region != Region.STRIP) return false
        return abs(p.dx) > sizes.touchSlop && abs(p.dx) > abs(p.dy)
    }

    /** Swiped far enough left to delete a word; right, for a space. */
    private fun swipedLeft(p: Pointer) = p.dx < -sizes.swipe && abs(p.dx) > abs(p.dy)

    private fun swipedRight(p: Pointer) = p.dx > sizes.swipe && abs(p.dx) > abs(p.dy)

    /**
     * A clear diagonal up and to the right, for enter: flatter is space; steeper,
     * or up and to the left, stays the swipe up.
     */
    private fun swipedToEnter(p: Pointer) = enterGesture && hypot(p.dx, p.dy) >= sizes.swipe &&
        SwipeGuide.angleOf(p.dx, p.dy) in SwipeGuide.ENTER_ANGLES

    // ---- it lifts

    private fun up(p: Pointer) {
        cancelTimers(p)
        stopWordRepeat(p)
        popups.releasePreview(p)
        val choices = popups.choices?.takeIf { it.owner === p }
        if (choices != null) {
            popups.clear()
            invalidate()
        }
        val listener = listener ?: return
        if (p.canceled) return
        if (choices != null) {
            click()
            choices.onPick(choices.selected)
            return
        }
        when (p.region) {
            Region.SUGGESTIONS -> upOnSuggestions(p, listener)
            Region.STRIP -> upOnStrip(p, listener)
            Region.KEY -> upOnKey(p, listener)
            Region.EMOJI_TABS -> upOnTabs(p)
            Region.EMOJI_GRID -> emoji.release(p, dragSpeed.end())?.let { pickEmoji(it, listener) }
            Region.SEARCH_BAR -> if (search.tapBar(p.downX)) back()
            Region.SEARCH_RESULTS -> search.release(p, dragSpeed.end())?.let { pickEmoji(it, listener) }
            Region.CLIP_BAR -> {
                click()
                val copy = clips.tapBar(p.downX)
                if (copy == null) openClips() else listener.onPaste(copy.text)
            }
            Region.CLIP_TITLE -> if (search.isOnBack(clips.titleArea, p.downX)) back()
            Region.CLIP_LIST -> clips.release(p, dragSpeed.end())?.let {
                click()
                listener.onPaste(it.text)
            }
            Region.NONE -> {}
        }
    }

    private fun upOnSuggestions(p: Pointer, listener: Listener) {
        val speed = dragSpeed.end()
        if (p.scrolling) {
            suggestions.scroll.fling(speed, suggestions.maxScroll)
            return
        }
        val slot = suggestions.at(p.downX)
        if (slot < 0) return
        click()
        listener.onSuggestion(slot)
    }

    private fun upOnStrip(p: Pointer, listener: Listener) {
        val m = magnifier
        when {
            m?.owner === p -> {
                magnifier = null
                click()
                when (val mark = m.mark) {
                    null -> listener.onExactLetter(m.letter)
                    KeySets.EMOJI_STAR -> animateChange { setEmoji(true) }
                    else -> listener.onText(mark)
                }
            }
            p.deletingWords && swipedLeft(p) -> {} // deleted while the finger moved
            swipedToEnter(p) -> {
                // From any swipe, even after deleting: where the finger lets go counts.
                click()
                enter()
            }
            swipedRight(p) -> space()
            p.dy < -sizes.swipe -> {
                click()
                if (strip.numbers) setNumbers(false, down = false) else slideTo(full = true)
            }
            p.dy > sizes.swipe && !p.deletingWords -> {
                click()
                setNumbers(!strip.numbers)
            }
            !p.deletingWords && !p.strayed -> tapStrip(p)
        }
    }

    /** Types the letter or number a finger went down on. */
    private fun tapStrip(p: Pointer) {
        click()
        if (strip.numbers) {
            strip.numbersUsed = true
            listener?.onText(strip.number(p.downX))
        } else {
            listener?.onLetterTap(strip.toKeys(p.downX))
        }
    }

    /** Types a strip tap still in progress now. */
    private fun settleStripTap(p: Pointer) {
        cancelTimers(p)
        p.canceled = true
        tapStrip(p)
    }

    private fun upOnKey(p: Pointer, listener: Listener) {
        when {
            p.cursoring -> listener.onCursorDone()
            !p.swiping -> p.key?.let(::press)
            p.deletingWords && swipedLeft(p) -> {} // deleted while the finger moved
            swipedToEnter(p) -> {
                click()
                if (searching) showSearchResults() else enter()
            }
            swipedRight(p) -> space()
        }
    }

    private fun upOnTabs(p: Pointer) {
        if (panel != Panel.RESULTS) {
            if (emoji.tapTabs(p.downX)) slideSearch(true)
        } else if (search.isOnBack(emoji.tabsArea, p.downX)) {
            back()
        } else {
            click()
            slideSearch(true) // the query: to change it
        }
    }

    private fun pickEmoji(e: String, listener: Listener) {
        click()
        emoji.use(e)
        listener.onEmoji(e)
        invalidate()
    }

    /** Does what a key does. */
    private fun press(k: Key) {
        if (k.action != Action.DELETE) click()
        when (k.action) {
            null -> {
                val text = k.text ?: return
                when {
                    searching -> search.type(text)
                    k.isLetter -> listener?.onKeyLetter(text[0])
                    else -> listener?.onText(text)
                }
            }
            Action.DELETE -> {} // acts when pressed, with repeat
            Action.MODE -> animateChange { setSymbols(!symbols) }
            Action.PAGE -> {
                symbolPage = 1 - symbolPage
                relayout()
            }
            Action.LETTERS -> animateChange { setSymbols(false) }
            Action.EMOJI -> animateChange { setEmoji(true) }
            Action.SHIFT -> listener?.onShift()
            Action.SPACE -> space()
            Action.ENTER -> enter()
            Action.SEARCH -> showSearchResults()
        }
    }

    /** A space, which also ends a number: back to letters. */
    private fun space() {
        if (searching) return search.space()
        if (strip.numbersUsed) setNumbers(false)
        listener?.onSpace()
    }

    private fun enter() {
        setNumbers(false)
        listener?.onEnter()
    }

    // ---- deleting, and keeping on

    private fun backspace() {
        if (searching) search.backspace() else listener?.onBackspace()
    }

    private fun deleteWord() {
        if (searching) search.deleteWord() else listener?.onDeleteWord()
    }

    /** Backspace held: keeps deleting. */
    private fun repeatDelete() {
        val again = object : Runnable {
            override fun run() {
                backspace()
                handler.postDelayed(this, REPEAT_MS)
            }
        }
        deleteRepeat = again
        handler.postDelayed(again, REPEAT_START_MS)
    }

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
                if (p.dx < -sizes.swipe) { // not while slid back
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

    private fun stopWordRepeat(p: Pointer) {
        p.wordRepeat?.let(handler::removeCallbacks)
        p.wordRepeat = null
    }

    private fun cancelTimers(p: Pointer) {
        p.longPress?.let(handler::removeCallbacks)
        p.longPress = null
        if (p.key?.action == Action.DELETE) {
            deleteRepeat?.let(handler::removeCallbacks)
            deleteRepeat = null
        }
    }

    /** Tells whether a shift tap lands soon enough after the last one to lock caps. */
    fun isDoubleShiftTap(): Boolean {
        val now = System.currentTimeMillis()
        val double = now - lastShiftTap < DOUBLE_TAP_MS
        lastShiftTap = now
        return double
    }

    companion object {
        /** The enter labels for a field's action, each drawn as an icon, as on Gboard. */
        const val SEARCH = "⌕"
        const val GO = "→"
        const val SEND = "➤"
        const val NEXT = "→|"
        const val PREVIOUS = "|←"
        const val DONE = "✓"

        /** The parts a finger can fling, whose speed is followed to the end. */
        private val SCROLLS = setOf(Region.SUGGESTIONS, Region.EMOJI_GRID, Region.CLIP_LIST)

        /** Holding the strip this long opens the magnifier; */
        private const val MAGNIFIER_MS = 300L

        /** space, moves the cursor; */
        private const val CURSOR_HOLD_MS = 250L

        /** space where it can't, or the emoji key, switches keyboards; */
        private const val SWITCH_HOLD_MS = 600L

        /** a suggestion, offers to forget it; */
        private const val SUGGESTION_HOLD_MS = 500L

        /** a key, opens its accents; an emoji, its skin tones. */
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
    }
}
