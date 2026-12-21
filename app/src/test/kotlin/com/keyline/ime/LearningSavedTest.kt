package com.keyline.ime

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Words learned, and taken back, as saved for the next time the keyboard starts. */
@RunWith(RobolectricTestRunner::class)
class LearningSavedTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val file get() = File(kb.app.filesDir, "user_words.tsv")

    /** Lets the background save finish. */
    private fun settle() {
        repeat(20) {
            Thread.sleep(25)
            kb.idle()
        }
    }

    @Test
    fun aWordLearnedIsKnownAfterARestart() {
        kb.field()
        kb.keys("zorblaxian zorblaxian zorblaxian ")
        kb.service.onFinishInputView(true)
        settle()
        kb = RunningKeyboard()
        assertTrue(kb.engine.decoder!!.languageModel.knows("zorblaxian"))
    }

    @Test
    fun aWordTakenBackRightAfterAnAutomaticSaveStaysTakenBack() {
        kb.field()
        // A save, then exactly ten words, the tenth new: it sets off the next save.
        kb.keys("hello ")
        kb.engine.save()
        settle()
        kb.keys("the cat sat on a warm mat and then ")
        kb.keys("zorblaxian ")
        settle()
        assertTrue("the tenth word saved it", "zorblaxian" in file.readText())

        kb.service.onBackspace() // reopens the word, taking back what was learned
        assertFalse(kb.engine.decoder!!.languageModel.knows("zorblaxian"))
        kb.service.onFinishInputView(true)
        settle()
        assertFalse("closing saves the take-back", "zorblaxian" in file.readText())

        kb = RunningKeyboard()
        assertFalse(kb.engine.decoder!!.languageModel.knows("zorblaxian"))
    }
}
