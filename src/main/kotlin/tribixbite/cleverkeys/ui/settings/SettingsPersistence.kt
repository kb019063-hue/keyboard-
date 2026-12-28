package tribixbite.cleverkeys.ui.settings

import tribixbite.cleverkeys.EmojiGridDensity
import tribixbite.cleverkeys.FloatingConfig
import tribixbite.cleverkeys.SplitConfig
import tribixbite.cleverkeys.KeyboardHeightPrefs
import tribixbite.cleverkeys.OneHandedConfig
import tribixbite.cleverkeys.ToolbarConfig
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.launch
import tribixbite.cleverkeys.BuildConfig
import tribixbite.cleverkeys.Config
import tribixbite.cleverkeys.Defaults
import tribixbite.cleverkeys.Logs
import tribixbite.cleverkeys.PrivateCopyProcessTextActivity
import tribixbite.cleverkeys.R
import tribixbite.cleverkeys.SettingsActivity
import tribixbite.cleverkeys.SettingsRanges
import tribixbite.cleverkeys.autocorrect.AutocorrectTuning
import tribixbite.cleverkeys.ui.settings.sections.setPrivateCopyToolbarComponentEnabled
import tribixbite.cleverkeys.voice.VoiceTypingConfig
import tribixbite.cleverkeys.ui.settings.io.refreshAvailableSecondaryLanguages
import tribixbite.cleverkeys.ui.settings.io.recomputeCustomRulesStatus
import tribixbite.cleverkeys.ui.settings.io.refreshInstalledGifPacks
import tribixbite.cleverkeys.ui.settings.io.refreshBoundLayoutLanguages
import tribixbite.cleverkeys.ui.settings.io.refreshInstalledLanguagePacks

/**
 * Handles the body of [SettingsActivity.onSharedPreferenceChanged].
 * The override in [SettingsActivity] delegates here with identical parameters.
 */
