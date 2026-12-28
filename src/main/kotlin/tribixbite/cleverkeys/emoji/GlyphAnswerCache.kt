package tribixbite.cleverkeys

/**
 * Process-wide memo of glyph-support answers, keyed by the typeface that answered and valid for
 * exactly one EmojiCompat state (2026-12-17 audit).
 *
 * `EmojiGridView.isRenderable` probes every emoji it is about to show — `TextPaint.hasGlyph` per
 * code point for a text emoticon, one shaping pass for a sequence, plus `EmojiCompat.getEmojiMatch`
 * — and it memoised the answers in a per-**view** map. A grid is built on every pane open and thrown
 * away on close, so the whole shown group (~200 cells for a category, and a broad search can match
 * a thousand) was probed again on the main thread every single time the user opened the emoji pane.
 * The cost is the reason a per-view cache exists at all; it just did not survive the view.
 *
 * The answers themselves are not view state:
 *
 *  - they depend on the **typeface** the grid renders with. That is why they could not simply be
 *    global: a theme change gives the cells a different paint, and a cached "drawable" from the old
 *    font would hide or show the wrong cells. Here the typeface is the key (held weakly, so the
 *    cache cannot keep a discarded font alive);
 *  - they depend on **EmojiCompat's load state**. While its downloadable font is loading,
 *    `supports()` answers false for everything and the grid deliberately does not cache; when the
 *    font lands, answers change from false to true. Every entry is therefore stamped with the state
 *    it was computed under, and a state the cache has not seen before voids all of them. That is the
 *    whole invalidation story — no caller has to remember to clear it.
 *
 * Bounded on both axes: a typeface bucket stops growing at [maxEntriesPerKey] (the per-view map
 * still serves within an open pane, so a miss is cheap), and more than [maxKeys] live typefaces
 * (a theme change per pane open) resets the cache rather than accumulating fonts.
 *
 * Pure — no Android types — so the rules are unit-tested ([GlyphAnswerCacheTest]).
 */
class GlyphAnswerCache<K : Any>(
    private val maxEntriesPerKey: Int = 2048,
    private val maxKeys: Int = 4,
) {

    /** Weak so a discarded theme's paint/typeface does not outlive the grid that used it. */
    private val byKey = java.util.WeakHashMap<K, MutableMap<String, Boolean>>()

    /** The EmojiCompat state the entries belong to. [UNKNOWN] means nothing is cached yet. */
    private var state: Int = UNKNOWN

    /**
     * The memoised answer for [text], or null when there is none valid for [emojiCompatState].
     *
     * A miss is always safe: the caller probes and stores.
     */
    @Synchronized
    fun get(key: K, text: String, emojiCompatState: Int): Boolean? {
        // A state the cache was not filled under means every entry in it is stale — the font that
        // produced them is not the font answering now.
        if (emojiCompatState != state) return null
        return byKey[key]?.get(text)
    }

    /** Record [answer], voiding everything cached under a different EmojiCompat state first. */
    @Synchronized
    fun put(key: K, text: String, emojiCompatState: Int, answer: Boolean) {
        if (emojiCompatState != state) {
            byKey.clear()
            state = emojiCompatState
        }
        val bucket = byKey[key] ?: run {
            // A different theme's grid: start over rather than hold every font the user tried.
            if (byKey.size >= maxKeys) byKey.clear()
            mutableMapOf<String, Boolean>().also { byKey[key] = it }
        }
        // Full bucket: stop growing. Within an open pane the per-view map answers anyway.
        if (bucket.size >= maxEntriesPerKey && !bucket.containsKey(text)) return
        bucket[text] = answer
    }

    /** How many answers are memoised for [key] — for tests and diagnostics. */
    @Synchronized
    fun sizeFor(key: K): Int = byKey[key]?.size ?: 0

    /** Drop everything (the grid does this when EmojiCompat settles for the live view). */
    @Synchronized
    fun clear() {
        byKey.clear()
        state = UNKNOWN
    }

    companion object {
        /** No EmojiCompat state has been seen yet, so nothing is cached. */
        const val UNKNOWN = Int.MIN_VALUE
    }
}
