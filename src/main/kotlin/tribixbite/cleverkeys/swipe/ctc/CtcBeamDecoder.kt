package tribixbite.cleverkeys.swipe.ctc

/**
 * A decoded candidate word with its score components.
 *
 * @property word the surface form.
 * @property finalScore the ranked score
 *   `ctc / max(len,1)^gamma + beta*len + lambda*logFreq` (higher is better).
 * @property ctcScore the raw accumulated CTC path log-score before length norm.
 * @property length the word length (== trie depth).
 * @property logFreq the AOSP-scale log-frequency contributed to the score.
 * @property learnedBonus the [CtcLearnedPrior] bonus already INCLUDED in [finalScore]
 *   (0.0 under [CtcLearnedPrior.NONE]).
 * @property priorityBonus the user swipe-priority bonus ([CtcPriorityBonus]) already INCLUDED
 *   in [finalScore] (0.0 for a word the user did not raise).
 */
data class CtcCandidate(
    val word: String,
    val finalScore: Double,
    val ctcScore: Double,
    val length: Int,
    val logFreq: Double,
    val learnedBonus: Double = 0.0,
    val priorityBonus: Double = 0.0,
)

/**
 * FUTO-style single-stream CTC trie-beam decoder.
 *
 * This is a 1:1 Kotlin port of FUTO's `beam_search.cpp` (`TrieBeamSearch`) for the
 * single-swipe case, cross-checked against the Python port's `futo_viterbi_beam`
 * (`scripts/futo_decoder_ceiling.py`). Given per-frame log-emissions ([CtcEmissions]) and
 * a lexicon [CtcLexiconTrie], it runs the trie-constrained CTC Viterbi beam and returns
 * the top-k words under FUTO's final scoring.
 *
 * ## Algorithm (integration study §3)
 * Each hypothesis is a `(score, trieNode, blankEnded)` cursor. Per frame, every
 * hypothesis expands into three CTC moves against that frame's log-probs:
 *  - **A. blank** — stay on the node, set `blankEnded`; dedup key `(id shl 1) or 1`.
 *  - **B. advance** — for each trie child, move to the child on its character; key
 *    `childId shl 1`.
 *  - **C. repeat** — re-emit the node's own character, staying (only when
 *    `!blankEnded` and the node is not the root); key `id shl 1`. Unlike textbook CTC
 *    this does NOT require a blank between distinct characters — a swipe design choice
 *    (`beam_search.cpp:241-242`).
 *
 * Dedup is a **MAX-merge** (Viterbi, not log-sum) keyed on `(nodeId shl 1) or blankEnded`.
 * Candidates are pruned to `beamWidth` by the **length-aware** key
 * `score / max(depth,1)^gammaPrune + betaPrune*depth`, which is distinct from the final
 * length normalization. Complete-word nodes are scored with the final formula, deduped by
 * surface form keeping the max, and truncated to `topK`.
 *
 * ## Parity contract
 * Beam math runs in [Double]; emission values are read as [Float] (float32) then widened,
 * exactly mirroring the Python port. Dedup and pruning both keep
 * insertion order for equal scores, so tie handling matches the port. The golden test asserts
 * identical top-k words vs the port (scores within float tolerance — `Math.pow`/`ln`
 * differ from libm by at most ~1 ULP).
 */
object CtcBeamDecoder {

    /** One beam hypothesis; only [score] mutates during the per-frame MAX-merge. */
    private class Hyp(@JvmField var score: Double, @JvmField val node: CtcTrieNode, @JvmField val blankEnded: Boolean) {
        /** Length-aware prune key, set once per frame by [NextBeam.best]. */
        @JvmField var pruneKey = 0.0
    }

    /**
     * The hypotheses of the frame being built: an insertion-ordered list plus an open-addressing
     * table of list positions keyed on (node, blankEnded). It replaces a `LinkedHashMap<Long, Hyp>`,
     * which boxed a key and allocated an entry for every trie child of every beam entry in every
     * frame. The order [offer] first saw a hypothesis in is kept, because it decides ties.
     */
    private class NextBeam {
        private var hyps = ArrayList<Hyp>(INITIAL_SLOTS / 2)
        private var slots = IntArray(INITIAL_SLOTS)

