package com.keyline.ime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The clipboard history's file: what it keeps across a restart, and for how long. */
@RunWith(RobolectricTestRunner::class)
class ClipboardFileTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val file get() = File(kb.app.noBackupFilesDir, "clips.txt")

    @Test
    fun aCopyLeavesTheFileWhenItsHourIsUp() {
        kb.field()
        kb.copy("expiring-copy")
        assertTrue("expiring-copy" in file.readText())
        kb.idle(30 * 60_000)
        assertTrue("still there after half an hour", "expiring-copy" in file.readText())
        // Nothing else happens: the keyboard takes it out by itself.
        kb.idle(31 * 60_000)
        assertFalse(file.readText(), "expiring-copy" in file.readText())
    }

    @Test
    fun copiesAreKeptAcrossARestart() {
        kb.field()
        kb.copy("kept copy")
        kb = RunningKeyboard()
        assertEquals(listOf("kept copy"), kb.clips().map { it.text })
    }
}
