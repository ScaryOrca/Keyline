package com.keyline.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypedWordTest {
    private fun capitals(word: String) = word.map { it.isUpperCase() }

    private fun caseOf(word: String, locked: Boolean = false) = caseOf(capitals(word), locked)

    @Test
    fun caseOfTheWholeWord() {
        assertEquals(Shift.OFF, caseOf(""))
        assertEquals(Shift.OFF, caseOf("hello"))
        assertEquals(Shift.ONCE, caseOf("Hello"))
        assertEquals(Shift.LOCK, caseOf("HELLO"))
        assertEquals(Shift.ONCE, caseOf("H"))
        assertEquals(Shift.LOCK, caseOf("H", locked = true))
        assertEquals(Shift.ONCE, caseOf("McD"))
        assertEquals(Shift.OFF, caseOf("iP"))
    }

    @Test
    fun innerCapitals() {
        for (word in listOf("McD", "iP", "HEllo", "heLLO")) assertTrue(word, hasInnerCapitals(capitals(word)))
        for (word in listOf("", "h", "H", "hello", "Hello", "HELLO")) assertFalse(word, hasInnerCapitals(capitals(word)))
    }

    @Test
    fun capitalsGoOnTheirOwnLetters() {
        assertEquals("McDonald", withCapitals("mcdonald", capitals("McDonald")))
        assertEquals("hello", withCapitals("hello", emptyList()))
    }

    @Test
    fun apostrophesGoBackWhereTheyWere() {
        for (word in listOf("don't", "y'all", "dogs'", "fo'c's'le", "rock'n'roll", "a''b", "hello")) {
            assertEquals(word, withApostrophes(word.replace("'", ""), apostrophesOf(word)))
        }
    }

    @Test
    fun possessivesAreLearnedWithoutTheirEnding() {
        val known = setOf("it's", "McDonald's")
        fun learned(word: String) = withoutPossessive(word, known::contains)
        assertEquals("dog", learned("dog's"))
        assertEquals("dogs", learned("dogs'"))
        assertEquals("NASA", learned("NASA'S"))
        for (word in listOf("it's", "McDonald's", "dogs", "don't", "y'all", "s", "bus")) assertEquals(word, learned(word))
    }

    @Test
    fun shiftCyclesTheCaseOfSelectedText() {
        assertEquals("Hello There", nextCase("hello there"))
        assertEquals("HELLO THERE", nextCase("Hello There"))
        assertEquals("hello there", nextCase("HELLO THERE"))
        assertEquals("This Is Fine", nextCase("This is fine"))
        assertEquals("Don't Stop (Well-Known)", nextCase("don't stop (well-known)"))
        assertEquals("Iphone", nextCase("iPhone"))
        for (same in listOf("42", " ", "!?")) assertEquals(same, nextCase(same))
    }

    @Test
    fun caseIsApplied() {
        assertEquals("Hello", applyCase("hello", Shift.ONCE))
        assertEquals("HELLO", applyCase("hello", Shift.LOCK))
        assertEquals("hello", applyCase("hello", Shift.OFF))
        assertEquals("iPhone", applyCase("iPhone", Shift.ONCE))
    }

    @Test
    fun previousWordStopsAtPunctuation() {
        assertEquals("the", previousWordIn("see the "))
        assertEquals("don't", previousWordIn("I don't"))
        for (text in listOf("", " ", "done. ", "one, ")) assertEquals(text, null, previousWordIn(text))
    }

    @Test
    fun previewsAreShortAndHidePasswords() {
        assertEquals("one two", preview(" one\n  two ", sensitive = false))
        assertEquals("••••••", preview("secret", sensitive = true))
        assertEquals("a".repeat(40) + "…", preview("a".repeat(41), sensitive = false))
    }
}
