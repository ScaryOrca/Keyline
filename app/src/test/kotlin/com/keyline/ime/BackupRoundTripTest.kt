package com.keyline.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast

/**
 * A backup through the settings screen: a used keyboard exported to a file and
 * imported again, after the keyboard has changed, comes back as it was.
 */
@RunWith(RobolectricTestRunner::class)
class BackupRoundTripTest {
    private lateinit var kb: RunningKeyboard
    private lateinit var activity: Activity
    private lateinit var clips: ClipHistory
    private lateinit var emoji: EmojiData
    private lateinit var learned: Pair<String, String>
    private val file = Uri.parse("content://x/k.txt")

    @Before
    fun start() {
        // The app's one list of shortcuts belongs to an earlier test's app.
        Shortcuts::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        kb = RunningKeyboard()
        kb.forgetLearning()
        val app = kb.app
        val words = kb.engine.decoder!!.languageModel
        @Suppress("UNCHECKED_CAST")
        emoji = (KeylineView::class.java.getDeclaredField("emojiData").apply { isAccessible = true }.get(kb.view) as Lazy<EmojiData>).value
        clips = ClipHistory.get(app)
        val now = System.currentTimeMillis()

        // A keyboard in use.
        repeat(3) { words.learn("zorblax", "the") }
        words.learn("ferrin", null)
        words.setForm("Ferrin")
        words.forget("pizza")
        repeat(50) { kb.engine.decoder!!.touchModel.observe(4f, 4) }
        Prefs.setCompact(app, true)
        Prefs.setAutocorrect(app, false)
        Prefs.setSkinTone(app, 3)
        emoji.use(app, "🎉")
        emoji.use(app, "🍕")
        Shortcuts.get(app).put(Shortcuts.Item("omw", "on my way"))
        clips.add("private note\n2", now)
        clips.setPinned(clips.items(now)[0], true)
        clips.add("passing", now)
        learned = kb.engine.learned()!!

        activity = Robolectric.buildActivity(BackupActivity::class.java).setup().get()
        kb.idle()
    }

    private fun views(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    /** Taps the settings row titled [title]. */
    private fun tapRow(title: String) {
        var v: View = views(activity.window.decorView).first { it is TextView && it.text.toString() == title }
        while (!v.hasOnClickListeners()) v = v.parent as View
        v.performClick()
    }

    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog

    /** Waits a little for the work done in the background. */
    private fun settle() {
        Thread.sleep(400)
        kb.idle()
    }

    /** Exports to a file, with the pinned clips if [withClips]; returns what was written. */
    private fun export(withClips: Boolean): String {
        val out = ByteArrayOutputStream()
        shadowOf(kb.app.contentResolver).registerOutputStream(file, out)
        tapRow("Export to a file")
        kb.idle()
        val box = views(dialog().window!!.decorView).filterIsInstance<CheckBox>().single()
        assertFalse("clips are left out unless asked for", box.isChecked)
        box.isChecked = withClips
        dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        kb.idle()
        val asked = shadowOf(activity).nextStartedActivityForResult
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(file))
        settle()
        assertEquals("Exported", ShadowToast.getTextOfLatestToast())
        return out.toString("UTF-8")
    }

    /** Picks [content] as the file to import. */
    private fun import(content: ByteArray) {
        tapRow("Import from a file")
        val asked = shadowOf(activity).nextStartedActivityForResult
        shadowOf(kb.app.contentResolver).registerInputStream(file, ByteArrayInputStream(content))
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(file))
        settle()
    }

    /** The keyboard, changed since the export. */
    private fun changeEverything() {
        val app = kb.app
        Shortcuts.get(app).remove(Shortcuts.get(app).find("omw")!!)
        Shortcuts.get(app).put(Shortcuts.Item("brb", "be right back"))
        kb.engine.resetLearning()
        kb.engine.decoder!!.languageModel.learn("quuxly", null)
        Prefs.restore(app, emptyMap())
        Prefs.setNumberRow(app, true)
        clips.remove(clips.pinned[0])
        settle()
        assertFalse(kb.view.compact)
    }

    @Test
    fun pinnedClipsAreExportedOnlyWhenAskedFor() {
        val plain = export(withClips = false)
        assertFalse("private" in plain)
        val full = export(withClips = true)
        assertTrue("private note" in full)
        assertFalse("unpinned copies never", "passing" in full)
    }

    @Test
    fun badFilesChangeNothing() {
        val full = export(withClips = true)
        changeEverything()
        val before = kb.engine.learned()
        val dialogBefore = ShadowDialog.getLatestDialog()
        val bad = listOf(full.dropLast(20).toByteArray(), ByteArray(0), ByteArray(3000) { (it * 7).toByte() }, "hello".toByteArray())
        for (content in bad) {
            ShadowToast.reset()
            import(content)
            assertEquals("That isn't a complete Keyline backup", ShadowToast.getTextOfLatestToast())
            assertSame("nothing asked", dialogBefore, ShadowDialog.getLatestDialog())
        }
        assertEquals(before, kb.engine.learned())
    }

    @Test
    fun cancellingChangesNothing() {
        val full = export(withClips = true)
        changeEverything()
        val before = kb.engine.learned()
        import(full.toByteArray())
        dialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        kb.idle()
        assertEquals(before, kb.engine.learned())
        assertTrue(Prefs.numberRow(kb.app))
    }

    @Test
    fun anImportBringsEverythingBack() {
        val full = export(withClips = true)
        changeEverything()
        repeat(2) { // and importing twice changes nothing more
            import(full.toByteArray())
            dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            settle()
            assertEquals("Imported", ShadowToast.getTextOfLatestToast())
            assertEquals(learned.first.lines().sorted(), kb.engine.learned()!!.first.lines().sorted())
            assertEquals(learned.second, kb.engine.learned()!!.second)
        }
        val app = kb.app
        val words = kb.engine.decoder!!.languageModel
        assertTrue("forgotten stays forgotten", words.isBlocked(words.find("pizza")))
        assertEquals("Ferrin", words.canonical("ferrin"))
        assertTrue(Prefs.compact(app))
        assertFalse(Prefs.autocorrect(app))
        assertFalse(Prefs.numberRow(app))
        assertEquals(3, Prefs.skinTone(app))
        assertTrue("the keyboard follows", kb.view.compact)
        assertFalse(kb.view.numberRow)
        assertEquals(listOf("🍕", "🎉"), emoji.items(app, 0).toList())
        assertEquals(listOf("brb", "omw"), Shortcuts.get(app).items.map { it.name })
        assertEquals(2, File(app.filesDir, "shortcuts.tsv").readLines().size)
        assertEquals(listOf("private note\n2"), clips.pinned.map { it.text })
        assertEquals("saved", learned.first.lines().sorted(), File(app.filesDir, "user_words.tsv").readText().lines().sorted())
        assertEquals(listOf("private note\n2"), ClipHistory.load(app.noBackupFilesDir).pinned.map { it.text })
        assertSame(
            "the keyboard's clipboard history is the one restored",
            clips,
            KeylineService::class.java.getDeclaredField("clipHistory").apply { isAccessible = true }.get(kb.service),
        )
    }
}