internal fun SettingsActivity.handlePreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        // Handle preference changes for reactive updates
        when (key) {
            "continuous_swipe_enabled" -> { continuousSwipeEnabled = prefs.getSafeBoolean(key, Defaults.CONTINUOUS_SWIPE_ENABLED) }
            "swipe_typing_enabled" -> {
                swipeTypingEnabled = prefs.getBoolean(key, Defaults.SWIPE_TYPING_ENABLED)
            }
            // GH #147/#87: a backup import or reset changes this outside the switch; the Swipe
            // Typing master switch's disabled state reads it, so keep the state in step.
            "short_swipes_only" -> {
                shortSwipesOnly = prefs.getSafeBoolean(key, Defaults.SHORT_SWIPES_ONLY)
            }
            "swipe_engine_mode" -> {
                // L1: case-canonical at read, matching Config.refresh — an imported "CTC"
                // must select the same dropdown row/knob visibility as "ctc".
                swipeEngineMode = prefs.getSafeString(key, Defaults.SWIPE_ENGINE_MODE)
                    .lowercase(java.util.Locale.ROOT)
            }
            "keyboard_height" -> {
                keyboardHeight = prefs.getInt(key, Defaults.KEYBOARD_HEIGHT_PORTRAIT)
                refreshUnfoldedHeights()   // an unset inner height follows this one
            }
            KeyboardHeightPrefs.PORTRAIT_UNFOLDED, KeyboardHeightPrefs.LANDSCAPE_UNFOLDED -> {
                refreshUnfoldedHeights()
            }
            // GH #190: a backup import or reset must move the dropdown/slider too.
            "selection_delete_mode" -> { selectionDeleteMode = readSelectionDeleteMode() }
            "selection_delete_step_dp" -> { selectionDeleteStepDp = readSelectionDeleteStepDp() }
            "vibration_enabled" -> {
                vibrationEnabled = prefs.getBoolean(key, Defaults.HAPTIC_ENABLED)
            }
            "debug_enabled" -> {
                debugEnabled = prefs.getBoolean(key, Defaults.DEBUG_ENABLED)
                Logs.setDebugEnabled(debugEnabled)
            }
            "clipboard_history_enabled" -> {
                clipboardHistoryEnabled = prefs.getBoolean(key, Defaults.CLIPBOARD_HISTORY_ENABLED)
            }
            "gif_enabled" -> {
                gifEnabled = prefs.getBoolean(key, Defaults.GIF_ENABLED)
            }
            "autocapitalisation" -> {
                autoCapitalizationEnabled = prefs.getBoolean(key, Defaults.AUTOCAPITALISATION)
            }
            "autocapitalize_i_words" -> {
                capitalizeIWords = prefs.getBoolean(key, Defaults.AUTOCAPITALIZE_I_WORDS)
            }
            // Adaptive layout settings
            "keyboard_height_landscape" -> {
                keyboardHeightLandscape = prefs.getInt(key, Defaults.KEYBOARD_HEIGHT_LANDSCAPE)
                refreshUnfoldedHeights()
            }
            "margin_bottom_portrait" -> {
                marginBottomPortrait = prefs.getInt(key, Defaults.MARGIN_BOTTOM_PORTRAIT)
            }
            "margin_bottom_landscape" -> {
                marginBottomLandscape = prefs.getInt(key, Defaults.MARGIN_BOTTOM_LANDSCAPE)
            }
            "margin_left_portrait" -> {
                marginLeftPortrait = prefs.getInt(key, Defaults.MARGIN_LEFT_PORTRAIT)
            }
            "margin_left_landscape" -> {
                marginLeftLandscape = prefs.getInt(key, Defaults.MARGIN_LEFT_LANDSCAPE)
            }
            "margin_right_portrait" -> {
                marginRightPortrait = prefs.getInt(key, Defaults.MARGIN_RIGHT_PORTRAIT)
            }
            "margin_right_landscape" -> {
                marginRightLandscape = prefs.getInt(key, Defaults.MARGIN_RIGHT_LANDSCAPE)
            }
            // Gesture sensitivity settings
            "swipe_dist" -> {
                // R2: clamped like Config's read site (see loadCurrentSettings).
                swipeDistance = (prefs.getSafeString(key, Defaults.SWIPE_DIST).toIntOrNull() ?: Defaults.SWIPE_DIST_FALLBACK.toInt())
                    .coerceIn(SettingsRanges.SWIPE_DIST.start.toInt(), SettingsRanges.SWIPE_DIST.endInclusive.toInt())
            }
            "circle_sensitivity" -> {
                circleSensitivity = prefs.getSafeString(key, Defaults.CIRCLE_SENSITIVITY).toIntOrNull() ?: Defaults.CIRCLE_SENSITIVITY_FALLBACK
            }
            // Long press settings
            "longpress_timeout" -> {
                longPressTimeout = prefs.getInt(key, Defaults.LONGPRESS_TIMEOUT)
            }
            "longpress_interval" -> {
                longPressInterval = prefs.getInt(key, Defaults.LONGPRESS_INTERVAL)
            }
            "keyrepeat_enabled" -> {
                keyRepeatEnabled = prefs.getBoolean(key, Defaults.KEYREPEAT_ENABLED)
            }
            // Visual customization settings
            "label_brightness" -> {
                labelBrightness = prefs.getInt(key, Defaults.LABEL_BRIGHTNESS)
            }
            "keyboard_opacity" -> {
                keyboardOpacity = prefs.getInt(key, Defaults.KEYBOARD_OPACITY)
            }
            "key_opacity" -> {
                keyOpacity = prefs.getInt(key, Defaults.KEY_OPACITY)
            }
            "key_activated_opacity" -> {
                keyActivatedOpacity = prefs.getInt(key, Defaults.KEY_ACTIVATED_OPACITY)
            }
            // Spacing and sizing settings
            "character_size" -> {
                characterSize = storedPercent(key, Defaults.CHARACTER_SIZE)
            }
            "secondary_label_size_scale" -> {
                secondaryLabelSizeScale = storedPercent(key, Defaults.SECONDARY_LABEL_SIZE_SCALE)
            }
            "key_vertical_margin" -> {
                keyVerticalMargin = storedPercent(key, Defaults.KEY_VERTICAL_MARGIN)
            }
            "key_horizontal_margin" -> {
                keyHorizontalMargin = storedPercent(key, Defaults.KEY_HORIZONTAL_MARGIN)
            }
            // Border customization settings
            "border_config" -> {
                borderConfigEnabled = prefs.getBoolean(key, Defaults.BORDER_CONFIG)
            }
            "custom_border_radius" -> {
                customBorderRadius = prefs.getInt(key, Defaults.CUSTOM_BORDER_RADIUS)
            }
            "custom_border_line_width" -> {
                customBorderLineWidth = prefs.getInt(key, Defaults.CUSTOM_BORDER_LINE_WIDTH)
            }
            // Behavior settings
            "lock_double_tap" -> {
                doubleTapLockShift = prefs.getBoolean(key, Defaults.DOUBLE_TAP_LOCK_SHIFT)
            }
            "switch_input_immediate" -> {
                switchInputImmediate = prefs.getBoolean(key, Defaults.SWITCH_INPUT_IMMEDIATE)
            }
            "enter_always_newline" -> {
                enterAlwaysNewline = prefs.getSafeBoolean(key, Defaults.ENTER_ALWAYS_NEWLINE)
            }
            // Number row and numpad settings
            "number_row" -> {
                numberRowMode = prefs.getSafeString(key, Defaults.NUMBER_ROW)
            }
            "show_numpad" -> {
                showNumpadMode = prefs.getSafeString(key, Defaults.SHOW_NUMPAD)
            }
            "numpad_layout" -> {
                numpadLayout = prefs.getSafeString(key, Defaults.NUMPAD_LAYOUT)
            }
            // F-6: the Pin Entry switch is backed by number_entry_layout now —
            // pin_entry_enabled is DEPRECATED (its only reader was Config.migrate's
            // one-time seeding, so the old switch changed nothing post-install).
            "number_entry_layout" -> {
                pinEntryEnabled = prefs.getSafeString(key, Defaults.NUMBER_ENTRY_LAYOUT) == "pin"
            }
            // Phase 1: Exposed Config.kt settings listeners
            "word_prediction_enabled" -> {
                wordPredictionEnabled = prefs.getBoolean(key, Defaults.WORD_PREDICTION_ENABLED)
            }
            "suggestion_bar_opacity" -> {
                suggestionBarOpacity = Config.safeGetInt(prefs, key, Defaults.SUGGESTION_BAR_OPACITY)
            }
            "autocorrect_enabled" -> {
                autoCorrectEnabled = prefs.getBoolean(key, Defaults.AUTOCORRECT_ENABLED)
            }
            "custom_terminal_packages" -> {
                customTerminalPackages = prefs.getSafeString(key, Defaults.CUSTOM_TERMINAL_PACKAGES)
            }
            "vibrate_duration" -> {
                vibrationDuration = prefs.getInt(key, Defaults.VIBRATE_DURATION)
            }
            "vibrate_custom" -> {
                vibrateCustom = prefs.getSafeBoolean(key, Defaults.VIBRATE_CUSTOM)
            }
            "swipe_show_debug_scores" -> {
                swipeDebugEnabled = prefs.getBoolean(key, Defaults.SWIPE_SHOW_DEBUG_SCORES)
            }
            // Phase 5: Gesture settings listeners
            "slider_sensitivity" -> {
                // R2: clamped like Config's read site (see loadCurrentSettings).
                sliderSensitivity = (prefs.getSafeString(key, Defaults.SLIDER_SENSITIVITY).toIntOrNull() ?: Defaults.SLIDER_SENSITIVITY_FALLBACK.toInt())
                    .coerceIn(SettingsRanges.SLIDER_SENSITIVITY_PERCENT.first, SettingsRanges.SLIDER_SENSITIVITY_PERCENT.last)
            }
            "swipe_final_autocorrect_enabled" -> {
                swipeFinalAutocorrectEnabled = prefs.getBoolean(key, Defaults.SWIPE_FINAL_AUTOCORRECT_ENABLED)
            }
            "autocorrect_max_length_diff" -> {
                autocorrectMaxLengthDiff = Config.safeGetInt(prefs, key, Defaults.AUTOCORRECT_MAX_LENGTH_DIFF)
            }
            "autocorrect_prefix_length" -> {
                autocorrectPrefixLength = Config.safeGetInt(prefs, key, Defaults.AUTOCORRECT_PREFIX_LENGTH)
            }
            // Ranking & Tuning group: any of its keys (a slider, a backup import, the group's
            // reset) re-reads the whole snapshot through the predictor's own clamped reader.
            in AutocorrectTuning.Keys.ALL_KEYS -> {
                autocorrectTuning = AutocorrectTuning.fromPrefs(prefs)
            }
            // Keys the keyboard itself writes (toolbar buttons, language toggle keys, dragging the
            // floating keyboard) and the ones another screen writes. Without a branch the switch
            // here kept its old position, and the next tap on it wrote that old state back.
            "incognito_enabled" -> { incognitoEnabled = prefs.getSafeBoolean(key, Defaults.INCOGNITO_ENABLED) }
            "sound_enabled" -> { soundEnabled = prefs.getSafeBoolean(key, Defaults.SOUND_ENABLED) }
            FloatingConfig.PREF_ENABLED -> { floatingEnabled = prefs.getSafeBoolean(key, Defaults.FLOATING_ENABLED) }
            FloatingConfig.PREF_WIDTH_PERCENT -> {
                floatingWidthPercent = prefs.getSafeInt(key, Defaults.FLOATING_WIDTH_PERCENT).toFloat()
            }
            SplitConfig.PREF_ENABLED -> { splitEnabled = prefs.getSafeBoolean(key, Defaults.SPLIT_ENABLED) }
            OneHandedConfig.PREF_ENABLED -> {
                oneHandedEnabled = prefs.getSafeBoolean(key, Defaults.ONE_HANDED_ENABLED)
            }
            OneHandedConfig.PREF_SIDE -> { oneHandedSide = prefs.getSafeString(key, Defaults.ONE_HANDED_SIDE) }
            "pref_primary_language" -> { primaryLanguage = prefs.getSafeString(key, Defaults.PRIMARY_LANGUAGE) }
            "pref_secondary_language" -> { secondaryLanguage = prefs.getSafeString(key, Defaults.SECONDARY_LANGUAGE) }
            "pref_primary_language_alt" -> {
                primaryLanguageAlt = prefs.getSafeString(key, Defaults.PRIMARY_LANGUAGE_ALT)
            }
            "pref_secondary_language_alt" -> {
                secondaryLanguageAlt = prefs.getSafeString(key, Defaults.SECONDARY_LANGUAGE_ALT)
            }
            "swipe_trail_color" -> { swipeTrailColor = prefs.getSafeInt(key, Defaults.SWIPE_TRAIL_COLOR) }
            // ARC-051: no branches for swipe_fuzzy_match_mode, autocorrect_max_beam_candidates,
            // swipe_prediction_source, swipe_common_words_boost, swipe_top5000_boost or
            // swipe_rare_words_penalty. All six are in SettingsValidation.DEPRECATED_KEYS and
            // their SettingsActivity backing fields are gone; parsing them here only produced a
            // write no one read. ARC-085 removed swipe_correction_preset for the same reason
            // (its "Correction Style" dropdown never had a reader at all).
        }
}

