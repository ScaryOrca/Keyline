package com.keyline.ime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val clip = "[end]\nline\ttwo \\ end"
    private val backup = Backup(
        settings = mapOf("compact" to "true", "recent_emoji" to "👍 🎉"),
        touch = "even 0.25000 12 0.1",
        words = mapOf(
            Language.ENGLISH to "u\tkeyline\t3\nx\tthe\nb\tuse\tkeyline\t2\n",
            Language.SPANISH to "u\tñandú\t2\n",
        ),
        shortcuts = listOf(Shortcuts.Item("[end]", "1 Main St\nTown\t\\")),
        clips = listOf(ClipHistory.Item(clip, 5, pinned = true)),
    )

    @Test
    fun comesBackAsWritten() {
        val back = Backup.read(backup.write())!!
        assertEquals(backup.settings, back.settings)
        assertEquals(backup.touch, back.touch)
        assertEquals(backup.words.mapValues { it.value.trim() }, back.words)
        assertEquals(listOf("[end]" to "1 Main St\nTown\t\\"), back.shortcuts.map { it.name to it.text })
        assertEquals(listOf(clip), back.clips.map { it.text })
        assertTrue(back.clips.single().pinned)
    }

    @Test
    fun survivesOtherLineEndings() {
        assertEquals(backup.settings, Backup.read(backup.write().replace("\n", "\r\n"))?.settings)
    }

    /** A backup as a release wrote it: files kept in the test resources, written by that release's code. */
    private fun released(version: String): Backup {
        val text = javaClass.getResource("/backups/backup-$version.txt")!!.readText()
        return Backup.read(text)!!
    }

    /** v0.1 had no shortcuts. */
    @Test
    fun readsV01() {
        val old = released("v0.1")
        assertEquals(backup.settings, old.settings)
        assertEquals(backup.touch, old.touch)
        assertEquals(mapOf(Language.ENGLISH to "u\tkeyline\t3\nx\tthe\nb\tuse\tkeyline\t2"), old.words)
        assertEquals(emptyList<Shortcuts.Item>(), old.shortcuts)
        assertEquals(listOf(clip), old.clips.map { it.text })
        assertTrue(old.clips.single().pinned)
    }

    /** v0.2 to v0.4, before Spanish: English words only, in "[words]". */
    @Test
    fun readsV04() {
        val old = released("v0.4")
        assertEquals(backup.settings, old.settings)
        assertEquals(backup.touch, old.touch)
        assertEquals(mapOf(Language.ENGLISH to "u\tkeyline\t3\nx\tthe\nb\tuse\tkeyline\t2"), old.words)
        assertEquals(listOf("[end]" to "1 Main St\nTown\t\\\\"), old.shortcuts.map { it.name to it.text })
        assertEquals(listOf(clip), old.clips.map { it.text })
    }

    @Test
    fun emptyIsStillABackup() {
        assertNotNull(Backup.read(Backup(emptyMap(), "", emptyMap(), emptyList(), emptyList()).write()))
    }

    @Test
    fun refusesOtherFilesAndCutOffOnes() {
        val whole = backup.write()
        assertNull(Backup.read(""))
        assertNull(Backup.read("some other text\n[end]\n"))
        for (length in 0 until whole.trim().length) assertNull(Backup.read(whole.take(length)))
    }

    @Test
    fun restoredPinsJoinTheOnesThere() {
        val history = ClipHistory(File(dir.newFolder(), "clips.txt"))
        history.add("both", 10)
        history.add("new", 20)
        val pins = listOf("old" to 1L, "both" to 2L).map { (text, time) -> ClipHistory.Item(text, time, pinned = true) }
        repeat(2) { history.restore(pins) }
        assertEquals(listOf("new", "both", "old"), history.items(20).map { it.text })
        assertEquals(listOf("both", "old"), history.pinned.map { it.text })
    }
}
