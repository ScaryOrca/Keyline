package com.keyline.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldTest {
    private fun field(type: Int) = Field(EditorInfo().apply { inputType = type })

    @Test
    fun numberPasswordsAreKeptOutOfEverything() {
        // A PIN: its variation has the same value as a web address's.
        val pin = field(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        assertTrue(pin.isPassword && pin.incognito && pin.exact)
        assertFalse(pin.learning)
        assertEquals(Base.NUMBER, pin.base)
    }

    @Test
    fun textPasswordsAndAddressesAreAsBefore() {
        val password = field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertTrue(password.isPassword && password.incognito && password.exact)
        assertEquals(Base.FULL, password.base)

        val address = field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        assertFalse(address.isPassword || address.incognito)
        assertTrue(address.exact)
        assertEquals("/", address.altKey)
        assertEquals(Base.FULL, address.base)
    }

    @Test
    fun plainNumbersArentPasswords() {
        val number = field(InputType.TYPE_CLASS_NUMBER)
        assertFalse(number.isPassword || number.incognito)
        assertEquals(Base.NUMBER, number.base)
    }
}