private fun SettingsActivity.storedPercent(key: String, default: Float): Int =
    percentShown(prefs.getSafeFloat(key, default), default)

internal fun SettingsActivity.loadCurrentSettings() {
        // Swipe typing master switch
        continuousSwipeEnabled = prefs.getSafeBoolean("continuous_swipe_enabled", Defaults.CONTINUOUS_SWIPE_ENABLED)
        swipeTypingEnabled = prefs.getSafeBoolean("swipe_typing_enabled", Defaults.SWIPE_TYPING_ENABLED)
        swipeOnPasswordFields = prefs.getSafeBoolean("swipe_on_password_fields", Defaults.SWIPE_ON_PASSWORD_FIELDS)

        // Swipe engine settings (swipe_engine_mode case-canonicalized — L1, see
        // handlePreferenceChanged). The #9 "does this layout support swipe" state was
        // removed with the neural engine (2026-08-18): every layout swipes now.
        swipeEngineMode = prefs.getSafeString("swipe_engine_mode", Defaults.SWIPE_ENGINE_MODE)
            .lowercase(java.util.Locale.ROOT)
        swipeSmoothingWindow =
            Config.safeGetInt(prefs, "swipe_smoothing_window", Defaults.SWIPE_SMOOTHING_WINDOW)
                .coerceIn(SettingsRanges.SWIPE_SMOOTHING_WINDOW)
        fingerOcclusionOffset =
            Config.safeGetInt(prefs, "finger_occlusion_offset", Defaults.FINGER_OCCLUSION_OFFSET)
                .coerceIn(SettingsRanges.FINGER_OCCLUSION_OFFSET)
        swipeContextRescoring =
            prefs.getBoolean("swipe_context_rescoring", Defaults.SWIPE_CONTEXT_RESCORING)

        // Appearance settings
        keyboardHeight = prefs.getSafeInt("keyboard_height", Defaults.KEYBOARD_HEIGHT_PORTRAIT)
        keyboardHeightLandscape = prefs.getSafeInt("keyboard_height_landscape", Defaults.KEYBOARD_HEIGHT_LANDSCAPE)
        refreshUnfoldedHeights()
        scaleNumpadHeight = prefs.getSafeBoolean("scale_numpad_height", Defaults.SCALE_NUMPAD_HEIGHT)

        // Adaptive layout settings (percentages)
        marginBottomPortrait = prefs.getSafeInt("margin_bottom_portrait", Defaults.MARGIN_BOTTOM_PORTRAIT)
        marginBottomLandscape = prefs.getSafeInt("margin_bottom_landscape", Defaults.MARGIN_BOTTOM_LANDSCAPE)
        marginLeftPortrait = prefs.getSafeInt("margin_left_portrait", Defaults.MARGIN_LEFT_PORTRAIT)
        marginLeftLandscape = prefs.getSafeInt("margin_left_landscape", Defaults.MARGIN_LEFT_LANDSCAPE)
        marginRightPortrait = prefs.getSafeInt("margin_right_portrait", Defaults.MARGIN_RIGHT_PORTRAIT)
        marginRightLandscape = prefs.getSafeInt("margin_right_landscape", Defaults.MARGIN_RIGHT_LANDSCAPE)

        // Visual customization settings
        labelBrightness = prefs.getSafeInt("label_brightness", Defaults.LABEL_BRIGHTNESS)
        keyboardOpacity = prefs.getSafeInt("keyboard_opacity", Defaults.KEYBOARD_OPACITY)
        keyOpacity = prefs.getSafeInt("key_opacity", Defaults.KEY_OPACITY)
        keyActivatedOpacity = prefs.getSafeInt("key_activated_opacity", Defaults.KEY_ACTIVATED_OPACITY)

        // Spacing and sizing settings
        characterSize = storedPercent("character_size", Defaults.CHARACTER_SIZE)
        secondaryLabelSizeScale = storedPercent("secondary_label_size_scale", Defaults.SECONDARY_LABEL_SIZE_SCALE)
        keyVerticalMargin = storedPercent("key_vertical_margin", Defaults.KEY_VERTICAL_MARGIN)
        keyHorizontalMargin = storedPercent("key_horizontal_margin", Defaults.KEY_HORIZONTAL_MARGIN)

        // Border customization settings
        borderConfigEnabled = prefs.getSafeBoolean("border_config", Defaults.BORDER_CONFIG)
        customBorderRadius = prefs.getSafeInt("custom_border_radius", Defaults.CUSTOM_BORDER_RADIUS)
        customBorderLineWidth = prefs.getSafeInt("custom_border_line_width", Defaults.CUSTOM_BORDER_LINE_WIDTH)

        // Input behavior settings
        vibrationEnabled = prefs.getSafeBoolean("vibration_enabled", Defaults.HAPTIC_ENABLED)
        soundEnabled = prefs.getSafeBoolean("sound_enabled", Defaults.SOUND_ENABLED)
        soundVolume = prefs.getSafeInt("sound_volume", Defaults.SOUND_VOLUME)
            .coerceIn(SettingsRanges.SOUND_VOLUME_PERCENT).toFloat()
        clipboardHistoryEnabled = prefs.getSafeBoolean("clipboard_history_enabled", Defaults.CLIPBOARD_HISTORY_ENABLED)
        incognitoEnabled = prefs.getSafeBoolean("incognito_enabled", Defaults.INCOGNITO_ENABLED)
        floatingEnabled = prefs.getSafeBoolean(FloatingConfig.PREF_ENABLED, Defaults.FLOATING_ENABLED)
        floatingWidthPercent = prefs.getSafeInt(FloatingConfig.PREF_WIDTH_PERCENT, Defaults.FLOATING_WIDTH_PERCENT).toFloat()
        splitEnabled = prefs.getSafeBoolean(SplitConfig.PREF_ENABLED, Defaults.SPLIT_ENABLED)
        splitGapPercent = prefs.getSafeInt(SplitConfig.PREF_GAP_PERCENT, Defaults.SPLIT_GAP_PERCENT).toFloat()
        emojiGridColumns = prefs.getSafeInt(EmojiGridDensity.PREF_KEY, Defaults.EMOJI_GRID_COLUMNS)
            .coerceIn(SettingsRanges.EMOJI_GRID_COLUMNS)
        voiceTypingModeIndex = VoiceTypingConfig.indexOf(
            VoiceTypingConfig.modeOf(prefs.getSafeString(VoiceTypingConfig.PREF_MODE, Defaults.VOICE_TYPING_MODE))
        )
        voiceTypingSelfTest = prefs.getSafeBoolean(VoiceTypingConfig.PREF_SELF_TEST, Defaults.VOICE_TYPING_SELF_TEST)
        voiceTypingSpokenPunctuation = prefs.getSafeBoolean(
            VoiceTypingConfig.PREF_SPOKEN_PUNCTUATION,
            Defaults.VOICE_TYPING_SPOKEN_PUNCTUATION
        )
        printAllKeySymbols = prefs.getSafeBoolean("print_all_key_symbols", Defaults.PRINT_ALL_KEY_SYMBOLS)
        suggestionStripAlwaysVisible = prefs.getSafeBoolean("suggestion_strip_always_visible", Defaults.SUGGESTION_STRIP_ALWAYS_VISIBLE)
        clipboardHistoryLimit = prefs.getSafeString("clipboard_history_limit", Defaults.CLIPBOARD_HISTORY_LIMIT).toIntOrNull() ?: Defaults.CLIPBOARD_HISTORY_LIMIT_FALLBACK
        clipboardHistoryDuration = prefs.getSafeString("clipboard_history_duration", Defaults.CLIPBOARD_HISTORY_DURATION).toIntOrNull() ?: Defaults.CLIPBOARD_HISTORY_DURATION_FALLBACK
        clipboardPaneHeightPercent = Config.safeGetInt(prefs, "clipboard_pane_height_percent", Defaults.CLIPBOARD_PANE_HEIGHT_PERCENT)
            .coerceIn(SettingsRanges.CLIPBOARD_PANE_HEIGHT_PERCENT)
        clipboardMaxItemSizeKb = (prefs.getSafeString("clipboard_max_item_size_kb", Defaults.CLIPBOARD_MAX_ITEM_SIZE_KB).toIntOrNull() ?: Defaults.CLIPBOARD_MAX_ITEM_SIZE_KB_FALLBACK)
            .coerceIn(SettingsRanges.CLIPBOARD_MAX_ITEM_SIZE_KB.first, SettingsRanges.CLIPBOARD_MAX_ITEM_SIZE_KB.last)
        // F-10: BIDIRECTIONAL write-back of any out-of-range stored value. The old
        // `<` guard migrated only OVERSIZE legacy values (5000KB-era), so an
        // imported sub-64 value displayed as "64KB" here while the clipboard
        // service enforced the raw value indefinitely. Only fires when the key
        // actually holds a numeric value that disagrees with the clamp.
        val storedMaxItemSizeKb = prefs.getSafeString("clipboard_max_item_size_kb", "").toIntOrNull()
        if (storedMaxItemSizeKb != null && storedMaxItemSizeKb != clipboardMaxItemSizeKb) {
            saveSetting("clipboard_max_item_size_kb", clipboardMaxItemSizeKb)
        }
        clipboardLimitType = prefs.getSafeString("clipboard_limit_type", Defaults.CLIPBOARD_LIMIT_TYPE)
        clipboardSizeLimitMb = prefs.getSafeString("clipboard_size_limit_mb", Defaults.CLIPBOARD_SIZE_LIMIT_MB).toIntOrNull() ?: Defaults.CLIPBOARD_SIZE_LIMIT_MB_FALLBACK
        clipboardExcludePasswordManagers = prefs.getSafeBoolean("clipboard_exclude_password_managers", Defaults.CLIPBOARD_EXCLUDE_PASSWORD_MANAGERS)
        clipboardRespectSensitiveFlag = prefs.getSafeBoolean("clipboard_respect_sensitive_flag", Defaults.CLIPBOARD_RESPECT_SENSITIVE_FLAG)
        clipboardTextOnly = prefs.getSafeBoolean("clipboard_text_only", Defaults.CLIPBOARD_TEXT_ONLY)
        // F-8: media capture toggle + size cap (clamped through the shared range,
        // same value Config.refresh enforces at the read site).
        clipboardMediaEnabled = prefs.getSafeBoolean("clipboard_media_enabled", Defaults.CLIPBOARD_MEDIA_ENABLED)
        clipboardMaxMediaSizeMb = prefs.getSafeInt("clipboard_max_media_size_mb", Defaults.CLIPBOARD_MAX_MEDIA_SIZE_MB)
            .coerceIn(SettingsRanges.CLIPBOARD_MAX_MEDIA_SIZE_MB.first, SettingsRanges.CLIPBOARD_MAX_MEDIA_SIZE_MB.last)
        clipboardPinnedEnabled = prefs.getSafeBoolean("clipboard_pinned_enabled", Defaults.CLIPBOARD_PINNED_ENABLED)
        clipboardTodoEnabled = prefs.getSafeBoolean("clipboard_todo_enabled", Defaults.CLIPBOARD_TODO_ENABLED)
        clipboardSwipeDeleteEnabled = prefs.getSafeBoolean("clipboard_swipe_delete_enabled", Defaults.CLIPBOARD_SWIPE_DELETE_ENABLED)
        // #156: PROCESS_TEXT selection-toolbar entry point — opt-in, default false (design §6.6).
        clipboardPrivateCopyToolbarEnabled = prefs.getSafeBoolean(PrivateCopyProcessTextActivity.PREF_TOOLBAR_ENABLED, Defaults.CLIPBOARD_PRIVATE_COPY_TOOLBAR_ENABLED)
        // ARC-037: the PROCESS_TEXT confirmation toast — opt-OUT, default true.
        clipboardPrivateCopyToastEnabled = prefs.getSafeBoolean(PrivateCopyProcessTextActivity.PREF_TOAST_ENABLED, Defaults.CLIPBOARD_PRIVATE_COPY_TOAST_ENABLED)
        // Reconcile the OS component-enabled state with the persisted pref (e.g. after a restore or
        // reinstall the manifest default is disabled, but the pref may say the user opted in).
        setPrivateCopyToolbarComponentEnabled(clipboardPrivateCopyToolbarEnabled)

        // URL sanitization toggles (Chunk 4) — the same Defaults constants Config reads
        clipboardSanitizeLinksEnabled = prefs.getSafeBoolean("clipboard_sanitize_links_enabled", Defaults.CLIPBOARD_SANITIZE_LINKS_ENABLED)
        clipboardEmbedEnrichEnabled = prefs.getSafeBoolean("clipboard_embed_enrich_enabled", Defaults.CLIPBOARD_EMBED_ENRICH_ENABLED)
        clipboardCustomRulesEnabled = prefs.getSafeBoolean("clipboard_custom_rules_enabled", Defaults.CLIPBOARD_CUSTOM_RULES_ENABLED)
        clipboardSanitizeSystemClipboard = prefs.getSafeBoolean("clipboard_sanitize_system_clipboard", Defaults.CLIPBOARD_SANITIZE_SYSTEM_CLIPBOARD)
        clipboardCustomRulesUri = prefs.getString("clipboard_custom_rules_uri", null)
        // Status text reflects the on-disk copy of custom.substitutions.json (computed lazily).
        recomputeCustomRulesStatus()

        // GIF Panel
        gifEnabled = prefs.getSafeBoolean("gif_enabled", Defaults.GIF_ENABLED)
        gifThumbnailColumns = Config.safeGetInt(prefs, "gif_thumbnail_columns", Defaults.GIF_THUMBNAIL_COLUMNS)
            .coerceIn(SettingsRanges.GIF_THUMBNAIL_COLUMNS)
        refreshInstalledGifPacks()

        autoCapitalizationEnabled = prefs.getSafeBoolean("autocapitalisation", Defaults.AUTOCAPITALISATION)
        capitalizeIWords = prefs.getSafeBoolean("autocapitalize_i_words", Defaults.AUTOCAPITALIZE_I_WORDS)

        // Gesture sensitivity settings
        // R2: clamp to the same ranges Config uses, so a legacy/imported out-of-range value
        // cannot leave the slider showing a number the keyboard does not honour.
        swipeDistance = (prefs.getSafeString("swipe_dist", Defaults.SWIPE_DIST).toIntOrNull() ?: Defaults.SWIPE_DIST_FALLBACK.toInt())
            .coerceIn(SettingsRanges.SWIPE_DIST.start.toInt(), SettingsRanges.SWIPE_DIST.endInclusive.toInt())
        circleSensitivity = prefs.getSafeString("circle_sensitivity", Defaults.CIRCLE_SENSITIVITY).toIntOrNull() ?: Defaults.CIRCLE_SENSITIVITY_FALLBACK
        sliderSensitivity = (prefs.getSafeString("slider_sensitivity", Defaults.SLIDER_SENSITIVITY).toIntOrNull() ?: Defaults.SLIDER_SENSITIVITY_FALLBACK.toInt())
            .coerceIn(SettingsRanges.SLIDER_SENSITIVITY_PERCENT.first, SettingsRanges.SLIDER_SENSITIVITY_PERCENT.last)

        // Long press settings
        longPressTimeout = prefs.getSafeInt("longpress_timeout", Defaults.LONGPRESS_TIMEOUT)
        longPressInterval = prefs.getSafeInt("longpress_interval", Defaults.LONGPRESS_INTERVAL)
        keyRepeatEnabled = prefs.getSafeBoolean("keyrepeat_enabled", Defaults.KEYREPEAT_ENABLED)
        keyRepeatBackspaceOnly = prefs.getSafeBoolean("keyrepeat_backspace_only", Defaults.KEYREPEAT_BACKSPACE_ONLY)

        // Behavior settings
        doubleTapLockShift = prefs.getSafeBoolean("lock_double_tap", Defaults.DOUBLE_TAP_LOCK_SHIFT)
        switchInputImmediate = prefs.getSafeBoolean("switch_input_immediate", Defaults.SWITCH_INPUT_IMMEDIATE)
        enterAlwaysNewline = prefs.getSafeBoolean("enter_always_newline", Defaults.ENTER_ALWAYS_NEWLINE)
        smartPunctuationEnabled = prefs.getSafeBoolean("smart_punctuation", Defaults.SMART_PUNCTUATION)
        autoSwitchAfterApostrophe = prefs.getSafeBoolean("auto_switch_after_apostrophe", Defaults.AUTO_SWITCH_AFTER_APOSTROPHE)

        // Gesture tuning settings
        tapDurationThreshold = Config.safeGetInt(prefs, "tap_duration_threshold", Defaults.TAP_DURATION_THRESHOLD)
        doubleSpaceToPeriod = prefs.getSafeBoolean("double_space_to_period", Defaults.DOUBLE_SPACE_TO_PERIOD)
        doubleSpaceThreshold = Config.safeGetInt(prefs, "double_space_threshold", Defaults.DOUBLE_SPACE_THRESHOLD)
        swipeMinDistance = Config.safeGetFloat(prefs, "swipe_min_distance", Defaults.SWIPE_MIN_DISTANCE)
        swipeMinKeyDistance = Config.safeGetFloat(prefs, "swipe_min_key_distance", Defaults.SWIPE_MIN_KEY_DISTANCE)
        swipeMinDwellTime = Config.safeGetInt(prefs, "swipe_min_dwell_time", Defaults.SWIPE_MIN_DWELL_TIME)
        swipeNoiseThreshold = Config.safeGetFloat(prefs, "swipe_noise_threshold", Defaults.SWIPE_NOISE_THRESHOLD)
        swipeHighVelocityThreshold = Config.safeGetFloat(prefs, "swipe_high_velocity_threshold", Defaults.SWIPE_HIGH_VELOCITY_THRESHOLD)
        sliderSpeedSmoothing = Config.safeGetFloat(prefs, "slider_speed_smoothing", Defaults.SLIDER_SPEED_SMOOTHING)
            .let { if (it.isNaN()) Defaults.SLIDER_SPEED_SMOOTHING else it.coerceIn(SettingsRanges.SLIDER_SPEED_SMOOTHING) }
        sliderSpeedMax = Config.safeGetFloat(prefs, "slider_speed_max", Defaults.SLIDER_SPEED_MAX)
            .let { if (it.isNaN()) Defaults.SLIDER_SPEED_MAX else it.coerceIn(SettingsRanges.SLIDER_SPEED_MAX) }

        // Number row and numpad settings
        numberRowMode = prefs.getSafeString("number_row", Defaults.NUMBER_ROW)
        showNumpadMode = prefs.getSafeString("show_numpad", Defaults.SHOW_NUMPAD)
        numpadLayout = prefs.getSafeString("numpad_layout", Defaults.NUMPAD_LAYOUT)
        // F-6: derive from the key the runtime reads (see handlePreferenceChanged).
        pinEntryEnabled = prefs.getSafeString("number_entry_layout", Defaults.NUMBER_ENTRY_LAYOUT) == "pin"

        // Advanced settings
        debugEnabled = prefs.getSafeBoolean("debug_enabled", Defaults.DEBUG_ENABLED)

        // Phase 1: Load exposed Config.kt settings
        wordPredictionEnabled = prefs.getSafeBoolean("word_prediction_enabled", Defaults.WORD_PREDICTION_ENABLED)
        autoSpaceAfterSuggestion = prefs.getSafeBoolean("auto_space_after_suggestion", Defaults.AUTO_SPACE_AFTER_SUGGESTION)
        autoSpaceBeforeSuggestion = prefs.getSafeBoolean("auto_space_before_suggestion", Defaults.AUTO_SPACE_BEFORE_SUGGESTION)
        showExactTypedWord = prefs.getSafeBoolean("show_exact_typed_word", Defaults.SHOW_EXACT_TYPED_WORD)
        backspaceUndoSwipe = prefs.getSafeBoolean("backspace_undo_swipe", Defaults.BACKSPACE_UNDO_SWIPE)
        backspaceUndoAutocorrect = prefs.getSafeBoolean("backspace_undo_autocorrect", Defaults.BACKSPACE_UNDO_AUTOCORRECT)
        suggestionBarOpacity = Config.safeGetInt(prefs, "suggestion_bar_opacity", Defaults.SUGGESTION_BAR_OPACITY)
        autoCorrectEnabled = prefs.getSafeBoolean("autocorrect_enabled", Defaults.AUTOCORRECT_ENABLED)
        incognitoEnabled = prefs.getSafeBoolean("incognito_enabled", Defaults.INCOGNITO_ENABLED)
        floatingEnabled = prefs.getSafeBoolean(FloatingConfig.PREF_ENABLED, Defaults.FLOATING_ENABLED)
        floatingWidthPercent = prefs.getSafeInt(FloatingConfig.PREF_WIDTH_PERCENT, Defaults.FLOATING_WIDTH_PERCENT).toFloat()
        splitEnabled = prefs.getSafeBoolean(SplitConfig.PREF_ENABLED, Defaults.SPLIT_ENABLED)
        splitGapPercent = prefs.getSafeInt(SplitConfig.PREF_GAP_PERCENT, Defaults.SPLIT_GAP_PERCENT).toFloat()
        emojiGridColumns = prefs.getSafeInt(EmojiGridDensity.PREF_KEY, Defaults.EMOJI_GRID_COLUMNS)
            .coerceIn(SettingsRanges.EMOJI_GRID_COLUMNS)
        voiceTypingModeIndex = VoiceTypingConfig.indexOf(
            VoiceTypingConfig.modeOf(prefs.getSafeString(VoiceTypingConfig.PREF_MODE, Defaults.VOICE_TYPING_MODE))
        )
        voiceTypingSelfTest = prefs.getSafeBoolean(VoiceTypingConfig.PREF_SELF_TEST, Defaults.VOICE_TYPING_SELF_TEST)
        voiceTypingSpokenPunctuation = prefs.getSafeBoolean(
            VoiceTypingConfig.PREF_SPOKEN_PUNCTUATION,
            Defaults.VOICE_TYPING_SPOKEN_PUNCTUATION
        )
        printAllKeySymbols = prefs.getSafeBoolean("print_all_key_symbols", Defaults.PRINT_ALL_KEY_SYMBOLS)
        suggestionStripAlwaysVisible = prefs.getSafeBoolean("suggestion_strip_always_visible", Defaults.SUGGESTION_STRIP_ALWAYS_VISIBLE)
        customTerminalPackages = prefs.getSafeString("custom_terminal_packages", Defaults.CUSTOM_TERMINAL_PACKAGES)
        imeDefaultPromptEnabled = prefs.getSafeBoolean("ime_default_prompt_enabled", Defaults.IME_DEFAULT_PROMPT_ENABLED)
        vibrationDuration = prefs.getSafeInt("vibrate_duration", Defaults.VIBRATE_DURATION)
        vibrateCustom = prefs.getSafeBoolean("vibrate_custom", Defaults.VIBRATE_CUSTOM)
        soundEnabled = prefs.getSafeBoolean("sound_enabled", Defaults.SOUND_ENABLED)
        soundVolume = prefs.getSafeInt("sound_volume", Defaults.SOUND_VOLUME)
            .coerceIn(SettingsRanges.SOUND_VOLUME_PERCENT).toFloat()
        // Per-event haptic feedback
        hapticKeyPress = prefs.getSafeBoolean("haptic_key_press", Defaults.HAPTIC_KEY_PRESS)
        hapticPredictionTap = prefs.getSafeBoolean("haptic_prediction_tap", Defaults.HAPTIC_PREDICTION_TAP)
        hapticTrackpointActivate = prefs.getSafeBoolean("haptic_trackpoint_activate", Defaults.HAPTIC_TRACKPOINT_ACTIVATE)
        hapticLongPress = prefs.getSafeBoolean("haptic_long_press", Defaults.HAPTIC_LONG_PRESS)
        hapticSwipeComplete = prefs.getSafeBoolean("haptic_swipe_complete", Defaults.HAPTIC_SWIPE_COMPLETE)
        swipeDebugEnabled = prefs.getSafeBoolean("swipe_show_debug_scores", Defaults.SWIPE_SHOW_DEBUG_SCORES)

        // Swipe Corrections settings
        swipeFinalAutocorrectEnabled = prefs.getSafeBoolean("swipe_final_autocorrect_enabled", Defaults.SWIPE_FINAL_AUTOCORRECT_ENABLED)
        autocorrectMaxLengthDiff = Config.safeGetInt(prefs, "autocorrect_max_length_diff", Defaults.AUTOCORRECT_MAX_LENGTH_DIFF)
        autocorrectPrefixLength = Config.safeGetInt(prefs, "autocorrect_prefix_length", Defaults.AUTOCORRECT_PREFIX_LENGTH)
        autocorrectTuning = AutocorrectTuning.fromPrefs(prefs)
        // ARC-051 (six keys) + ARC-085 (swipe_correction_preset): the DEPRECATED_KEYS that used
        // to be read here are not loaded at all — see the note on the removed SettingsActivity
        // fields.

        // Toolbar (HeliBoard gap analysis phase 1). parse() drops any name the command registry no
        // longer knows, so a command removed by a future upstream merge cannot leave a dead button.
        toolbarEnabled = prefs.getSafeBoolean(ToolbarConfig.PREF_ENABLED, Defaults.TOOLBAR_ENABLED)
        toolbarKeys = ToolbarConfig.parse(prefs.getSafeString(ToolbarConfig.PREF_KEYS, Defaults.TOOLBAR_KEYS))

        // One-handed mode (HeliBoard gap analysis phase 2). The scale is clamped here as well as in
        // Config.refresh, so the slider can never be handed a value outside its own range.
        oneHandedEnabled = prefs.getSafeBoolean(OneHandedConfig.PREF_ENABLED, Defaults.ONE_HANDED_ENABLED)
        oneHandedSide = prefs.getSafeString(OneHandedConfig.PREF_SIDE, Defaults.ONE_HANDED_SIDE)
        oneHandedScale = OneHandedConfig.clampScale(
            prefs.getSafeInt(OneHandedConfig.PREF_SCALE, Defaults.ONE_HANDED_SCALE)
        )

        // Swipe trail appearance settings
        swipeTrailEnabled = prefs.getSafeBoolean("swipe_trail_enabled", Defaults.SWIPE_TRAIL_ENABLED)
        swipeTrailEffect = prefs.getSafeString("swipe_trail_effect", Defaults.SWIPE_TRAIL_EFFECT)
        swipeTrailColor = prefs.getSafeInt("swipe_trail_color", Defaults.SWIPE_TRAIL_COLOR)
        swipeTrailWidth = prefs.getSafeFloat("swipe_trail_width", Defaults.SWIPE_TRAIL_WIDTH)
        swipeTrailGlowRadius = prefs.getSafeFloat("swipe_trail_glow_radius", Defaults.SWIPE_TRAIL_GLOW_RADIUS)

        // Word Prediction Advanced settings
        contextAwarePredictionsEnabled = prefs.getSafeBoolean("context_aware_predictions_enabled", Defaults.CONTEXT_AWARE_PREDICTIONS_ENABLED)
        personalizedLearningEnabled = prefs.getSafeBoolean("personalized_learning_enabled", Defaults.PERSONALIZED_LEARNING_ENABLED)
        nextWordPredictionEnabled = prefs.getSafeBoolean("next_word_prediction_enabled", Defaults.NEXT_WORD_PREDICTION_ENABLED)
        contextSource = prefs.getSafeString("context_source", Defaults.CONTEXT_SOURCE)
        personalizationWeight = Config.safeGetFloat(prefs, "personalization_weight", Defaults.PERSONALIZATION_WEIGHT)
        personalizationMaxWords = Config.safeGetInt(prefs, "personalization_max_words", Defaults.PERSONALIZATION_MAX_WORDS)
        learningAggression = prefs.getSafeString("learning_aggression", Defaults.LEARNING_AGGRESSION)
        predictionContextBoost = Config.safeGetFloat(prefs, "prediction_context_boost", Defaults.PREDICTION_CONTEXT_BOOST)
        predictionFrequencyScale = Config.safeGetFloat(prefs, "prediction_frequency_scale", Defaults.PREDICTION_FREQUENCY_SCALE)

        // Auto-correction advanced settings
        autocorrectMinWordLength = Config.safeGetInt(prefs, "autocorrect_min_word_length", Defaults.AUTOCORRECT_MIN_WORD_LENGTH)
        autocorrectCharMatchThreshold = Config.safeGetFloat(prefs, "autocorrect_char_match_threshold", Defaults.AUTOCORRECT_CHAR_MATCH_THRESHOLD)
        autocorrectMinFrequency = Config.safeGetInt(prefs, "autocorrect_confidence_min_frequency", Defaults.AUTOCORRECT_MIN_FREQUENCY)

        // Multi-language settings
        multiLangEnabled = prefs.getSafeBoolean("pref_enable_multilang", Defaults.ENABLE_MULTILANG)
        primaryLanguage = prefs.getSafeString("pref_primary_language", Defaults.PRIMARY_LANGUAGE)
        secondaryLanguage = prefs.getSafeString("pref_secondary_language", Defaults.SECONDARY_LANGUAGE)
        autoDetectLanguage = prefs.getSafeBoolean("pref_auto_detect_language", Defaults.AUTO_DETECT_LANGUAGE)
        languageDetectionSensitivity = Config.safeGetFloat(prefs, "pref_language_detection_sensitivity", Defaults.LANGUAGE_DETECTION_SENSITIVITY)
        secondaryPredictionWeight = Config.safeGetFloat(prefs, "pref_secondary_prediction_weight", Defaults.SECONDARY_PREDICTION_WEIGHT)
        primaryLanguageAlt = prefs.getSafeString("pref_primary_language_alt", Defaults.PRIMARY_LANGUAGE_ALT)
        secondaryLanguageAlt = prefs.getSafeString("pref_secondary_language_alt", Defaults.SECONDARY_LANGUAGE_ALT)

        // Detect available V2 dictionaries for secondary language options. Lists assets and
        // installed pack directories, so it refreshes off the main thread (round 21).
        refreshAvailableSecondaryLanguages()

        // Load installed language packs
        refreshInstalledLanguagePacks()
        refreshBoundLayoutLanguages()

        // Privacy settings - collection OFF by default (CleverKeys is fully offline);
        // the MASTER on-device learning gate defaults ON (it is the opt-OUT)
        onDeviceLearningEnabled = prefs.getSafeBoolean("on_device_learning_enabled", Defaults.ON_DEVICE_LEARNING_ENABLED)
        privacyCollectSwipe = prefs.getSafeBoolean("privacy_collect_swipe", Defaults.PRIVACY_COLLECT_SWIPE)
        privacyCollectPerformance = prefs.getSafeBoolean("privacy_collect_performance", Defaults.PRIVACY_COLLECT_PERFORMANCE)

        // Short gesture settings
        shortGesturesEnabled = prefs.getSafeBoolean("short_gestures_enabled", Defaults.SHORT_GESTURES_ENABLED)
        shortGestureMinDistance = Config.safeGetInt(prefs, "short_gesture_min_distance", Defaults.SHORT_GESTURE_MIN_DISTANCE)
        shortGestureMaxDistance = Config.safeGetInt(prefs, "short_gesture_max_distance", Defaults.SHORT_GESTURE_MAX_DISTANCE)
        shortSwipesOnly = prefs.getSafeBoolean("short_swipes_only", Defaults.SHORT_SWIPES_ONLY)

        // Subkey popover settings
        subkeyPopoverEnabled = prefs.getSafeBoolean("subkey_popover_enabled", Defaults.SUBKEY_POPOVER_ENABLED)
        subkeyPopoverNeutralWidth = Config.safeGetInt(prefs, "subkey_popover_neutral_width", Defaults.SUBKEY_POPOVER_NEUTRAL_WIDTH)
        subkeyPopoverNeutralHeight = Config.safeGetInt(prefs, "subkey_popover_neutral_height", Defaults.SUBKEY_POPOVER_NEUTRAL_HEIGHT)

        // Selection-delete mode settings. Clamped through the shared ranges so the slider
        // state can never hold a value its own `valueRange` does not contain (Compose draws
        // such a thumb outside the track, and the write-back would persist it again).
        selectionDeleteVerticalThreshold = Config.safeGetInt(prefs, "selection_delete_vertical_threshold", Defaults.SELECTION_DELETE_VERTICAL_THRESHOLD)
            .coerceIn(SettingsRanges.SELECTION_DELETE_VERTICAL_THRESHOLD)
        selectionDeleteVerticalSpeed = Config.safeGetFloat(prefs, "selection_delete_vertical_speed", Defaults.SELECTION_DELETE_VERTICAL_SPEED)
            .let { if (it.isNaN()) Defaults.SELECTION_DELETE_VERTICAL_SPEED else it.coerceIn(SettingsRanges.SELECTION_DELETE_VERTICAL_SPEED) }
        selectionDeleteMode = readSelectionDeleteMode()
        selectionDeleteStepDp = readSelectionDeleteStepDp()

        // Swipe debug advanced settings
        swipeDebugDetailedLogging = prefs.getSafeBoolean("swipe_debug_detailed_logging", Defaults.SWIPE_DEBUG_DETAILED_LOGGING)
        suggestionProvenanceMarkers = prefs.getSafeBoolean("suggestion_provenance_markers", Defaults.SUGGESTION_PROVENANCE_MARKERS)
}

