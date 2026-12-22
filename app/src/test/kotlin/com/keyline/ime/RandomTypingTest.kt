package com.keyline.ime

import android.text.InputType
import android.text.Selection
import android.view.inputmethod.BaseInputConnection
import com.keyline.engine.Layout
import com.keyline.ime.RunningKeyboard.Companion.INCOGNITO
import com.keyline.ime.RunningKeyboard.Companion.PASSWORD
import com.keyline.ime.RunningKeyboard.Companion.PIN
import com.keyline.ime.RunningKeyboard.Companion.SENTENCES
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Thousands of random actions (taps on keys and the strip, backspace, the
 * bar, shift, marks, emoji, enter, paste, copies, cursor moves, waits) in
 * fields of every kind, from a fixed seed. Nothing may crash, the field's
 * cursor and the bar must stay sound, and nothing typed in a password, PIN
 * or incognito field may be learned: no word, count, pair of words, capital
 * or tap.
 */
@RunWith(RobolectricTestRunner::class)
class RandomTypingTest {
    private val sentences = listOf(
        "see the dog and cat", "its github in london", "dont go to the cafe", "pokemon is john's",
        "i cant wuoldn't", "omw addr2 @@ w/o", "hello wrold keuboard", "pizza love of the", "McDonald nestle resume",
    )
    private val pins = listOf("1234", "0 9 8", "2580 1", "55")

    /** Kinds of field, as an input type and options; a private one learns nothing. */
    private class Kind(val type: Int, val options: Int = 0, val private: Boolean = false)

    private val kinds = listOf(
        Kind(SENTENCES), Kind(SENTENCES), Kind(SENTENCES), Kind(TEXT),
        Kind(TEXT or InputType.TYPE_TEXT_VARIATION_URI), Kind(TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS),
        Kind(PASSWORD, private = true), Kind(PIN, private = true),
        Kind(SENTENCES, INCOGNITO, private = true), Kind(TEXT or InputType.TYPE_TEXT_VARIATION_URI, INCOGNITO, private = true),
    )
    private val marks = listOf(".", ",", "?", "'", "-", "é", "@", "(", "ñ", "1")

    @Test
    fun randomTypingKeepsEverythingSound() {
        val kb = RunningKeyboard()
        val service = kb.service
        val lastShiftTap = KeylineView::class.java.getDeclaredField("lastShiftTap").apply { isAccessible = true }
        val shortcuts = Shortcuts.get(kb.app)
        for ((name, text) in listOf("omw" to "on my way", "@@" to "me@x.org", "addr2" to "1 Main St\nTown", "w/o" to "without")) {
            shortcuts.put(Shortcuts.Item(name, text))
        }
        val random = Random(5)
        for (round in 0 until ROUNDS) {
            if (round % 50 == 0) {
                kb.forgetLearning()
                Prefs.setAutocorrect(kb.app, round % 100 == 0)
            }
            var full = random.nextBoolean()
            val kind = kinds[random.nextInt(kinds.size)]
            val pin = kind.type == PIN
            // A PIN is typed on the number pad the keyboard opens for it.
            val field = if (pin) kb.open(kind.type) else kb.field(kind.type, full, options = kind.options)
            val script = if (pin) pins[random.nextInt(pins.size)] else sentences[random.nextInt(sentences.size)]
            val learnedBefore = kb.engine.learned()
            var at = 0
            for (step in 0 until 45) {
                val r = random.nextInt(100)
                val what: String
                when {
                    r < 62 -> {
                        val c = script[at++ % script.length]
                        what = "'$c'"
                        when {
                            c == ' ' -> service.onSpace()
                            c.lowercaseChar() in 'a'..'z' -> {
                                if (c.isUpperCase()) service.onShift()
                                val letter = c.lowercaseChar()
                                when {
                                    full -> service.onKeyLetter(letter)
                                    random.nextInt(12) == 0 -> service.onExactLetter(letter)
                                    else -> service.onLetterTap(Layout.ENGLISH.x(letter - 'a') + (random.nextGaussian() * 0.35).toFloat())
                                }
                            }
                            else -> service.onText(c.toString())
                        }
                    }
                    r < 70 -> { what = "backspace"; service.onBackspace() }
                    r < 74 -> { what = "delete word"; service.onDeleteWord() }
                    r < 82 -> { val n = random.nextInt(5); what = "pick $n"; service.onSuggestion(n) }
                    r < 84 -> { val n = random.nextInt(3); what = "hold $n"; service.onSuggestionLongPress(n) }
                    r < 86 -> {
                        what = "shift"
                        lastShiftTap.setLong(kb.view, if (random.nextBoolean()) 0L else -100_000L)
                        service.onShift()
                    }
                    r < 89 -> { val m = marks[random.nextInt(marks.size)]; what = "text $m"; service.onText(m) }
                    r < 90 -> { what = "emoji"; service.onEmoji("🍕") }
                    r < 91 -> { what = "enter"; service.onEnter() }
                    r < 92 -> { what = "paste"; service.onPaste("pasted text") }
                    r < 93 -> { what = "copy"; kb.copy("copy $step") }
                    r < 96 -> {
                        what = "move"
                        kb.idle(1000)
                        if (random.nextBoolean()) {
                            field.finishComposingText()
                            Selection.setSelection(field.text, random.nextInt(field.text.length + 1))
                        }
                        kb.synced(field)
                    }
                    r < 97 -> { what = "cursor"; service.onCursor(-1); service.onCursorDone() }
                    r < 98 && !pin -> { what = "base"; full = !full; kb.view.setBase(if (full) Base.FULL else Base.STRIP) }
                    r < 99 -> { what = "wait"; kb.idle(900) }
                    else -> { what = "sync"; kb.synced(field) }
                }
                assertSound(kb, field, "round $round step $step ($what)")
            }
            if (kind.private) {
                // Leaving the field, as the next round does, must not learn anything either.
                kb.open()
                assertEquals("learned in a private field, round $round", learnedBefore, kb.engine.learned())
            }
        }
    }

    private fun assertSound(kb: RunningKeyboard, field: RunningKeyboard.Field, where: String) {
        val text = field.text
        val cursor = Selection.getSelectionStart(text)
        assertTrue("$where: cursor $cursor in '$text'", cursor in 0..text.length)
        val from = BaseInputConnection.getComposingSpanStart(text)
        val to = BaseInputConnection.getComposingSpanEnd(text)
        if (from >= 0) assertTrue("$where: composing $from..$to in '$text'", from <= to && to <= text.length)
        val boxed = kb.boxed()
        assertTrue("$where: boxed $boxed of ${kb.bar()}", boxed in -1 until kb.bar().size)
    }

    private companion object {
        /** Rounds of 45 actions, each in a new field. */
        const val ROUNDS = 70
    }
}
