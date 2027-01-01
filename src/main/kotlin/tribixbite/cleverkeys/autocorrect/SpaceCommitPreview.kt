package tribixbite.cleverkeys.autocorrect

import tribixbite.cleverkeys.ProvenanceNote
import tribixbite.cleverkeys.Suggestion
import tribixbite.cleverkeys.SuggestionMeta
import tribixbite.cleverkeys.SuggestionOrigin

/**
 * What pressing SPACE will commit for the tap-typed word being composed (Pixel report
 * 2026-10-11: typing `Helo` highlighted `Hello` in the bar, and space committed `Help`).
 *
 * The suggestion bar used to highlight its first entry — whatever the prediction ranker put
 * there — while space ran a different ranker (`WordPredictor.autoCorrect`). On 2,780 real
 * misspellings the two disagreed 2,053 times (`docs/eval/2026-10-11-dropped-double-autocorrect.md`
 * §2.5). Maintainer decision: the highlighted entry IS what space commits. So both the bar and
 * the space path ask [SpaceCommitResolver.resolve] — one function, one set of guards — and the
 * bar arranges itself around the answer with [BarHighlightPlanner.plan].
 */
data class SpaceCommit(val kind: Kind, val commit: String) {
    enum class Kind {
        /** Space commits the typed word unchanged. */
        KEEP,

        /** Issue #72: an I-word ("i", "im") is re-cased to "I"/"I'm" — checked before autocorrect. */
        CAPITALIZE_I,

        /** Autocorrect replaces the typed word with [commit]. */
        AUTOCORRECT,
    }

    /** True when space will write something other than the typed text. */
    val replaces: Boolean get() = kind != Kind.KEEP
}

/**
 * The single decision for "what does space commit for [typed]". Pure: every editor/predictor
 * dependency is injected, so the bar (worker thread, per keystroke) and the space path (main
 * thread) evaluate exactly the same rule, and JVM tests can drive it with the real dictionary.
 *
 * Guard order mirrors the space path in `SuggestionHandler.handleRegularTyping` as it was
 * before this extraction: I-word capitalization first (works even with autocorrect off), then
 * autocorrect gated on the setting, the terminal-editor exclusion, the non-prose token guard
 * and the unmerged-joiner-stem fragment guard. The predictor's own guards (min length,
 * already-valid word, frequency floor, disabled/custom words, morphology, possessives) live
 * inside `autoCorrect` and are not duplicated here.
 */
object SpaceCommitResolver {

