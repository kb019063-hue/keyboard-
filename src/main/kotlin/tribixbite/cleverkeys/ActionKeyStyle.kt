package tribixbite.cleverkeys

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo

/**
 * Pure styling rules for the Enter / IME action key (Gboard-style pill/circle).
 *
 * Centralizes four invariants that previously drifted apart between `LayoutModifier`,
 * `Theme` and `Keyboard2View`:
 *
 * 1. **Role parity:** `LayoutModifier` swaps `KEYCODE_ENTER` for `Event.ACTION` whenever an
 *    editor requests Search / Send / Done / Go / Next / Prev. Treating `Event.ACTION` as the
 *    same enter role keeps the Gboard blue pill/circle and white glyph across all fields
 *    instead of dropping back to a flat grey rectangle on action fields.
 * 2. **Icon mapping:** Standard IME actions render crisp vector icons instead of words like
 *    "Search" that cannot fit inside a compact 1u circular key. Custom app labels (e.g.
 *    "Tweet", "Save") keep their text and shrink to fit via [maxMainLabelWidth].
 * 3. **Pressed contrast:** Themes that paint a distinct enter fill (e.g. Gboard blue) darken
 *    it slightly while pressed instead of flashing translucent white/grey.
 * 4. **Text containment:** Main key labels never spill outside the drawn key frame.
 */
object ActionKeyStyle {

    /** Vector icon identity for standard IME actions. */
    enum class ActionIcon { SEARCH, SEND, DONE, GO, NEXT, PREV }

    /**
     * True when [kv] should receive the enter/action pill role and label colour: plain Enter,
     * numpad Enter, or a swapped IME action (`Event.ACTION`).
     */
    @JvmStatic
    fun isEnterOrAction(kv: KeyValue?): Boolean =
        kv != null && isEnterOrAction(
            kind = kv.getKind(),
            keyevent = if (kv.getKind() == KeyValue.Kind.Keyevent) kv.getKeyevent() else 0,
            event = if (kv.getKind() == KeyValue.Kind.Event) kv.getEvent() else null,
        )

    @JvmStatic
    fun isEnterOrAction(
        kind: KeyValue.Kind?,
        keyevent: Int,
        event: KeyValue.Event?,
    ): Boolean = when (kind) {
        KeyValue.Kind.Keyevent ->
            keyevent == KeyEvent.KEYCODE_ENTER || keyevent == KeyEvent.KEYCODE_NUMPAD_ENTER
        KeyValue.Kind.Event ->
            event == KeyValue.Event.ACTION
        else -> false
    }

    /**
     * Choose the vector icon for a standard IME action label matched against localized
     * `R.string.key_action_*` strings, or `null` when the label should be drawn as text
     * (e.g. a custom app `actionLabel` such as "Tweet" or "Continue").
     */
    @JvmStatic
    fun actionIconForLabel(
        keyLabel: String,
        standardLabels: Map<ActionIcon, String>,
    ): ActionIcon? = standardLabels.entries.firstOrNull { it.value == keyLabel }?.key

    /**
     * Choose the vector icon for a standard IME action, or `null` when the label should be
     * drawn as text (e.g. a custom app `actionLabel` such as "Tweet" or "Continue").
     */
    @JvmStatic
    fun actionIconFor(
        actionId: Int,
        keyLabel: String,
        expectedStandardLabel: String?,
    ): ActionIcon? {
        if (expectedStandardLabel == null || keyLabel != expectedStandardLabel) return null
        return when (actionId) {
            EditorInfo.IME_ACTION_SEARCH -> ActionIcon.SEARCH
            EditorInfo.IME_ACTION_SEND -> ActionIcon.SEND
            EditorInfo.IME_ACTION_DONE -> ActionIcon.DONE
            EditorInfo.IME_ACTION_GO -> ActionIcon.GO
            EditorInfo.IME_ACTION_NEXT -> ActionIcon.NEXT
            EditorInfo.IME_ACTION_PREVIOUS -> ActionIcon.PREV
            else -> null
        }
    }

    /**
     * Darken a coloured enter fill slightly for the pressed state while preserving its alpha.
     */
    @JvmStatic
    fun pressedEnterColor(restColor: Int, factor: Float = 0.80f): Int {
        val f = factor.coerceIn(0f, 1f)
        val a = (restColor ushr 24) and 0xFF
        val r = (((restColor ushr 16) and 0xFF) * f).toInt().coerceIn(0, 255)
        val g = (((restColor ushr 8) and 0xFF) * f).toInt().coerceIn(0, 255)
        val b = ((restColor and 0xFF) * f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Maximum drawable width for a main key label inside a drawn key cell [keyW] wide and
     * [keyH] tall with [gap] between adjacent tiles. Pill/circular enter frames reserve
     * slightly more horizontal padding so words sit cleanly inside the curved caps.
     */
    @JvmStatic
    fun maxMainLabelWidth(keyW: Float, keyH: Float, gap: Float, isPill: Boolean): Float {
        val innerW = (keyW - gap).coerceAtLeast(0f)
        val inset = if (isPill) maxOf(innerW * 0.14f, keyH * 0.10f) else innerW * 0.08f
        return (innerW - 2f * inset).coerceAtLeast(0f)
    }
}
