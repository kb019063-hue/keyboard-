package tribixbite.cleverkeys.customization

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.widget.Toast
import tribixbite.cleverkeys.R
import tribixbite.cleverkeys.shortSwipeActionDescription

/**
 * Save, remove and restore one (key, direction) slot. The single implementation behind both
 * places a slot is edited, so they cannot drift apart:
 * - `ShortSwipeCustomizationActivity` (Settings → Customize Per-Key Actions);
 * - `SubkeyAssignActivity` (the subkey popover's assign/edit screen).
 */
object ShortSwipeAssignment {

    /** Store the palette's [selection] for [keyCode]/[direction] and confirm it with a toast. */
    suspend fun apply(
        context: Context,
        manager: ShortSwipeCustomizationManager,
        keyCode: String,
        direction: SwipeDirection,
        selection: MappingSelection,
    ): ShortSwipeCustomizationManager.SaveOutcome {
        val mapping = ShortSwipeMapping(
            keyCode = keyCode,
            direction = direction,
            displayText = selection.displayLabel,  // User-customized label
            actionType = selection.actionType,
            actionValue = selection.actionValue,   // Actual action/command
            useKeyFont = selection.useKeyFont      // Use icon font if applicable
        )
        val outcome = withContext(Dispatchers.IO) { manager.saveMapping(mapping) }
        val actionDesc = shortSwipeActionDescription(context, selection.actionType, selection.actionValue)
        toastSaveOutcome(
            context,
            outcome,
            context.getString(
                R.string.short_swipe_toast_mapped,
                context.getString(direction.displayNameRes),
                selection.displayLabel,
                actionDesc
            )
        )
        return outcome
    }

    /**
     * Blank the slot. When the layout has a subkey there ([hasDefault]) a `removed` mapping
     * hides it (the only way to remove a default); otherwise the custom mapping is deleted.
     */
    suspend fun remove(
        context: Context,
        manager: ShortSwipeCustomizationManager,
        keyCode: String,
        direction: SwipeDirection,
        hasDefault: Boolean,
    ): ShortSwipeCustomizationManager.SaveOutcome {
        val outcome = withContext(Dispatchers.IO) {
            if (hasDefault) manager.saveMapping(ShortSwipeMapping.removal(keyCode, direction))
            else manager.deleteMapping(keyCode, direction)
        }
        toastSaveOutcome(
            context,
            outcome,
            context.getString(R.string.subkey_toast_removed, context.getString(direction.displayNameRes), keyCode.uppercase())
        )
        return outcome
    }

    /** Drop the custom mapping so the layout's own subkey shows again. */
    suspend fun restoreDefault(
        context: Context,
        manager: ShortSwipeCustomizationManager,
        keyCode: String,
        direction: SwipeDirection,
    ): ShortSwipeCustomizationManager.SaveOutcome {
        val outcome = withContext(Dispatchers.IO) { manager.deleteMapping(keyCode, direction) }
        toastSaveOutcome(
            context,
            outcome,
            context.getString(R.string.subkey_toast_restored, context.getString(direction.displayNameRes), keyCode.uppercase())
        )
        return outcome
    }
}

/**
 * The toast for an [outcome]: [successText] when the change was made, otherwise what went wrong.
 */
fun toastSaveOutcome(context: Context, outcome: ShortSwipeCustomizationManager.SaveOutcome, successText: String) {
    val message = when (ShortSwipeCustomizationManager.toastTextFor(outcome)) {
        ShortSwipeCustomizationManager.ToastText.SUCCESS -> successText
        ShortSwipeCustomizationManager.ToastText.FAILED -> context.getString(R.string.short_swipe_save_failed)
        ShortSwipeCustomizationManager.ToastText.NOTHING_TO_REMOVE ->
            context.getString(R.string.subkey_toast_nothing_to_remove)
        // No other text may stand in for the change having been made.
        else -> context.getString(R.string.short_swipe_save_failed)
    }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