        fun clear() {
            hyps = ArrayList(maxOf(hyps.size, INITIAL_SLOTS / 2))
            slots.fill(0)
        }

        /** MAX-merge: keeps the better score when the hypothesis is already present. */
        fun offer(score: Double, node: CtcTrieNode, blankEnded: Boolean) {
            val slot = slotOf(node, blankEnded)
            val at = slots[slot]
            if (at != 0) {
                val known = hyps[at - 1]
                if (known.score < score) known.score = score
                return
            }
            hyps.add(Hyp(score, node, blankEnded))
            slots[slot] = hyps.size
            if (hyps.size * 2 > slots.size) grow()
        }

        private fun slotOf(node: CtcTrieNode, blankEnded: Boolean): Int {
            val mask = slots.size - 1
            val key = (node.id shl 1) or (if (blankEnded) 1 else 0)
            var i = (key * HASH_MULTIPLIER ushr 7) and mask
            while (true) {
                val at = slots[i]
                if (at == 0) return i
                val known = hyps[at - 1]
                if (known.node === node && known.blankEnded == blankEnded) return i
                i = (i + 1) and mask
            }
        }

        private fun grow() {
            slots = IntArray(slots.size * 2)
            for (i in hyps.indices) slots[slotOf(hyps[i].node, hyps[i].blankEnded)] = i + 1
        }

        /**
         * The [beamWidth] best by the length-aware prune key
         * `score / max(depth,1)^gammaPrune + betaPrune*depth`, best first, ties in insertion
         * order: exactly what a stable descending sort of the whole list would keep. Only the
         * survivors are sorted; which ones survive comes from the sorted keys.
         */
        fun best(beamWidth: Int, lengthDivisor: DoubleArray?, betaPrune: Double): ArrayList<Hyp> {
            if (hyps.size <= beamWidth) return hyps
            val keys = DoubleArray(hyps.size)
            for (i in hyps.indices) {
                val h = hyps[i]
                h.pruneKey = if (lengthDivisor == null) h.score
                    else h.score / lengthDivisor[h.node.depth] + betaPrune * h.node.depth
                keys[i] = h.pruneKey
            }
            keys.sort()
            val cut = keys[keys.size - beamWidth]
            val kept = ArrayList<Hyp>(beamWidth + 8)
            for (i in hyps.indices) if (hyps[i].pruneKey.compareTo(cut) >= 0) kept.add(hyps[i])
            kept.sortWith(BY_PRUNE_KEY)
            while (kept.size > beamWidth) kept.removeAt(kept.size - 1)
            return kept
        }
    }

    /** Best first; `sortWith` is stable, so equal keys stay in insertion order. */
    private val BY_PRUNE_KEY = Comparator<Hyp> { a, b -> b.pruneKey.compareTo(a.pruneKey) }
    private const val INITIAL_SLOTS = 1024
    private const val HASH_MULTIPLIER = -0x61c88647

    /**
     * Greedy CTC collapse (`README greedy_ctc` / the port's `greedy_ctc`): per-frame
     * argmax over ALL classes (first max index on ties), dropping blanks and consecutive
     * repeats. A pure-model baseline that ignores the lexicon.
     */
    fun greedy(emissions: CtcEmissions, alphabet: CharArray): String {
        val sb = StringBuilder()
        var prev = -1
        val nLetters = alphabet.size
        val blank = emissions.blankIndex
        for (t in 0 until emissions.frames) {
            var best = 0
            var bestVal = emissions.at(t, 0)
            for (c in 1 until emissions.numClasses) {
                val v = emissions.at(t, c)
                if (v > bestVal) { bestVal = v; best = c }
            }
            if (best != prev && best != blank && best < nLetters) sb.append(alphabet[best])
            prev = best
        }
        return sb.toString()
    }