    /**
     * @param typed the tracked word exactly as typed (case preserved).
     * @param autocorrectEnabled `config.autocorrect_enabled`.
     * @param inTerminal the editor is a terminal (autocorrect and I-capitalization are off there).
     * @param stemUnmerged the word is only the tail after an apostrophe/hyphen joiner (W7):
     *   a fragment that must be neither autocorrected nor I-capitalized on its own.
     * @param capitalizeI the I-word re-caser (identity when the setting is off).
     * @param isNonProse lazily reads the editor token at the cursor and reports a URL/email/path
     *   context ([AutocorrectContextGuard.isNonProseContext]). Only invoked when autocorrect
     *   would otherwise replace the word, so the common no-correction keystroke does no editor
     *   read.
     * @param autoCorrect the predictor's correction (returns its input when it would not correct).
     *   Not consulted for a [SplitCorrections] slip: those need two words, which no single-word
     *   correction can produce.
     * @param isWordDisabled whether a proposed split target was explicitly disabled; defaults to
     *   false for callers that do not have the predictor's disabled-word state.
     * @param isUserWord the user's own dictionary. Round 35: a two-word slip the user has added by
     *   hand is theirs, so it is kept rather than split — the same exemption `autoCorrect` step 0.5
     *   gives a hand-added `untill` and `replaceModeContractionFor` gives a hand-added contraction
     *   base. Defaults to "nothing is a user word", which is the previous behaviour.
     */
    fun resolve(
        typed: String,
        autocorrectEnabled: Boolean,
        inTerminal: Boolean,
        stemUnmerged: Boolean,
        capitalizeI: (String) -> String,
        isNonProse: () -> Boolean,
        autoCorrect: (String) -> String,
        isWordDisabled: (String) -> Boolean = { false },
        isUserWord: (String) -> Boolean = { false },
    ): SpaceCommit {
        if (typed.isEmpty() || inTerminal || stemUnmerged) return SpaceCommit(SpaceCommit.Kind.KEEP, typed)

        val iWord = capitalizeI(typed)
        if (iWord != typed) return SpaceCommit(SpaceCommit.Kind.CAPITALIZE_I, iWord)

        if (autocorrectEnabled) {
            // A slip that dropped a space is two words, and no single-word rule can answer it
            // (round 29: the sweep committed "alot" as "lot"). [SplitCorrections] answers first,
            // so the key and the bar highlight keep agreeing on what a boundary commits. A word
            // the user added to their own dictionary is not a slip (round 35): it falls through to
            // the ordinary correction below, which also exempts it.
            val split = SplitCorrections.fixFor(typed)
            if (split != null && !isNonProse() && !isUserWord(typed)) {
                // Never introduce a word the user explicitly disabled through the split table.
                if (split.split(' ').any { isWordDisabled(it) }) {
                    return SpaceCommit(SpaceCommit.Kind.KEEP, typed)
                }
                return SpaceCommit(
                    SpaceCommit.Kind.AUTOCORRECT,
                    capitalizeI(preserveCapitalization(typed, split)),
                )
            }
            // A hand-added word skips the split table so the ordinary predictor correction can
            // apply its own exemption. If that split would introduce a disabled word, keep the
            // typed token instead of calling a correction that could reintroduce it.
            if (split != null && isUserWord(typed) &&
                split.split(' ').any { isWordDisabled(it) }) {
                return SpaceCommit(SpaceCommit.Kind.KEEP, typed)
            }
            val corrected = autoCorrect(typed)
            if (corrected != typed && !isNonProse()) {
                // Same post-processing the space path always applied to a correction.
                val committed = capitalizeI(preserveCapitalization(typed, corrected))
                return SpaceCommit(SpaceCommit.Kind.AUTOCORRECT, committed)
            }
        }
        return SpaceCommit(SpaceCommit.Kind.KEEP, typed)
    }

    /**
     * Carry the typed word's capitalization pattern onto a correction: ALL CAPS ("TEH" → "THE"),
     * Title Case ("Teh" → "The"), otherwise the correction as given.
     */
    fun preserveCapitalization(original: String, corrected: String): String {
        if (original.isEmpty() || corrected.isEmpty()) return corrected
        return when {
            original.all { !it.isLetter() || it.isUpperCase() } -> corrected.uppercase()
            original[0].isUpperCase() -> corrected.replaceFirstChar { it.uppercaseChar() }
            else -> corrected
        }
    }
}

/**
 * Arranges the tap-typing bar so its highlighted entry is what space will commit.
 *
 * - A replacement ([SpaceCommit.replaces]) goes to slot 0 and is highlighted: an entry already
 *   listed under any casing is MOVED (keeping its score and provenance) and shown exactly as it
 *   will be committed; an absent one is INSERTED with a [SuggestionOrigin.TYPO_CORRECTION] meta
 *   naming the typed text. Nothing else is reordered or dropped — the prediction ranking is
 *   untouched, only the commit target is pulled forward.
 * - No replacement: the highlight goes to the entry that IS the typed word (exact text), wherever
 *   the ranker put it, or to nothing when the typed word is not listed. A completion such as
 *   `hello` for typed `hel` is never highlighted, because space would not commit it.
 */
object BarHighlightPlanner {

    data class Plan(
        val words: List<String>,
        val scores: List<Int>,
        val metas: List<SuggestionMeta>,
        /** Index of the entry rendered as the "space commits this" item, or null for none. */
        val highlightIndex: Int?,
    )

