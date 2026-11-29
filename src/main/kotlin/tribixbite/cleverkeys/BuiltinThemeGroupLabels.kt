package tribixbite.cleverkeys

import androidx.annotation.StringRes

/**
 * The heading above one band of the theme lists (see [BuiltinThemeGroups]).
 *
 * Separate from [BuiltinThemeGroups] on purpose: that file is pure Kotlin so the JVM tests can
 * check the banding rule against the real theme list, and this one needs `R`. Both the Theme
 * Manager and the per-layout picker read the labels from here, so the two lists cannot end up
 * with different names for the same band.
 */
@StringRes
internal fun builtinThemeGroupLabel(group: BuiltinThemeGroup): Int = when (group) {
    BuiltinThemeGroup.GBOARD -> R.string.theme_group_gboard
    BuiltinThemeGroup.SYSTEM -> R.string.theme_group_system
    BuiltinThemeGroup.DARK -> R.string.theme_group_dark
    BuiltinThemeGroup.LIGHT -> R.string.theme_group_light
}
