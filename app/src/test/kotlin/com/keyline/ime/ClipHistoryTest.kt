package com.keyline.ime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClipHistoryTest {
    @get:Rule
    val dir = TemporaryFolder()

    @Test
    fun newestFirstAndOnce() {
        val history = ClipHistory(File("unused"))
        history.add("a", 0)
        history.add("b", 1)
        history.add("a", 2)
        assertEquals(listOf("a", "b"), history.items(3).map { it.text })
    }

    @Test
    fun unpinnedExpireAfterAnHourPinnedStay() {
        val history = ClipHistory(File("unused"))
        history.add("keep", 0)
        history.add("go", 0)
        history.setPinned(history.items(0).single { it.text == "keep" }, true)
        assertEquals(listOf("keep"), history.items(ClipHistory.LIFETIME_MS + 1).map { it.text })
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
