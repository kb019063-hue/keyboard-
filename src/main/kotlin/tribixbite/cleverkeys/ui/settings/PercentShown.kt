package tribixbite.cleverkeys.ui.settings

import kotlin.math.roundToInt

/**
 * A scale stored as a fraction, as the whole percent its slider shows. Rounded: 1.05f * 100 is
 * 104.99999, so cutting the decimals off showed a slider set to 105 as 104.
 */
internal fun percentShown(scale: Float, default: Float): Int =
    ((if (scale.isNaN()) default else scale) * 100).roundToInt()
