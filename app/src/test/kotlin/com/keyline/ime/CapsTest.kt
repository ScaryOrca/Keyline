package com.keyline.ime

import android.text.InputType
import com.keyline.ime.RunningKeyboard.Companion.SENTENCES
import com.keyline.ime.RunningKeyboard.Companion.TEXT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Words the dictionary capitalizes (GitHub, iPhone, London), as typed in lowercase. */
@RunWith(RobolectricTestRunner::class)
class CapsTest {
    private lateinit var kb: RunningKeyboard

    @Before
    fun start() {
        kb = RunningKeyboard()
    }

    private val service get() = kb.service

    @Test
    fun namesTakeTheirCapitals() {
        val field = kb.field(TEXT)
        for (word in listOf("github", "london", "brave", "iphone", "i", "chatgpt", "slack", "gihub", "mcdonalds", "ups", "word")) {
            kb.keys(word)
            service.onSpace()
        }
        assertEquals("GitHub London brave iPhone I ChatGPT slack GitHub McDonald's ups word ", field.toString())
    }

    @Test
    fun backspaceTakesTheCapitalsBack() {
        val field = kb.field(TEXT)
        kb.keys("github")
        service.onSpace()
        service.onBackspace()
        assertEquals("github", field.toString())
        assertEquals(listOf("github", "GitHub"), kb.bar().take(2))
        service.onSpace()
        assertEquals("kept as typed", "github ", field.toString())
    }

    @Test
    fun tappingTheTypedWordKeepsIt() {
        val field = kb.field(TEXT)
        kb.keys("google")
        service.onSuggestion(0)
        assertEquals("google ", field.toString())
    }

    @Test
    fun sentenceStarts() {
        var field = kb.field(SENTENCES)
        kb.keys("london")
        service.onSpace()
        assertEquals("London ", field.toString())
        assertNotEquals("London", kb.bar()[0])

        field = kb.field(SENTENCES)
        kb.keys("iphone")
        service.onSpace()
        assertEquals("iPhone ", field.toString())

        field = kb.field(SENTENCES)
        kb.keys("brave")
        service.onSpace()
        assertEquals("Brave ", field.toString())
    }

    @Test
    fun notWithAutocorrectOff() {
        Prefs.setAutocorrect(kb.app, false)
        val field = kb.field(TEXT)
        kb.keys("github")
        service.onSpace()
        assertEquals("github ", field.toString())
    }

    @Test
    fun notInAddresses() {
        var field = kb.field(TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        kb.keys("github")
        assertEquals("github", field.toString())
        service.onText(".")
        assertEquals("github.", field.toString())

        field = kb.field(TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        kb.keys("google")
        service.onText(".")
        assertEquals("google.", field.toString())
    }
}
