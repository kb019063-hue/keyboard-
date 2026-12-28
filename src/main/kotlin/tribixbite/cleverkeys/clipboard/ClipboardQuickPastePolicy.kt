package tribixbite.cleverkeys

/**
 * Pure policy for the Gboard-style clipboard quick-paste chip shown in the idle suggestion strip
 * (with an explicit `×` dismiss button).
 *
 * Kept Android-free so every privacy, freshness, dismiss, consume, and preview rule is JVM-tested.
 */
object ClipboardQuickPastePolicy {
    /** How long a newly copied clip stays eligible to be offered in the suggestion strip. */
    const val MAX_AGE_MS = 2 * 60 * 1000L

    /** Maximum length of the single-line chip preview (full text is still pasted on tap). */
    const val MAX_PREVIEW_CHARS = 36

    data class Clip(
        val id: Long,
        val text: String,
        val timestampMs: Long,
        val isPrivate: Boolean = false
    )

    /**
     * Whether [clip] may be shown as a quick-paste chip right now.
     *
     * Privacy gates:
     * - [historyEffective] folds `clipboard_history_enabled && !incognito_enabled`
     * - [isPasswordField] blocks password/PIN fields
     * - [Clip.isPrivate] blocks `#156` private-copy entries
     * - `IS_SENSITIVE` and password-manager exclusions are already enforced upstream in
     *   [ClipboardHistoryService]
     */
    fun shouldOffer(
        clip: Clip?,
        nowMs: Long,
        historyEffective: Boolean,
        isPasswordField: Boolean,
        dismissedId: Long? = null,
        consumedId: Long? = null,
        hasSuggestions: Boolean = false,
        isShowingMessage: Boolean = false,
        hasInlineAutofill: Boolean = false
    ): Boolean {
        if (clip == null) return false
        if (!historyEffective || isPasswordField) return false
        if (clip.isPrivate || clip.text.isBlank()) return false
        if (hasSuggestions || isShowingMessage || hasInlineAutofill) return false
        if (clip.id == dismissedId || clip.id == consumedId) return false
        val ageMs = nowMs - clip.timestampMs
        return ageMs >= 0L && ageMs <= MAX_AGE_MS
    }

    /**
     * Format [text] as a single-line preview suitable for a compact suggestion-strip pill.
     * Collapses all whitespace runs (including newlines/tabs) to a single space and truncates
     * beyond [maxChars] with an ellipsis while preserving the original text for pasting.
     */
    fun formatPreview(text: String, maxChars: Int = MAX_PREVIEW_CHARS): String {
        val collapsed = buildString(text.length) {
            var pendingSpace = false
            for (ch in text) {
                if (ch.isWhitespace()) {
                    if (isNotEmpty()) pendingSpace = true
                } else {
                    if (pendingSpace) {
                        append(' ')
                        pendingSpace = false
                    }
                    append(ch)
                }
            }
        }
        if (collapsed.length <= maxChars) return collapsed
        val limit = (maxChars - 1).coerceAtLeast(1)
        return collapsed.substring(0, limit).trimEnd() + "…"
    }

    /**
     * In-memory tracker for the most recent eligible text clip and whether the user has
     * dismissed (`×`) or already pasted (consumed) it. Never persisted to disk.
     */
    class QuickPasteState {
        private var nextId = 1L
        private var latestClip: Clip? = null
        private var dismissedId: Long? = null
        private var consumedId: Long? = null

        @Synchronized
        fun record(text: String, timestampMs: Long, isPrivate: Boolean = false): Clip? {
            if (isPrivate || text.isBlank()) return null
            val clip = Clip(id = nextId++, text = text, timestampMs = timestampMs, isPrivate = false)
            latestClip = clip
            return clip
        }

        @Synchronized
        fun currentEligible(nowMs: Long, maxAgeMs: Long = MAX_AGE_MS): Clip? {
            val clip = latestClip ?: return null
            if (clip.id == dismissedId || clip.id == consumedId) return null
            // Callers (e.g. user-configured history TTL) may tighten the cap, never loosen it.
            val effectiveMaxAgeMs = minOf(MAX_AGE_MS, maxAgeMs).coerceAtLeast(0L)
            val ageMs = nowMs - clip.timestampMs
            if (effectiveMaxAgeMs == 0L || ageMs < 0L || ageMs > effectiveMaxAgeMs) {
                latestClip = null
                return null
            }
            return clip
        }

        @Synchronized
        fun dismiss(id: Long) {
            dismissedId = id
        }

        @Synchronized
        fun consume(id: Long) {
            consumedId = id
        }

        /**
         * Drop [latestClip] when it matches [text] (ignoring surrounding whitespace, matching
         * [ClipboardDatabase.addClipboardEntry]'s trimmed storage). Returns true when a clip was
         * cleared so callers can notify listeners to remove a visible chip immediately.
         */
        @Synchronized
        fun clearIfMatches(text: String): Boolean {
            val clip = latestClip ?: return false
            if (clip.text.trim() != text.trim()) return false
            latestClip = null
            return true
        }

        @Synchronized
        fun clear() {
            latestClip = null
            dismissedId = null
            consumedId = null
        }
    }
}
