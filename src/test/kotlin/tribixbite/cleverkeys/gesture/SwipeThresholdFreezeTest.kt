package tribixbite.cleverkeys

import android.util.Log
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Before
import org.junit.Test
import tribixbite.cleverkeys.prefs.ConfigSnapshot

/**
 * R3-3: the recognizer must freeze its word-swipe thresholds at [startSwipe] and never
 * re-read `Config.globalConfig()` mid-gesture.
 *
 * Pre-fix, every threshold (`MIN_SWIPE_DISTANCE`, `NOISE_THRESHOLD`, the smoothing window,
 * and — through [SwipeKeyRegistrar]'s lambdas — the dwell/key-distance/velocity gates) was a
 * `get() = Config.globalConfig().swipe_*` property read on EVERY move sample. A settings
 * change landing mid-swipe moved the goalposts under a gesture already in flight: the same
 * samples that built candidacy could suddenly count as "noise" or fall short of a raised
 * minimum distance, silently killing an in-flight swipe. ARC-072 removed that exact
 * mid-swipe-config-read inconsistency elsewhere by snapshotting; the recognizer now captures
 * its thresholds from the [ConfigSnapshot] passed to [startSwipe].
 *
 * This drives the REAL recognizer with the SAME touch stream under two runs that differ only
 * in a mid-gesture mutation of the live [Config], and asserts the frozen-threshold recognizer's
 * outcome is independent of that mutation. (The pre-fix behaviour — where the mid-swipe flip
 * flipped the outcome — is reproduced in `.arena-krun/SwipeThresholdReplica.py`.)
 *
 * The frozen snapshot is a bare [testConfigSnapshot]: the new swipe-threshold fields are
 * defaulted in [ConfigSnapshot] and the fixture forwards the defaults, so the recognizer
 * freezes `Defaults.*` regardless of what the live [Config] mock holds. The mock's post-start
 * mutations therefore must NOT affect the in-flight gesture — which is exactly what the test
 * asserts. The drive is calibrated to register as a swipe under the real `Defaults`
 * (travel 180 px > 72 px min-distance; 30 px steps > 15 px key-travel and 1.26 px noise; a
 * 7 ms inter-sample clock hits the dwell gate boundary and ~4286 px/s velocity clears the
 * 1000 px/s fast-swipe gate).
 */
class SwipeThresholdFreezeTest {

    private lateinit var config: Config

    @Before
    fun setUp() {
        // android.util.Log stub throws on-device builds with verbose logging enabled.
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0

        mockkObject(Config.Companion)
        config = mockk(relaxed = true)
        every { Config.globalConfig() } returns config
    }

    @After
    fun tearDown() = unmockkAll()

    private fun letterKey(c: Char): KeyboardData.Key =
        KeyboardData.Key.EMPTY.withKeyValue(0, KeyValue.makeCharKey(c))

    /** A frozen [ConfigSnapshot] for [startSwipe]; forwards the [ConfigSnapshot] defaults. */
    private fun captureSnapshot(): ConfigSnapshot = testConfigSnapshot()

    /**
     * Drive a two-key swipe on an injected 7 ms-per-sample clock (deterministic dwell +
     * velocity), freezing the thresholds at [startSwipe] via a bare-defaults snapshot.
     * [midGestureChange], when given, mutates the live [Config] mock after the third sample to
     * simulate a settings change landing mid-gesture.
     */
    private fun driveWithFrozenThresholds(
        midGestureChange: (Config.() -> Unit)?,
    ): Boolean {
        var t = 0L
        val recognizer = ImprovedSwipeGestureRecognizer(clock = { t })
        val first = letterKey('a')
        val second = letterKey('b')
        recognizer.startSwipe(0f, 50f, first, captureSnapshot())
        var x = 0f
        repeat(6) { i ->
            if (i == 3) midGestureChange?.invoke(config)
            t += 7 // delta > 0 and < 500ms pause cutoff; lands on the dwell boundary
            x += 30f
            recognizer.addPoint(x, 50f, if (i >= 3) second else first)
        }
        return recognizer.endSwipe().isSwipeTyping
    }

    @Test
    fun thresholdsFrozenAtStartSwipe_midGestureConfigChangeDoesNotMoveGoalposts() {
        // Baseline: live config unchanged for the whole gesture.
        val baseline = driveWithFrozenThresholds(midGestureChange = null)
        assertThat(baseline).isTrue()

        // Raise the noise floor and minimum distance above the gesture's own samples, mid-swipe.
        // Pre-fix this flipped the in-flight gesture to "not a swipe"; post-fix it must not.
        val changed = driveWithFrozenThresholds(
            midGestureChange = {
                swipe_noise_threshold = 100f   // every 30px sample now reads as "noise"
                swipe_min_distance = 10_000f   // cumulative travel can never reach this
                swipe_min_key_distance = 10_000f
            },
        )

        assertThat(changed)
            .isEqualTo(baseline)
    }
}
