package tribixbite.cleverkeys

/**
 * What the enable switch on a word row actually means, per tab (audit 2026-12-17).
 *
 * On the **Active** and **Disabled** tabs the switch is what it looks like: a reversible flag
 * stored in the per-language disabled-words set (`DisabledDictionarySource.setWordEnabled`), which
 * `WordPredictor` reads before offering a word.
 *
 * On the **User** tab it was not. Android's user dictionary has no "disabled" state, and
 * `WordPredictor.isWordDisabled` deliberately lets words the user added override the disabled set
 * (Issue #72: adding a word must beat any stale suppression of it). So
 * `UserDictionarySource.toggleWord(word, enabled = false)` was implemented as a **delete** from
 * `UserDictionary.Words` — permanent, unconfirmed, and not reachable again from the switch: the row
 * disappears, and switching it back cannot restore what it removed. Every other delete in
 * Dictionary Manager asks first (`dict_delete_word_title` / `dict_delete_word_message`); the one
 * behind a switch did not.
 *
 * This table makes that meaning explicit, so the fragment can route the "off" position of the User
 * tab through the same confirmation the delete button uses. Pure and exhaustively tested
 * (`WordTogglePolicyTest`), because a wrong branch here deletes a user's word.
 */
enum class WordSwitchAction {
    /** Reversible: write the flag and stay on the tab. */
    TOGGLE,

    /** Irreversible: ask for confirmation, then delete the word from the user dictionary. */
    DELETE_AFTER_CONFIRMATION,

    /** Nothing to write: the switch is being put back on, and there is nothing to restore. */
    NOTHING,
}

object WordTogglePolicy {

    /**
     * The action for flipping the switch on a row of the [isUserTab] tab to [turningOn].
     *
     * - any other tab: a plain toggle, whatever the direction;
     * - User tab, off: the only way to stop the word is to delete it, so it needs a confirmation;
     * - User tab, on: `UserDictionarySource` has no enable flag to set, so nothing happens (and
     *   nothing is deleted either).
     */
    fun actionFor(isUserTab: Boolean, turningOn: Boolean): WordSwitchAction = when {
        !isUserTab -> WordSwitchAction.TOGGLE
        turningOn -> WordSwitchAction.NOTHING
        else -> WordSwitchAction.DELETE_AFTER_CONFIRMATION
    }
}
