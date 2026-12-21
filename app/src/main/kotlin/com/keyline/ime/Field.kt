package com.keyline.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** What a text field wants of the keyboard, from its input type and options. */
internal class Field(info: EditorInfo) {
    private val inputType = info.inputType
    private val kind = inputType and InputType.TYPE_MASK_CLASS
    private val variation = inputType and InputType.TYPE_MASK_VARIATION
    private val isText = kind == InputType.TYPE_CLASS_TEXT

    private val isEmail = isText && variation in setOf(
        InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
    )

    private val isAddress = isText && variation == InputType.TYPE_TEXT_VARIATION_URI

    /**
     * A password field, of letters or of numbers (a PIN): nothing typed is shown in
     * the bar or composed, and nothing is kept.
     */
    val isPassword = isText && variation in setOf(
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
    ) || kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD

    /** Passwords, web addresses and email: typed as is, punctuation without spaces, no emoji. */
    val exact = isPassword || isAddress || isEmail

    /**
     * The app asked for nothing to be remembered (an incognito tab, which sets
     * the no-personalized-learning flag), or it's a password: nothing from this
     * field is kept at all, not even in memory: no learning, no taps for
     * reopening words, no recent emoji or skin tone.
     */
    val incognito = isPassword || info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0

    /** Addresses aren't prose: learning them would only clutter the dictionary. */
    val learning = !exact && !incognito

    /**
     * Whether autocorrect suits it: prose, not addresses, passwords, filters or
     * fields asking for no suggestions (as Android's own keyboard decides).
     */
    val suitsAutocorrect = isText && !exact &&
        inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0 &&
        variation != InputType.TYPE_TEXT_VARIATION_FILTER &&
        // Web text boxes say whether they want it.
        (variation != InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT ||
            inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT != 0)

    /**
     * The number pad for numbers, phones and dates; the full keyboard for web
     * addresses, email and passwords, which want exact typing; the strip for the rest.
     */
    val base = when {
        kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE ||
            kind == InputType.TYPE_CLASS_DATETIME -> Base.NUMBER
        isText && exact -> Base.FULL
        else -> Base.STRIP
    }

    /** The full keyboard's key left of space. */
    val altKey = when {
        isAddress -> "/"
        isEmail -> "@"
        else -> ","
    }

    /** The number pad's top-right key. */
    val numberKey = if (kind == InputType.TYPE_CLASS_PHONE) "+" else "-"

    /** What enter does here: its action, or null for a plain enter key. */
    val enterAction: Int? = (info.imeOptions and EditorInfo.IME_MASK_ACTION).takeUnless {
        info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
            it == EditorInfo.IME_ACTION_NONE || it == EditorInfo.IME_ACTION_UNSPECIFIED
    }

    val enterLabel: String = when (enterAction) {
        EditorInfo.IME_ACTION_GO -> KeylineView.GO
        EditorInfo.IME_ACTION_SEARCH -> KeylineView.SEARCH
        EditorInfo.IME_ACTION_SEND -> KeylineView.SEND
        EditorInfo.IME_ACTION_NEXT -> KeylineView.NEXT
        EditorInfo.IME_ACTION_PREVIOUS -> KeylineView.PREVIOUS
        EditorInfo.IME_ACTION_DONE -> KeylineView.DONE
        else -> "⏎"
    }
}
