package tribixbite.cleverkeys

/**
 * Pure policy for Gboard 16.7's **auto-switch back to letters after apostrophe** behavior.
 *
 * When a user switches to the numbers/symbols layout (`123+` or `greekmath`) to type an apostrophe
 * inside a contraction (e.g. `don'`, `I'`, `l'`, `c'`), automatically switch back to the letters
 * layout so they can finish typing the word without an extra tap.
 *
 * Pure Kotlin (no `android.*`) so every rule is JVM-tested.
 */
object ApostropheAutoSwitchPolicy {
    // Mirrors android.text.InputType constants without depending on android.jar stubs in JVM tests.
    const val INPUT_TYPE_MASK_CLASS = 0x0000000F
    const val INPUT_TYPE_CLASS_NUMBER = 0x00000002
    const val INPUT_TYPE_CLASS_PHONE = 0x00000003
    const val INPUT_TYPE_CLASS_DATETIME = 0x00000004

    /** Straight ASCII or typographic right single quote/apostrophe as a single typed character. */
    fun isApostrophe(text: CharSequence?): Boolean =
        text != null && text.length == 1 && (text[0] == '\'' || text[0] == '’')

    /**
     * False for fields whose primary layout is numeric/phone/datetime (never switch out of them).
     * Mirrors `LayoutManager.refresh_special_layout`.
     */
    fun isLetterInputField(inputType: Int): Boolean =
        when (inputType and INPUT_TYPE_MASK_CLASS) {
            INPUT_TYPE_CLASS_NUMBER,
            INPUT_TYPE_CLASS_PHONE,
            INPUT_TYPE_CLASS_DATETIME -> false
            else -> true
        }

    /**
     * Whether committing [text] should immediately emit `SWITCH_TEXT`.
     *
     * Requires [textBeforeApostrophe] to end with a letter so contractions (`don'`, `I'`, `l'`)
     * switch straight back to letters, while opening quotes (`'hello'`), repeated quotes (`''`),
     * and blind editors (where `getTextBeforeCursor` returns `null`) stay on the current layer.
     */
    fun shouldSwitchToText(
        enabled: Boolean,
        isKeyRepeat: Boolean,
        text: CharSequence?,
        isInSpecialLayout: Boolean,
        isInlineFieldActive: Boolean,
        inputType: Int,
        textBeforeApostrophe: CharSequence?
    ): Boolean {
        if (!enabled || isKeyRepeat) return false
        if (!isInSpecialLayout || isInlineFieldActive) return false
        if (!isApostrophe(text)) return false
        if (!isLetterInputField(inputType)) return false
        return textBeforeApostrophe?.lastOrNull()?.isLetter() == true
    }
}
