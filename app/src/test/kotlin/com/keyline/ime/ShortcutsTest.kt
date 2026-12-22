package com.keyline.ime

import com.keyline.engine.Decoder.Tap
import com.keyline.engine.Layout
import com.keyline.engine.TouchModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutsTest {
    private val file = File.createTempFile("shortcuts", ".tsv").apply { deleteOnExit() }
    private val shortcuts = Shortcuts(file).apply {
        put(Shortcuts.Item("omw", "on my way"))
        put(Shortcuts.Item("@@", "me@example.com"))
        put(Shortcuts.Item("Addr", "1 Main St\nTown"))
    }

    private fun keys(s: String) = s.map { Tap.key(it - 'a', Layout.ENGLISH) }

    private fun taps(s: String, off: Float = 0f) = s.map { Tap.at(Layout.ENGLISH.x(it - 'a') + off) }

    private fun spelled(taps: List<Tap>) = shortcuts.spelled(taps, TouchModel(), Layout.ENGLISH)?.name

    @Test
    fun savedAndLoaded() {
        shortcuts.save()
        assertEquals(shortcuts.items.map { it.name to it.text }, Shortcuts.load(file).items.map { it.name to it.text })
    }

    @Test
    fun oneOfEachNameWhateverItsCase() {
        shortcuts.put(Shortcuts.Item("OMW", "oh my word"))
        assertEquals(listOf("@@", "Addr", "OMW"), shortcuts.items.map { it.name })
        assertEquals("oh my word", shortcuts.find("omw")?.text)
        shortcuts.remove(shortcuts.find("Omw")!!)
        assertNull(shortcuts.find("omw"))
    }

    @Test
    fun keysMustSpellIt() {
        assertEquals("omw", spelled(keys("omw")))
        assertEquals("Addr", spelled(keys("addr")))
        for (other in listOf("omq", "om", "omww", "imw")) assertNull(other, spelled(keys(other)))
    }

    @Test
    fun tapsMustBeNearIt() {
        assertEquals("omw", spelled(taps("omw", 0.9f)))
        assertNull(spelled(taps("omw", 1.6f)))
        assertNull(spelled(taps("the")))
    }

    @Test
    fun knowsHowOneStarts() {
        assertTrue(shortcuts.mayBecome("@"))
        assertTrue(shortcuts.mayBecome("OM"))
        assertFalse(shortcuts.mayBecome(""))
        assertFalse(shortcuts.mayBecome("omw."))
    }

    @Test
    fun damagedLinesAreSkipped() {
        for (line in listOf("", "s", "s\ta", "s\t\tb", "s\ta b\tc", "s\ta\t ", "x\ta\tb")) assertNull(line, Shortcuts.Item.fromLine(line))
    }
}
