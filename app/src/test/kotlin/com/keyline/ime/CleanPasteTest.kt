package com.keyline.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Links pasted without their tracking, when that setting is on. */
@RunWith(RobolectricTestRunner::class)
class CleanPasteTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val panel get() = KeylineView::class.java.getDeclaredField("clips").apply { isAccessible = true }.get(kb.view) as ClipPanel

    /** With the setting [on], copies [DIRTY] and pastes it from the bar and the panel, as [wanted]. */
    private fun pastes(on: Boolean, wanted: String) {
        Prefs.setCleanLinks(kb.app, on)
        kb.idle()
        val field = kb.field()
        kb.copy(DIRTY)
        assertEquals(listOf(wanted), kb.bar())
        assertEquals("the panel shows it the same way", on, panel.cleanLinks)
        kb.service.onSuggestion(0)
        assertEquals(wanted, field.toString())
        assertEquals("the history keeps the original", DIRTY, kb.clips()[0].text)
        assertTrue("not offered again", kb.bar().none { "youtu" in it })

        val other = kb.field()
        kb.service.onPaste(DIRTY) // from the clipboard panel
        assertEquals(wanted, other.toString())
    }

    @Test
    fun offByDefaultLinksPasteAsCopied() {
        assertFalse(Prefs.cleanLinks(kb.app))
        pastes(on = false, wanted = DIRTY)
    }

    @Test
    fun onLinksPasteWithoutTracking() {
        pastes(on = true, wanted = CLEAN)
        assertEquals("true", Prefs.export(kb.app)["clean_links"])
    }

    companion object {
        const val DIRTY = "https://youtu.be/abc?si=Q1&t=90"
        const val CLEAN = "https://youtu.be/abc?t=90"
    }
}
