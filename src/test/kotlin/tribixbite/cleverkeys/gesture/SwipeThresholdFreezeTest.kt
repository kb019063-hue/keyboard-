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
 * This drives the REAL recognizer with the SAME touch stream under two configurations that
 * differ only mid-gesture, and asserts the frozen-threshold recognizer's outcome is
 * independent of the change. (The pre-fix behaviour — where the mid-swipe flip flipped the
 * outcome — is reproduced in `.arena-krun/SwipeThresholdReplica.py`.)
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
        config.swipe_smoothing_window = 1
        config.swipe_min_distance = 30f          // candidacy: total travel required
        config.swipe_min_key_distance = 20f      // registrar gate 4: travel between keys
        config.swipe_min_dwell_time = 0L         // gate 2 (dwell/velocity) can never fire
        config.swipe_noise_threshold = 1f
        config.swipe_high_velocity_threshold = 1_000_000f
        every { Config.globalConfig() } returns config
    }

    @After
    fun tearDown() = unmockkAll()

    private fun letterKey(c: Char): KeyboardData.Key =
        KeyboardData.Key.EMPTY.withKeyValue(0, KeyValue.makeCharKey(c))

    /** Capture the live [Config]'s swipe thresholds into a frozen [ConfigSnapshot]. */
    private fun captureSnapshot(): ConfigSnapshot =
        testConfigSnapshot(
            swipe_min_distance = config.swipe_min_distance,
            swipe_min_dwell_time = config.swipe_min_dwell_time,
            swipe_min_key_distance = config.swipe_min_key_distance,
            swipe_noise_threshold = config.swipe_noise_threshold,
            swipe_high_velocity_threshold = config.swipe_high_velocity_threshold,
            swipe_smoothing_window = config.swipe_smoothing_window,
        )

    /**
     * Drive a two-key swipe: six 30 px samples over [first]/[second], snapshot frozen at
     * [startSwipe]. [midGestureChange], when given, mutates the live config after the third
     * sample to simulate a settings change landing mid-gesture.
     */
    private fun driveWithFrozenThresholds(
        midGestureChange: (Config.() -> Unit)?,
    ): Boolean {
        val recognizer = ImprovedSwipeGestureRecognizer()
        val first = letterKey('a')
        val second = letterKey('b')
        recognizer.startSwipe(0f, 50f, first, captureSnapshot())
        var x = 0f
        repeat(6) { i ->
            if (i == 3) midGestureChange?.invoke(config)
            x += 30f
            recognizer.addPoint(x, 50f, if (i >= 3) second else first)
        }
        return recognizer.endSwipe().isSwipeTyping
    }

    @Test
    fun thresholdsFrozenAtStartSwipe_midGestureConfigChangeDoesNotMoveGoalposts() {
        // Baseline: config unchanged for the whole gesture.
        val baseline = driveWithFrozenThresholds(midGestureChange = null)
        assertThat(baseline).isTrue()

        // Raise the noise floor and minimum distance above the gesture's own samples, mid-swipe.
        // Pre-fix this flipped the in-flight gesture to "not a swipe"; post-fix it must not.
        val changed = driveWithFrozenThresholds(
            midGestureChange = {
                swipe_noise_threshold = 100f   // every 30px sample now reads as "noise"
                swipe_min_distance = 10_000f   // cumulative travel can never reach this
            },
        )

        assertThat(changed)
            .isEqualTo(baseline)
    }
}
