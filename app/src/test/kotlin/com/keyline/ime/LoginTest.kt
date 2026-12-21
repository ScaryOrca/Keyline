package com.keyline.ime

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.text.InputType
import android.text.Selection
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import androidx.autofill.inline.Renderer
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * A password manager's entries (inline suggestions), shown over the suggestion
 * bar while the field is empty and nothing else needs the bar. Drawn for real
 * (native graphics), since how much of an entry fits depends on its text.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoginTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val service get() = kb.service
    private val view get() = kb.view

    private val logins get() = KeylineService::class.java.getDeclaredField("logins").apply { isAccessible = true }.get(service) as Logins

    /** The entries' bar, over the suggestion bar, and the row of entries in it (the copy key first). */
    private val entriesBar get() = kb.frame.getChildAt(1) as HorizontalScrollView
    private val row get() = entriesBar.getChildAt(0) as ViewGroup

    private fun shown(): Boolean {
        kb.layOut()
        return entriesBar.visibility == View.VISIBLE
    }

    /** An entry as a password manager draws it, for the keyboard's request. */
    private fun entry(title: String, subtitle: String): View {
        val spec = service.onCreateInlineSuggestionsRequest(Bundle())!!.inlinePresentationSpecs[0]
        assertTrue(UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1))
        val icon = Icon.createWithResource(kb.app, com.keyline.R.drawable.ic_keyboard)
        val intent = PendingIntent.getActivity(kb.app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        val slice = InlineSuggestionUi.newContentBuilder(intent).setTitle(title).setSubtitle(subtitle).setStartIcon(icon).build().slice
        val view = Renderer.render(kb.app, slice, spec.style)!!
        view.measure(
            View.MeasureSpec.makeMeasureSpec(spec.maxSize.width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(spec.maxSize.height, View.MeasureSpec.EXACTLY),
        )
        view.layoutParams = ViewGroup.LayoutParams(view.measuredWidth, view.measuredHeight)
        return view
    }

    /** The password manager answers with [n] entries. */
    private fun answer(n: Int = 3) {
        val all = listOf(entry("Library", "sam@example.com"), entry("Library", "jo@example.com"), entry("Bitwarden", "My vault"))
        Logins::class.java.getDeclaredMethod("set", List::class.java).apply { isAccessible = true }.invoke(logins, all.take(n))
        kb.layOut()
    }

    private fun touch(action: Int, x: Float, y: Float) {
        kb.touch(action, x, y)
        kb.layOut()
    }

    @Test
    fun entriesShowAtTheBarWhenGiven() {
        kb.field(EMAIL)
        assertFalse("none yet", shown())
        answer()
        assertTrue(shown())
        assertEquals(view.barHeight, entriesBar.top)
        assertEquals(view.barHeight, entriesBar.height)
        assertEquals(WIDTH, entriesBar.width)
    }

    @Test
    fun entriesPastTheEdgeAreCutOrHiddenUntilScrolledTo() {
        kb.field(EMAIL)
        answer()
        val second = row.getChildAt(2)
        assertTrue("the second is cut", second.clipBounds.width() < second.width && second.clipBounds.left == 0)
        assertEquals("the third is past the edge", View.INVISIBLE, row.getChildAt(3).visibility)
        entriesBar.scrollTo(row.width, 0)
        kb.layOut()
        val third = row.getChildAt(3)
        assertTrue("scrolled to: whole", third.visibility == View.VISIBLE && third.clipBounds.width() == third.width)
        assertEquals("the first is now past the edge", View.INVISIBLE, row.getChildAt(1).visibility)
    }

    @Test
    fun typingHidesThemAndAnEmptyFieldBringsThemBack() {
        kb.field(EMAIL)
        answer()
        kb.keys("m")
        assertFalse(shown())
        service.onBackspace()
        assertTrue(shown())

        kb.keys("me")
        service.onStartInputView(EditorInfo().apply { inputType = EMAIL }, true)
        assertFalse("restarted with text in it", shown())
        repeat(2) { service.onBackspace() }
        assertTrue(shown())
    }

    @Test
    fun aFingerOnALetterNeedsTheBarButShiftDoesNot() {
        kb.field(EMAIL)
        answer()
        val letterY = view.barHeight * 2 + 60f
        touch(MotionEvent.ACTION_DOWN, 60f, letterY)
        assertFalse("a letter held", shown())
        touch(MotionEvent.ACTION_CANCEL, 60f, letterY)
        assertTrue(shown())

        val shiftY = view.barHeight * 2 + 165f * 2 + 60f
        touch(MotionEvent.ACTION_DOWN, 80f, shiftY)
        assertTrue("shift held", shown())
        touch(MotionEvent.ACTION_UP, 80f, shiftY)
        assertTrue(shown())
        assertNotEquals(Shift.OFF, view.shift)
    }

    @Test
    fun symbolsAndEmojiHideThem() {
        kb.field(EMAIL)
        answer()
        view.setSymbols(true)
        assertFalse(shown())
        view.setSymbols(false)
        assertTrue(shown())
        view.setEmoji(true)
        assertFalse(shown())
        view.setEmoji(false)
        assertTrue(shown())
    }

    @Test
    fun aNewFieldStartsWithoutAndAnEmptyAnswerHidesThem() {
        kb.field(EMAIL)
        answer()
        kb.field(PASSWORD)
        assertFalse(shown())
        assertTrue(logins.entries.isEmpty())
        answer(1)
        assertTrue(shown())
        kb.keys("x")
        assertFalse(shown())
        service.onBackspace()
        assertTrue(shown())
        logins.receive(emptyList())
        assertFalse(shown())
    }

    @Test
    fun theyMoveToAViewMadeAgain() {
        kb.field(EMAIL)
        answer(2)
        val newFrame = service.onCreateInputView() as KeyboardFrame
        val newRow = (newFrame.getChildAt(1) as ViewGroup).getChildAt(0) as ViewGroup
        assertEquals("the copy key and both entries", 3, newRow.childCount)
        assertEquals("only the copy key left behind", 1, row.childCount)
    }

    @Test
    fun deletedTextIsOfferedFirst() {
        val field = kb.field(full = false)
        answer()
        field.text.append("hello")
        Selection.setSelection(field.text, 5)
        kb.synced(field)
        service.onDeleteWord()
        kb.synced(field)
        assertFalse(shown())
        assertEquals("hello", kb.bar()[0])
        service.onSuggestion(0)
        assertFalse("put back: the field isn't empty", shown())
    }

    @Test
    fun theStripAndCompactModeShowThemToo() {
        kb.field(full = false)
        answer()
        touch(MotionEvent.ACTION_DOWN, 400f, view.barHeight * 2 + 100f)
        assertFalse("a finger on the strip", shown())
        touch(MotionEvent.ACTION_CANCEL, 400f, view.barHeight * 2 + 100f)
        assertTrue(shown())
        view.compact = true
        assertTrue(shown())
        assertTrue("inside the compact keyboard", entriesBar.left > 0 && entriesBar.right < WIDTH)
    }

    @Test
    fun aCopyIsOfferedBesideThem() {
        val field = kb.field(full = false)
        answer()
        assertEquals("no copy yet", View.GONE, row.getChildAt(0).visibility)
        kb.copy("123456")
        KeylineService::class.java.getDeclaredMethod("showLogins").apply { isAccessible = true }.invoke(service)
        assertTrue(shown())
        assertEquals(View.VISIBLE, row.getChildAt(0).visibility)
        row.getChildAt(0).performClick()
        assertEquals("123456", field.toString())
        assertFalse("pasted: the field isn't empty", shown())
    }

    @Test
    fun aNumberPadAsksForNone() {
        InputMethodService::class.java.getDeclaredField("mInputEditorInfo").apply { isAccessible = true }
            .set(service, EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER })
        assertNull(service.onCreateInlineSuggestionsRequest(Bundle()))
    }

    @Test
    fun finishingTheFieldDropsThem() {
        kb.field(EMAIL)
        answer()
        service.onFinishInput()
        assertFalse(shown())
        assertTrue(logins.entries.isEmpty())
    }

    companion object {
        const val EMAIL = TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        const val PASSWORD = TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        const val WIDTH = 1176
    }
}