/**
 * GH #190: the stored backspace-swipe mode, canonicalised exactly as `Config.refresh` reads
 * it — anything other than "follow" is the speed-by-distance default.
 */
private fun SettingsActivity.readSelectionDeleteMode(): String =
    if (prefs.getSafeString("selection_delete_mode", Defaults.SELECTION_DELETE_MODE)
            .lowercase(java.util.Locale.ROOT) == Defaults.SELECTION_DELETE_MODE_FOLLOW
    ) Defaults.SELECTION_DELETE_MODE_FOLLOW else Defaults.SELECTION_DELETE_MODE_SPEED

/** GH #190: the stored follow-finger step, clamped like `Config.refresh` clamps it. */
private fun SettingsActivity.readSelectionDeleteStepDp(): Int =
    Config.safeGetInt(prefs, "selection_delete_step_dp", Defaults.SELECTION_DELETE_STEP_DP)
        .coerceIn(SettingsRanges.SELECTION_DELETE_STEP_DP)

internal fun SettingsActivity.saveSetting(key: String, value: Any) {
        val _self = this  // capture extension receiver for use inside non-inline lambdas
        lifecycleScope.launch {
            try {
                val editor = prefs.edit()
                when (value) {
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Float -> editor.putFloat(key, value)
                    is String -> editor.putString(key, value)
                    is Long -> editor.putLong(key, value)
                }
                editor.apply()

                // Update configuration object
                _self.updateConfigFromSettings()

                // Broadcast language changes so other activities can refresh
                if (key in listOf("pref_primary_language", "pref_secondary_language", "pref_enable_multilang")) {
                    LocalBroadcastManager.getInstance(_self)
                        .sendBroadcast(Intent("tribixbite.cleverkeys.LANGUAGE_CHANGED"))
                }

                // The key only: a value can name an app (the custom terminal list) or a file.
                if (BuildConfig.ENABLE_VERBOSE_LOGGING) android.util.Log.d(SettingsActivity.TAG, "Setting saved: $key")

            } catch (e: Exception) {
                android.util.Log.e(SettingsActivity.TAG, "Error saving setting: $key", e)
                Toast.makeText(_self,
                    _self.getString(R.string.settings_toast_error_saving, e.message ?: ""),
                    Toast.LENGTH_SHORT).show()
            }
        }
}

