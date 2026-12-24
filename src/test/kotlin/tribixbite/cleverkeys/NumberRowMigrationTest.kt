package tribixbite.cleverkeys

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import tribixbite.cleverkeys.prefs.LayoutsPreference

/**
 * [Config.migrate] and the number row. A new install reports version 0, so it runs the oldest
 * upgrade step; that step used to store "no_number_row" and hide the digits the default shows.
 */
class NumberRowMigrationTest {

    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)

    private fun prefs(version: Int?, numberRow: Any? = null, hasLayouts: Boolean = false): SharedPreferences {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.edit() } returns editor
        every { prefs.contains("version") } returns (version != null)
        every { prefs.getInt("version", 0) } returns (version ?: 0)
        every { prefs.contains(LayoutsPreference.KEY) } returns hasLayouts
        every { prefs.contains("number_row") } returns (numberRow != null)
        when (numberRow) {
            is Boolean -> every { prefs.getBoolean("number_row", any()) } returns numberRow
            null -> Unit
            else -> every { prefs.getBoolean("number_row", any()) } throws ClassCastException()
        }
        return prefs
    }

    @Test
    fun aNewInstallKeepsTheDefaultNumberRow() {
        Config.migrate(prefs(version = null))

        verify(exactly = 0) { editor.putString("number_row", any()) }
        verify { editor.putInt("version", any()) }
    }

    @Test
    fun theOldSwitchIsStillConverted() {
        Config.migrate(prefs(version = 1, numberRow = true))
        verify { editor.putString("number_row", "no_symbols") }

        Config.migrate(prefs(version = 0, numberRow = false))
        verify { editor.putString("number_row", "no_number_row") }
    }

    @Test
    fun aBackupImportedBeforeTheFirstStartSurvivesIt() {
        Config.migrate(prefs(version = null, numberRow = "symbols", hasLayouts = true))

        verify(exactly = 0) { editor.putString("number_row", any()) }
        verify(exactly = 0) { editor.putString(LayoutsPreference.KEY, any()) }
    }
}
