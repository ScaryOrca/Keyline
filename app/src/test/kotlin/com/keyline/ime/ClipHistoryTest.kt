package com.keyline.ime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClipHistoryTest {
    @get:Rule
    val dir = TemporaryFolder()

    @Test
    fun newestFirstAndOnce() {
        val history = ClipHistory(File(dir.newFolder(), "clips.txt"))
        history.add("a", 0)
        history.add("b", 1)
        history.add("a", 2)
        assertEquals(listOf("a", "b"), history.items(3).map { it.text })
    }

    @Test
    fun unpinnedExpireAfterAnHourPinnedStay() {
        val history = ClipHistory(File(dir.newFolder(), "clips.txt"))
        history.add("keep", 0)
        history.add("go", 0)
        history.setPinned(history.items(0).single { it.text == "keep" }, true)
        assertEquals(listOf("keep"), history.items(ClipHistory.LIFETIME_MS + 1).map { it.text })
    }

    @Test
    fun expiredCopiesLeaveTheFileWhenLookedAt() {
        val folder = dir.newFolder()
        val history = ClipHistory.load(folder, now = 0)
        history.add("secret", 0)
        history.add("pinned", 0)
        history.setPinned(history.items(0).first(), true)
        history.save()
        val file = File(folder, "clips.txt")
        assertTrue("secret" in file.readText())
        assertEquals(ClipHistory.LIFETIME_MS, history.nextExpiry())
        history.items(ClipHistory.LIFETIME_MS + 1)
        assertFalse("secret" in file.readText())
        assertTrue("pinned" in file.readText())
        assertNull(history.nextExpiry())
    }

    @Test
    fun expiredCopiesLeaveTheFileWhenLoaded() {
        val folder = dir.newFolder()
        ClipHistory.load(folder, now = 0).apply {
            add("secret", 0)
            save()
        }
        // Not looked at again until the next start, after the hour.
        assertEquals(emptyList<String>(), ClipHistory.load(folder, now = ClipHistory.LIFETIME_MS + 1).items(ClipHistory.LIFETIME_MS + 1).map { it.text })
        assertFalse("secret" in File(folder, "clips.txt").readText())
    }

    @Test
    fun hiddenCopyStaysHiddenAfterLoading() {
        val folder = dir.newFolder()
        val now = System.currentTimeMillis()
        ClipHistory.load(folder, now).apply {
            add("older", now)
            add("cleared", now)
            assertTrue(hide("cleared"))
            save()
        }
        val file = File(folder, "clips.txt")
        assertEquals(1, file.readText().split("cleared").size - 1) // by its place, not its text again
        val loaded = ClipHistory.load(folder, now)
        assertEquals(listOf("cleared"), loaded.items(now).filter { it.hidden }.map { it.text })
        assertEquals(listOf("cleared", "older"), loaded.items(now).map { it.text })
        loaded.add("cleared", now)
        assertEquals(emptyList<String>(), loaded.items(now).filter { it.hidden }.map { it.text }) // copied again
    }

    @Test
    fun hiddenCopyLeavesTheFileWithItsItem() {
        val folder = dir.newFolder()
        ClipHistory.load(folder, now = 0).apply {
            add("cleared", 0)
            hide("cleared")
            save()
            items(ClipHistory.LIFETIME_MS + 1)
        }
        assertEquals("", File(folder, "clips.txt").readText())
    }

    @Test
    fun onlyKeptCopiesAreHidden() {
        val history = ClipHistory(File(dir.newFolder(), "clips.txt"))
        history.add("ordinary", 0)
        history.hide("ordinary")
        assertFalse(history.hide("a password, never kept"))
        assertEquals(listOf(true), history.items(0).map { it.hidden }) // still hidden
    }

    @Test
    fun survivesSavingIncludingLineBreaks() {
        val folder = dir.newFolder()
        val text = "line one\nline\ttwo \\ end"
        val now = System.currentTimeMillis()
        val history = ClipHistory.load(folder)
        history.add(text, now)
        history.add("pinned", now)
        history.setPinned(history.items(now).first(), true)
        history.save()

        val back = ClipHistory.load(folder).items(now)
        assertEquals(listOf("pinned", text), back.map { it.text })
        assertTrue(back.first().pinned)
    }
}
