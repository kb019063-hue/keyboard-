package tribixbite.cleverkeys.swipe.ctc

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.util.Random

/**
 * [CtcBeamDecoder] against a plain, slow version of the same search.
 *
 * The golden fixtures have seven-word lexicons, so their beams almost never overflow and pruning,
 * the part the fast decoder does differently, goes unchecked by them. Here the beam is far smaller
 * than the lexicon, and half the inputs are rounded so that many hypotheses tie, because ties are
 * decided by insertion order.
 */
class CtcBeamDecoderReferenceTest {

    private class Hyp(var score: Double, val node: CtcTrieNode, val blankEnded: Boolean)

    /** Every hypothesis in a map, the whole frame sorted, the key computed inside the sort. */
    private fun reference(e: CtcEmissions, trie: CtcLexiconTrie, p: CtcScoringParams): List<CtcCandidate> {
        fun key(h: Hyp): Double =
            if (p.gammaPrune == 0.0 && p.betaPrune == 0.0) h.score
            else h.score / Math.pow(maxOf(h.node.depth, 1).toDouble(), p.gammaPrune) + p.betaPrune * h.node.depth

        var beam = listOf(Hyp(0.0, trie.root, false))
        for (t in 0 until e.frames) {
            val next = LinkedHashMap<Pair<Int, Boolean>, Hyp>()
            fun offer(score: Double, node: CtcTrieNode, blankEnded: Boolean) {
                val known = next.getOrPut(node.id to blankEnded) { Hyp(score, node, blankEnded) }
                if (known.score < score) known.score = score
            }
            for (h in beam) {
                offer(h.score + e.at(t, e.blankIndex).toDouble(), h.node, true)
                for (i in 0 until h.node.childCount) {
                    val child = h.node.childAt(i)
                    offer(h.score + e.at(t, child.charIdx).toDouble(), child, false)
                }
                if (!h.blankEnded && h.node.depth > 0) {
                    offer(h.score + e.at(t, h.node.charIdx).toDouble(), h.node, false)
                }
            }
            if (next.size > p.beamWidth) overflows++
            beam = if (next.size <= p.beamWidth) next.values.toList()
                else next.values.sortedByDescending { key(it) }.take(p.beamWidth)
        }

        val best = LinkedHashMap<String, CtcCandidate>()
        for (h in beam) {
            if (!h.node.isWord || h.node.depth == 0) continue
            val len = h.node.depth
            val final = h.score / Math.pow(len.toDouble(), p.gamma) + p.beta * len + p.lambda * h.node.logFreq
            val word = h.node.word()
            val known = best[word]
            if (known == null || known.finalScore < final) {
                best[word] = CtcCandidate(word, final, h.score, len, h.node.logFreq, 0.0, 0.0)
            }
        }
        return best.values.sortedByDescending { it.finalScore }.take(p.topK)
    }

    private var overflows = 0

    @Test
    fun matchesThePlainSearchWhenTheBeamOverflowsAndHypothesesTie() {
        val random = Random(20261222)
        val alphabet = CharArray(8) { 'a' + it }
        val words = LinkedHashMap<String, Double>()
        while (words.size < 3000) {
            val word = String(CharArray(1 + random.nextInt(8)) { alphabet[random.nextInt(alphabet.size)] })
            words[word] = 1.0 + random.nextInt(5000)
        }
        val trie = CtcLexiconTrie.loadFromFrequencyMap(alphabet, words)
        val tuned = CtcScoringParams.tunedV2(beamWidth = 40, topK = 8)
        val settings = listOf(
            tuned,
            tuned.copy(beamWidth = 1),
            tuned.copy(beamWidth = 700),
            tuned.copy(gammaPrune = 0.0, betaPrune = 0.0),
        )

        var nonEmpty = 0
        for (round in 0 until 60) {
            val frames = 4 + random.nextInt(20)
            val classes = alphabet.size + 1
            val values = FloatArray(frames * classes) {
                val value = -random.nextFloat() * 9f
                if (round % 2 == 0) Math.round(value).toFloat() else value
            }
            val emissions = CtcEmissions(values, frames, classes)
            for (params in settings) {
                val decoded = CtcBeamDecoder.decode(emissions, trie, params)
                assertWithMessage("round $round, beam ${params.beamWidth}, gammaPrune ${params.gammaPrune}")
                    .that(decoded).isEqualTo(reference(emissions, trie, params))
                if (decoded.isNotEmpty()) nonEmpty++
            }
        }
        // The comparison means nothing if no beam overflowed or nothing was ever decoded.
        assertThat(overflows).isGreaterThan(500)
        assertThat(nonEmpty).isGreaterThan(100)
    }
}