    /**
     * @param words/scores/metas the bar lists, aligned (same size).
     * @param typed the typed word as tracked (case preserved).
     * @param commit the [SpaceCommitResolver] answer for [typed].
     */
    fun plan(
        words: List<String>,
        scores: List<Int>,
        metas: List<SuggestionMeta>,
        typed: String,
        commit: SpaceCommit,
    ): Plan {
        require(words.size == scores.size && words.size == metas.size) {
            "bar lists must be aligned (words=${words.size} scores=${scores.size} metas=${metas.size})"
        }
        if (!commit.replaces) {
            val idx = words.indexOfFirst { it == typed && isPlainWord(it) }
            return Plan(words, scores, metas, idx.takeIf { it >= 0 })
        }

        val target = commit.commit
        val existing = words.indexOfFirst { isPlainWord(it) && it.equals(target, ignoreCase = true) }
        val outWords = words.toMutableList()
        val outScores = scores.toMutableList()
        val outMetas = metas.toMutableList()
        if (existing >= 0) {
            outWords.removeAt(existing)
            val score = outScores.removeAt(existing)
            val meta = outMetas.removeAt(existing)
            outWords.add(0, target)
            outScores.add(0, score)
            outMetas.add(0, meta)
        } else {
            outWords.add(0, target)
            // Never outranked on the debug-score display by an entry it is placed before.
            outScores.add(0, scores.maxOrNull() ?: 0)
            outMetas.add(
                0,
                if (commit.kind == SpaceCommit.Kind.AUTOCORRECT) {
                    SuggestionMeta(SuggestionOrigin.TYPO_CORRECTION, note = ProvenanceNote.TypoCorrectionOf(typed))
                } else {
                    SuggestionMeta(SuggestionOrigin.DICTIONARY_PREFIX)
                }
            )
        }
        return Plan(outWords, outScores, outMetas, 0)
    }

    /** Protocol entries (add-to-dictionary, exact-add, swipe preference) are never commit targets. */
    private fun isPlainWord(wire: String): Boolean = Suggestion.parse(wire) is Suggestion.Word
}

/**
 * Memo of `autoCorrect(word)` so the space path reuses the result the bar computed for the same
 * word instead of sweeping the dictionary a second time (and so the two cannot diverge through a
 * second evaluation). Keyed on the exact word, the predictor instance and a [fingerprint] of every
 * setting `autoCorrect` reads; any mismatch recomputes. Dictionary edits are covered by the
 * caller clearing the memo at every new word and at every cursor-sync re-read ([clear]).
 *
 * Thread-safe: the bar fills it on the prediction worker, the space path reads it on the main
 * thread; the single entry is an immutable snapshot behind a volatile reference.
 *
 * **Reusing a sweep that is still running** (round 87). A memo hit only happens when the worker
 * got there first. Type faster than the sweep takes — the measured figure is 35 ms mean, 249 ms
 * worst (`docs/KEYBOARD-LATENCY-2026-11-12.md` finding 7) — and every word boundary is a miss, so
 * the main thread ran the whole sweep itself, for a word the worker was, at that very instant,
 * sweeping as well. [publishing] lets the worker say "this exact key is in flight right now", and
 * [getReusing] waits for that result instead of repeating the work, for at most
 * [REUSE_WAIT_NANOS]. The answer is the same one the worker is about to publish (same word, same
 * predictor, same settings), so a wait that succeeds changes nothing but the cost; a wait that
 * times out falls back to computing here, exactly as before.
 */
