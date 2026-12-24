package tribixbite.cleverkeys.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class PercentShownTest {

    @Test
    fun `every whole percent comes back as it was set`() {
        for (percent in 0..300) {
            assertEquals(percent, percentShown(percent / 100f, default = 1f))
        }
    }

    @Test
    fun `a stored value that is not a number shows the default`() {
        assertEquals(115, percentShown(Float.NaN, default = 1.15f))
    }
}
