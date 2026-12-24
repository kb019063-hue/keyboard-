package tribixbite.cleverkeys.backup

import tribixbite.cleverkeys.customization.ShortSwipeCustomizationManager
import tribixbite.cleverkeys.customization.ShortSwipeMapping

/**
 * Injection seam for short-swipe importing. Production uses the real
 * `ShortSwipeCustomizationManager`; MockK tests inject a stub.
 *
 * `importFromJson` returns the number of mappings imported and throws when they could not be saved.
 */
interface ShortSwipeImporter {
    suspend fun importFromJson(json: String, merge: Boolean): Int

    /** Every mapping there is now, for [restore]. */
    suspend fun snapshot(): List<ShortSwipeMapping>

    /** Make the mappings exactly [snapshot] again, undoing an import. */
    suspend fun restore(snapshot: List<ShortSwipeMapping>)
}

class RealShortSwipeImporter(
    private val manager: ShortSwipeCustomizationManager,
) : ShortSwipeImporter {
    override suspend fun importFromJson(json: String, merge: Boolean): Int =
        manager.importFromJson(json, merge = merge)

    override suspend fun snapshot(): List<ShortSwipeMapping> {
        manager.loadMappings()
        return manager.getAllMappings()
    }

    override suspend fun restore(snapshot: List<ShortSwipeMapping>) {
        manager.importFromMappings(snapshot, merge = false)
    }
}
