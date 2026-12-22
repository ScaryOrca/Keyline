package com.keyline.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Copies offered in the suggestion bar: a new copy for a minute, then the
 * history's newest for the rest of its hour. What is cleared off the clipboard,
 * pasted, or expired stays out of the bar, and a password manager's copies are
 * shown as dots and never kept.
 */
@RunWith(RobolectricTestRunner::class)
class ClipboardBarTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    /** The copy the keyboard is holding on to, to offer for its minute, or null. */
    private fun heldCopy(): Any? =
        KeylineService::class.java.getDeclaredField("newCopy").apply { isAccessible = true }.get(kb.service)

    private fun hiddenClips() = kb.clips().filter { it.hidden }.map { it.text }

    @Test
    fun aCopyIsOffered() {
        kb.field()
        kb.copy("some text")
        assertEquals(listOf("some text"), kb.bar())
        assertEquals("CLIPBOARD", kb.barIcon())
    }

    @Test
    fun aPasswordManagersCopyIsOfferedAsDotsAndNotKept() {
        kb.field()
        kb.copy("hunter2", sensitive = true)
        assertEquals(listOf("••••••"), kb.bar())
        assertTrue(kb.clips().none { it.text == "hunter2" })
    }

    @Test
    fun aClearedPasswordIsNoLongerOffered() {
        kb.field()
        kb.copy("hunter2", sensitive = true)
        kb.clearClipboard()
        assertFalse("••••••" in kb.bar())
        assertNull("let go of", heldCopy())
    }

    @Test
    fun aPictureCopiedReplacesTheOffer() {
        kb.field()
        kb.copy("some text")
        kb.copyPicture()
        assertNull(heldCopy())
        assertFalse("some text" in kb.bar())
    }

    @Test
    fun aPasswordIsLetGoOfAfterItsMinute() {
        kb.field()
        kb.copy("hunter3", sensitive = true)
        kb.idle(61_000)
        assertNull(heldCopy())
        assertFalse("••••••" in kb.bar())
    }

    @Test
    fun aClearedCopyDoesNotComeBackFromTheHistory() {
        kb.field()
        kb.copy("ordinary text")
        kb.clearClipboard()
        assertFalse("ordinary text" in kb.bar())
        kb.field()
        assertFalse("not in another field either", "ordinary text" in kb.bar())
        kb.copy("next text")
        assertEquals("a new copy is offered", listOf("next text"), kb.bar())
    }

    @Test
    fun theHistoryFillsTheBarForTheHourThenNot() {
        kb.field()
        kb.copy("next text")
        kb.idle(2 * 60_000)
        assertEquals("past its minute, from the history", listOf("next text"), kb.bar())
        // The hour runs out with the keyboard sitting idle.
        kb.idle(59 * 60_000)
        assertFalse(kb.bar().toString(), "next text" in kb.bar())
    }

    @Test
    fun aPastedPasswordHoldsNothingAndHidesNothing() {
        kb.field()
        kb.copy("ordinary text")
        kb.clearClipboard()
        assertEquals(listOf("ordinary text"), hiddenClips())
        kb.copy("hunter2", sensitive = true)
        kb.service.onPaste("hunter2")
        assertEquals("the cleared copy is still the one hidden", listOf("ordinary text"), hiddenClips())
        kb.idle(61_000)
        kb.field()
        assertFalse("ordinary text" in kb.bar())
    }

    @Test
    fun clearingAPasswordHidesNoOtherCopy() {
        kb.field()
        kb.copy("another text")
        kb.copy("hunter3", sensitive = true)
        kb.clearClipboard()
        assertFalse(hiddenClips().toString(), "another text" in hiddenClips())
    }

    @Test
    fun aClearedCopyStaysHiddenAfterARestart() {
        kb.field()
        kb.copy("ordinary text")
        kb.clearClipboard()
        assertFalse("ordinary text" in kb.bar())

        // Android makes the keyboard again: the history is read from its file.
        kb = RunningKeyboard()
        kb.field()
        assertEquals("still in the history, still hidden", listOf("ordinary text" to true), kb.clips().map { it.text to it.hidden })
        assertFalse("ordinary text" in kb.bar())
        kb.copy("ordinary text")
        assertEquals("copied again, offered again", listOf("ordinary text"), kb.bar())
    }
}