    /**
     * Decode [emissions] against [trie] into the top-[CtcScoringParams.topK] candidate
     * words under [params].
     *
     * The [trie]'s alphabet MUST match the emission-column ordering (class column `c` ↔
     * `trie.alphabet[c]`), which also aligns each trie node's `charIdx` to the emissions.
     *
     * [prior] adds a learned-usage bonus to the FINAL score of each complete word (never to
     * the per-frame prune key). [CtcLearnedPrior.NONE] — the default — skips the lookup
     * entirely, so the result is byte-identical to a decode without a prior.
     *
     * [priority] adds the user's per-word swipe-priority bonus the same way — final score
     * only, so it re-ranks words the beam already holds and can never pull in a word the
     * trace did not reach. [CtcPriorityBonus.NONE] (or any empty instance) skips the lookup.
     */
    fun decode(
        emissions: CtcEmissions,
        trie: CtcLexiconTrie,
        params: CtcScoringParams,
        prior: CtcLearnedPrior = CtcLearnedPrior.NONE,
        priority: CtcPriorityBonus = CtcPriorityBonus.NONE,
    ): List<CtcCandidate> {
        require(emissions.alphabetSize == trie.alphabet.size) {
            "emissions alphabet size ${emissions.alphabetSize} != trie alphabet size ${trie.alphabet.size}"
        }
        val frames = emissions.frames
        val blank = emissions.blankIndex
        val beamWidth = params.beamWidth
        // The length part of the prune key, by depth, so the sort below never calls pow. Null when
        // gamma_prune == beta_prune == 0: pruning then falls back to the raw score (FUTO's
        // non-single-stream case). Faithful to length_prune_score's guard.
        val lengthDivisor: DoubleArray? =
            if (params.gammaPrune == 0.0 && params.betaPrune == 0.0) null
            // One letter per frame at most, so no hypothesis is deeper than the frame count.
            else DoubleArray(frames + 1) { Math.pow((if (it > 0) it else 1).toDouble(), params.gammaPrune) }

        var beam = ArrayList<Hyp>(2)
        beam.add(Hyp(0.0, trie.root, false))
        val next = NextBeam()

        for (t in 0 until frames) {
            val blankLp = emissions.at(t, blank).toDouble()
            next.clear()

            for (h in beam) {
                val node = h.node
                val score = h.score

                // A: emit blank -> stay on node, blankEnded = true.
                next.offer(score + blankLp, node, true)

                // B: emit character -> advance to each child, blankEnded = false.
                // Indexed rather than for-in: this runs beamWidth x timesteps times per
                // decode, and `children` materializes a view list (see CtcTrieNode).
                for (childIndex in 0 until node.childCount) {
                    val child = node.childAt(childIndex)
                    next.offer(score + emissions.at(t, child.charIdx).toDouble(), child, false)
                }

                // C: repeat the node's own character -> stay, blankEnded = false.
                //    Only when the previous move was not a blank and the node is real.
                if (!h.blankEnded && node.depth > 0) {
                    next.offer(score + emissions.at(t, node.charIdx).toDouble(), node, false)
                }
            }

            beam = next.best(beamWidth, lengthDivisor, params.betaPrune)
            if (beam.isEmpty()) break
        }

        // Final scoring over complete-word nodes; dedup by surface form keeping the max.
        val best = LinkedHashMap<String, CtcCandidate>()
        for (h in beam) {
            val node = h.node
            if (!node.isWord || node.depth == 0) continue
            val len = node.depth
            val l = if (len > 1) len else 1 // max(len, 1)
            val ctc = h.score
            val baseScore = ctc / Math.pow(l.toDouble(), params.gamma) +
                params.beta * len + params.lambda * node.logFreq
            val word = node.word()
            // Learned prior: final score only (the prune key has no frequency term, so this
            // reaches exactly what a trie-frequency change would). NONE skips the lookup and
            // the addition, keeping the decode byte-identical to the pre-prior decoder.
            val bonus = if (prior === CtcLearnedPrior.NONE) 0.0
                else prior.bonusFor(word, node.logFreq, params.lambda)
            // User swipe priority: the same final-score-only seam (see [CtcPriorityBonus]).
            val userBonus = if (priority.isEmpty) 0.0 else priority.bonusFor(word)
            val finalScore = baseScore + bonus + userBonus
            val prev = best[word]
            if (prev == null || prev.finalScore < finalScore) {
                best[word] = CtcCandidate(word, finalScore, ctc, len, node.logFreq, bonus, userBonus)
            }
        }
        return best.values.sortedByDescending { it.finalScore }.take(params.topK)
    }
}