/** Re-reads the effective inner-screen heights (following the outer value while unset). */
internal fun SettingsActivity.refreshUnfoldedHeights() {
    keyboardHeightUnfolded = KeyboardHeightPrefs.percent(prefs, landscape = false, unfolded = true)
    keyboardHeightLandscapeUnfolded = KeyboardHeightPrefs.percent(prefs, landscape = true, unfolded = true)
}

internal fun SettingsActivity.updateConfigFromSettings() {
        // Update global config from current settings
        // Note: Config.theme uses R.style.* resource IDs, converted from theme name
        // vibrate_custom is intentionally NOT set here — it is only set to true when the
        // user explicitly drags the duration slider. Mapping vibrationEnabled → vibrate_custom
        // was the root cause of #154 (it forced every user into the slow createOneShot path).
        // keyboardHeightPercent is deliberately NOT set here — it is orientation-resolved
        // (keyboard_height / keyboard_height_landscape / *_unfolded) and Config.refresh(),
        // fired by the ConfigurationManager SharedPreferences listener during the same
        // apply(), is the only writer that knows which of the four keys applies right now.
        // Mapping the portrait slider state into it made every saveSetting() call stomp the
        // landscape height with the portrait value — root cause of #161 (portrait slider
        // controlled both orientations, landscape slider appeared dead). Same bug shape as
        // the #154 vibrate_custom stomp documented above; pinned by
        // KeyboardHeightOrientationDriftTest.
        config.apply {
            swipe_engine_mode = swipeEngineMode
            swipe_context_rescoring = swipeContextRescoring
            // Swipe corrections settings (these update the Config object)
            swipe_final_autocorrect_enabled = swipeFinalAutocorrectEnabled
            autocorrect_max_length_diff = autocorrectMaxLengthDiff
            autocorrect_prefix_length = autocorrectPrefixLength
            autocorrect_tuning = autocorrectTuning
            // swipe_fuzzy_match_mode, autocorrect_max_beam_candidates and the three word-scoring
            // multipliers were pushed here too. Their Config fields are gone: every consumer
            // died with OptimizedVocabulary, so the fields were being written on every settings
            // change and read by nothing.
        }
}
