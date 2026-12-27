package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The GIF grid let the slowest load win (gif/emoji panel pass, 2026-12-17).
 *
 * `GifGridManager` starts a load from three places — a category tap, a page step, and a search — and
 * each one launched its own coroutine. Cancelling the previous job does not stop a query that is
 * already inside `GifDatabase`'s `withContext(Dispatchers.IO)`; it only drops the result if
 * cancellation is observed on resumption. With two loads in flight, whichever query finished last
 * wrote `gifList`/`totalItems` and repainted the grid:
 *
 *  - tapping "All" right after "Recently used" could leave All's larger result on screen while the
 *    category bar highlighted the newer chip, and
 *  - a page step finishing late could paint page *n* of the previous category, against the current
 *    category's page count.
 *
 * `GifGridLoadGate` makes it last-request-wins: each load takes a token and only the newest token may
 * apply its result. This is the pure half of the fix (a plain counter, confined to the main thread),
 * so it is unit-tested rather than drift-tested.
 */
class GifGridLoadGateTest {

    @Test
    fun everyLoadTakesANewerToken() {
        val gate = GifGridLoadGate()
        val first = gate.begin()
        val second = gate.begin()
        val third = gate.begin()

        assertThat(listOf(first, second, third)).isInOrder()
        assertThat(gate.started).isEqualTo(3)
    }

    @Test
    fun onlyTheNewestLoadMayPaint() {
        val gate = GifGridLoadGate()
        val recent = gate.begin()
        val all = gate.begin()

        assertWithMessage("the older category's query may still repaint the grid")
            .that(gate.isCurrent(recent)).isFalse()
        assertThat(gate.isCurrent(all)).isTrue()
    }

    /** The reported shape: the FIRST request is the slower query and lands last. */
    @Test
    fun aSlowEarlierLoadLandingLastIsDiscarded() {
        val gate = GifGridLoadGate()
        val all = gate.begin()          // e.g. "All": thousands of rows, slow
        val recent = gate.begin()       // e.g. "Recently used": indexed, fast

        // Recently used lands first and paints …
        assertThat(gate.isCurrent(recent)).isTrue()
        // … then All's query completes. It must not paint over the newer chip.
        assertWithMessage("a superseded category load painted over the newer one")
            .that(gate.isCurrent(all)).isFalse()
    }

    /** A page step is a load like any other: a later category tap invalidates it. */
    @Test
    fun aPageStepIsInvalidatedByALaterCategoryTap() {
        val gate = GifGridLoadGate()
        val page = gate.begin()
        val category = gate.begin()

        assertThat(gate.isCurrent(page)).isFalse()
        assertThat(gate.isCurrent(category)).isTrue()
    }

    @Test
    fun aFreshGateHasNoCurrentLoad() {
        val gate = GifGridLoadGate()
        assertThat(gate.started).isEqualTo(0)
        assertThat(gate.isCurrent(0)).isFalse()
    }
}