class AutocorrectMemo(
    private val nanoTime: () -> Long = { System.nanoTime() },
    private val parkNanos: (Long) -> Unit = { java.util.concurrent.locks.LockSupport.parkNanos(it) },
) {
    private data class Entry(val word: String, val owner: Any, val fingerprint: Any, val result: String)

    /** The identity of one `autoCorrect` computation: word, predictor instance and settings. */
    private class Key(val word: String, val owner: Any, val fingerprint: Any) {
        fun matches(word: String, owner: Any, fingerprint: Any): Boolean =
            this.word == word && this.owner === owner && this.fingerprint == fingerprint
    }

    companion object {
        /**
         * How long the main thread may wait for a sweep the prediction worker is already running
         * for the SAME word before it gives up and sweeps itself. Two 60 Hz frames: a word
         * boundary that costs less than that is lost in the frame it was going to drop anyway,
         * while the thing being avoided is the whole sweep (measured 35 ms mean, 249 ms worst).
         */
        const val REUSE_WAIT_NANOS = 33_333_334L

        /** Longest single wait; [getReusing] re-checks the memo between slices. */
        const val REUSE_SLICE_NANOS = 1_000_000L
    }

    @Volatile private var entry: Entry? = null

    /** The key whose sweep the prediction worker is inside right now, if any. */
    @Volatile private var sweeping: Key? = null

    /**
     * Memo hit, else [compute] here. Never waits and never publishes: for a caller that must not
     * spend a frame waiting.
     *
     * Used by the swipe commit (round 89). That path's word is the decoder's own output, so the
     * sweep short-circuits inside `autoCorrect` (step 1: a word the dictionary has is kept) and
     * costs microseconds — which is exactly why it must NOT wait the two frames [getReusing]
     * would spend on a worker sweep that is not about to answer it. What it saves is the second
     * sweep of a word whose answer is already known: the surface the user typed and then swiped,
     * or the same word committed again while the memo still holds it.
     */
    fun get(word: String, owner: Any, fingerprint: Any, compute: (String) -> String): String {
        hit(word, owner, fingerprint)?.let { return it }
        return store(word, owner, fingerprint, compute)
    }

    /**
     * Sweep and store, publishing the key as in flight while [compute] runs, so a main-thread
     * [getReusing] for the same key waits for this result instead of sweeping again. Used by the
     * prediction worker — the one place a sweep is started speculatively.
     */
    fun publishing(word: String, owner: Any, fingerprint: Any, compute: (String) -> String): String {
        hit(word, owner, fingerprint)?.let { return it }
        val key = Key(word, owner, fingerprint)
        sweeping = key
        try {
            return store(word, owner, fingerprint, compute)
        } finally {
            if (sweeping === key) sweeping = null
        }
    }

    /**
     * Memo hit; else, when the SAME key is being swept right now, that result, awaited for at most
     * [budgetNanos]; else [compute] here. Never waits on a different word's sweep.
     */
    fun getReusing(
        word: String,
        owner: Any,
        fingerprint: Any,
        compute: (String) -> String,
        budgetNanos: Long = REUSE_WAIT_NANOS,
    ): String {
        hit(word, owner, fingerprint)?.let { return it }
        if (budgetNanos <= 0L || !isSweeping(word, owner, fingerprint)) {
            return store(word, owner, fingerprint, compute)
        }
        val deadline = nanoTime() + budgetNanos
        while (true) {
            val remaining = deadline - nanoTime()
            if (remaining <= 0L) break
            parkNanos(minOf(remaining, REUSE_SLICE_NANOS))
            hit(word, owner, fingerprint)?.let { return it }
        }
        return store(word, owner, fingerprint, compute)
    }

    /** True while the prediction worker is inside `autoCorrect` for exactly this key. */
    fun isSweeping(word: String, owner: Any, fingerprint: Any): Boolean =
        sweeping?.matches(word, owner, fingerprint) == true

    fun clear() {
        entry = null
    }

    private fun hit(word: String, owner: Any, fingerprint: Any): String? {
        val e = entry ?: return null
        return if (e.word == word && e.owner === owner && e.fingerprint == fingerprint) e.result else null
    }

    private fun store(word: String, owner: Any, fingerprint: Any, compute: (String) -> String): String {
        val result = compute(word)
        entry = Entry(word, owner, fingerprint, result)
        return result
    }
}
