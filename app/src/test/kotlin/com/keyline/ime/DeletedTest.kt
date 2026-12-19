package com.keyline.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletedTest {
    private fun delete(before: String) = Deleted.from<Unit>(before, withoutLastWord(before))

    @Test
    fun `a word goes with the space after it`() {
        assertEquals("see the ", withoutLastWord("see the dog "))
        assertEquals("see ", withoutLastWord("see dog's,"))
        assertEquals("line\n", withoutLastWord("line\nnext  "))
        assertEquals("", withoutLastWord("dog"))
        assertEquals("", withoutLastWord("  "))
        assertEquals("dog ", delete("see the dog ").text)
    }

    @Test
    fun `words deleted in a row come back together`() {
        val both = delete("see the dog ").after(delete("see the "))
        assertEquals("the dog ", both.text)
        assertTrue(both.isAt("see "))
        assertFalse(both.isAt("see the "))
    }

    @Test
    fun `only where they were`() {
        val all = delete("dog ")
        assertTrue(all.isAt(""))
        assertFalse(all.isAt("hello "))
        val far = delete("a ".repeat(Deleted.REACH / 2))
        assertTrue(far.isAt("b " + "a ".repeat(Deleted.REACH / 2 - 1)))
        assertFalse(far.isAt("b "))
    }
}
