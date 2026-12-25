package tribixbite.cleverkeys.customization

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.FileReader
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Manages custom short swipe mappings with JSON persistence.
 * Provides thread-safe CRUD operations and O(1) lookup for gesture handling.
 *
 * Uses device-protected storage for direct boot compatibility.
 */
class ShortSwipeCustomizationManager private constructor(private val context: Context) {

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    /** Fast lookup map: "keyCode:direction" -> ShortSwipeMapping */
    private val mappingCache = ConcurrentHashMap<String, ShortSwipeMapping>()

    /**
     * Per-key index derived from [mappingCache]: `keyCode` (lowercased) -> (direction -> mapping).
     *
     * Read once per key per frame from the render thread ([Keyboard2View.onDraw] ->
     * `drawCustomMappings` -> [getMappingsForKey]). Previously [getMappingsForKey] did a full
     * `mappingCache.values.filter{}.associateBy{}` scan + two allocations on every read; this
     * pre-computed index makes the read an O(1), zero-allocation lookup (R2, ui-layer audit).
     *
     * Published via `@Volatile` reference-swap of an immutable snapshot. Mutations are rare and
     * always serialized under [fileMutex] (they rebuild + replace this whole reference in
     * [rebuildByKeyIndex]); reads are frequent and lock-free — they just observe the latest
     * fully-built immutable map. The inner maps are immutable snapshots too, so a per-frame reader
     * never sees a partially-populated key.
     */
    @Volatile
    private var byKeyIndex: Map<String, Map<SwipeDirection, ShortSwipeMapping>> = emptyMap()

    /**
     * Rebuild [byKeyIndex] from the current [mappingCache] contents and publish it atomically.
     *
     * MUST be called while holding [fileMutex] (all callers already do) so the rebuild reads a
     * quiescent [mappingCache]. The result is an immutable snapshot assigned to the `@Volatile`
     * field in a single reference write — a concurrent reader sees either the old or the new map,
     * never a half-built one.
     */
    private fun rebuildByKeyIndex() {
        byKeyIndex = buildByKeyIndex(mappingCache.values)
    }

    /** Mutex for file operations */
    private val fileMutex = Mutex()

    /** Observable state for UI updates */
    private val _mappingsFlow = MutableStateFlow<List<ShortSwipeMapping>>(emptyList())
    val mappingsFlow: StateFlow<List<ShortSwipeMapping>> = _mappingsFlow.asStateFlow()

    /**
     * Called after every persisted change, on the saving (IO) thread. For Views that draw the
     * mappings and have no coroutine scope (Keyboard2View): without it, "Reset all" left the
     * customization screen's keyboard drawing the deleted labels until it was rebuilt
     * (Saga 2026-10-21). Listeners must hop to their own thread themselves.
     */
    private val changeListeners = CopyOnWriteArraySet<() -> Unit>()

    fun addChangeListener(listener: () -> Unit) {
        changeListeners += listener
    }

    fun removeChangeListener(listener: () -> Unit) {
        changeListeners -= listener
    }

    /** Whether data has been loaded */
    @Volatile
    private var isLoaded = false

    /**
     * How the file is written. The one seam through which a test can make the disk fail between
     * "the new file is complete" and "it has taken the old one's place"; nothing else sets it.
     */
    internal var replaceFile: (scratch: File, target: File) -> Boolean = { scratch, target -> scratch.renameTo(target) }

    /**
     * Get the customizations file path using device-protected storage for direct boot compatibility.
     */
    private fun getCustomizationsFile(): File {
        val storageContext = if (Build.VERSION.SDK_INT >= 24) {
            context.createDeviceProtectedStorageContext()
        } else {
            context
        }
        return File(storageContext.filesDir, FILE_NAME)
    }

    /**
     * Load mappings from disk. Should be called once during initialization.
     * Thread-safe and idempotent.
     */
    suspend fun loadMappings() {
        if (isLoaded) return
        fileMutex.withLock { loadLocked() }
    }

    /**
     * [loadMappings] for a caller that already holds [fileMutex]. Every change goes through it
     * first: a change made before the file was read used to save the cache without the file's own
     * mappings in it, which deleted them.
     */
    private suspend fun loadLocked() {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            try {
                val file = getCustomizationsFile()
                if (file.exists()) {
                    val customizations = FileReader(file).use { reader ->
                        gson.fromJson(reader, ShortSwipeCustomizations::class.java)
                    }

                    customizations?.let {
                        val loaded = it.convert()
                        val mappingList = loaded.mappings
                        mappingCache.clear()
                        mappingList.forEach { mapping ->
                            mappingCache[mapping.toStorageKey()] = mapping
                        }
                        rebuildByKeyIndex()
                        _mappingsFlow.value = mappingList
                        if (loaded.skipped > 0) {
                            // Not usable, and the next change writes the file without it. Keep a
                            // copy, and say so, so "my mapping stopped working" is diagnosable.
                            runCatching { file.copyTo(File(file.path + UNREADABLE_SUFFIX), overwrite = true) }
                            Log.w(
                                TAG,
                                "Loaded ${mappingList.size} custom short swipe mappings, " +
                                    "skipped ${loaded.skipped} malformed entr" +
                                    (if (loaded.skipped == 1) "y" else "ies") +
                                    " (kept in $FILE_NAME$UNREADABLE_SUFFIX)"
                            )
                        } else {
                            Log.i(TAG, "Loaded ${mappingList.size} custom short swipe mappings")
                        }
                    }
                } else {
                    Log.i(TAG, "No custom short swipe mappings file found, using defaults")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load custom mappings", e)
                // The next change writes this file. Keep what could not be read beside it.
                // Guarded: what failed may have been finding the file at all, and an exception
                // from here would reach whoever only wanted to change one mapping.
                runCatching {
                    val file = getCustomizationsFile()
                    if (file.exists() && !file.renameTo(File(file.path + UNREADABLE_SUFFIX))) {
                        throw IOException("rename failed")
                    }
                }.onFailure { Log.e(TAG, "Could not set the unreadable mappings file aside", it) }
            }
        }
        isLoaded = true
    }

    /**
     * Save current mappings to disk. Caller MUST hold [fileMutex].
     *
     * All mutators acquire the mutex around their cache mutation + this save so that
     * compound operations serialize with [loadMappings]'s clear+repopulate. Previously
     * mutations updated the cache OUTSIDE the lock: a mapping saved while the IME's
     * init-time load was in flight could be erased by the load's clear() and the loss
     * then persisted -- reproduced by PointersGestureRoutingTest.customMapping_
     * beatsWordCandidate under full-suite IO load.
     *
     * Written to a scratch file that then takes the real one's place, so a full disk or a killed
     * process leaves the previous mappings instead of half a file. A save that fails also puts
     * the previous mappings back in the per-key index the keyboard draws from.
     *
     * @return what went wrong, or null when the mappings are on disk
     */
    private suspend fun saveMappingsLocked(): Exception? {
        // Refresh the per-key render index from the just-mutated cache BEFORE persisting, so the
        // in-memory lookup used by onDraw stays consistent even if the file write below throws.
        // All mutators route through here under [fileMutex], so this is the single maintenance
        // point for the add/remove/clear/import paths (loadMappings rebuilds separately).
        rebuildByKeyIndex()
        return withContext(Dispatchers.IO) {
            var scratch: File? = null
            try {
                val file = getCustomizationsFile()
                val pending = File(file.path + SCRATCH_SUFFIX).also { scratch = it }
                val mappingList = mappingCache.values.toList()
                val customizations = ShortSwipeCustomizations.fromMappingList(mappingList)

                FileOutputStream(pending).use { out ->
                    val writer = out.writer(Charsets.UTF_8)
                    gson.toJson(customizations, writer)
                    writer.flush()
                    out.fd.sync()
                }
                if (!replaceFile(pending, file)) throw IOException("could not replace ${file.name}")

                _mappingsFlow.value = mappingList
                changeListeners.forEach { it() }
                Log.i(TAG, "Saved ${mappingList.size} custom short swipe mappings")
                null
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save custom mappings", e)
                scratch?.delete()
                e
            }
        }
    }

    /**
     * Put [mappings] in place (on top of the existing ones when [merge]) and save. When the save
     * fails the previous set is put back in memory too, and the failure is thrown: an import must
     * not report mappings that would be gone after a restart. Caller MUST hold [fileMutex].
     */
    private suspend fun applyAndSaveLocked(mappings: List<ShortSwipeMapping>, merge: Boolean) {
        if (!changeLocked({ cache ->
            if (!merge) cache.clear()
            // G-3 (decided 2026-09-08): unconditional put — in merge mode an imported mapping WINS a
            // key+direction collision with a local one.
            mappings.forEach { cache[it.toStorageKey()] = it }
        })) throw IOException("The short swipe mappings could not be saved")
    }

    /**
     * Load, let [change] alter the mappings, and save. When the save fails the mappings in memory
     * are put back as they were and false is returned. Caller MUST hold [fileMutex].
     *
     * Until round 17 a failed save was only logged: the key drew its new mapping until the app
     * closed, the screen said it was saved, and after a restart it was gone.
     */
    private suspend fun changeLocked(change: (MutableMap<String, ShortSwipeMapping>) -> Unit): Boolean {
        loadLocked()
        val before = HashMap(mappingCache)
        change(mappingCache)
        return if (saveMappingsLocked() == null) {
            true
        } else {
            mappingCache.clear()
            mappingCache.putAll(before)
            rebuildByKeyIndex()   // the keyboard draws from this index, not from the cache
            false
        }
    }

    /** A [setMapping] that could not be saved: the previous mappings are kept. */
    class MappingNotSavedException(failure: Exception) :
        IOException("The short swipe mapping could not be saved", failure)

    /** What became of a change made on its own. The words for each are in `toastSaveOutcome`. */
    enum class SaveOutcome { SAVED, REMOVED, NOTHING_TO_REMOVE, FAILED }

    /**
     * [setMapping] for a screen that has to tell the user whether it worked. Runs on the caller's
     * dispatcher, so call it off the main thread.
     */
    suspend fun saveMapping(mapping: ShortSwipeMapping): SaveOutcome {
        fileMutex.withLock {
            loadLocked()
            val key = mapping.toStorageKey()
            if (mappingCache[key] == mapping) return SaveOutcome.SAVED
            val previous = mappingCache[key]
            mappingCache[key] = mapping
            val failure = saveMappingsLocked() ?: return SaveOutcome.SAVED
            if (previous == null) mappingCache.remove(key) else mappingCache[key] = previous
            rebuildByKeyIndex()
            Log.e(TAG, "Failed to save the mapping for $key", failure)
            return SaveOutcome.FAILED
        }
    }

    /** [removeMapping] for a screen that has to tell the user whether it worked. */
    suspend fun deleteMapping(keyCode: String, direction: SwipeDirection): SaveOutcome {
        fileMutex.withLock {
            loadLocked()
            val key = "${keyCode.lowercase()}:${direction.name}"
            val removed = mappingCache.remove(key) ?: return SaveOutcome.NOTHING_TO_REMOVE
            val failure = saveMappingsLocked() ?: return SaveOutcome.REMOVED
            mappingCache[key] = removed
            rebuildByKeyIndex()   // the keyboard draws from this index, not from the cache
            Log.e(TAG, "Failed to remove the mapping for $key", failure)
            return SaveOutcome.FAILED
        }
    }

    /** [resetAll] for a screen that has to tell the user whether it worked. */
    suspend fun deleteAllMappings(): SaveOutcome =
        if (resetAll()) SaveOutcome.REMOVED else SaveOutcome.FAILED

    // ========== CRUD Operations ==========

    /**
     * Get a custom mapping for a specific key and direction.
     * O(1) lookup time.
     *
     * @param keyCode The key identifier (e.g., "a", "space")
     * @param direction The swipe direction
     * @return The custom mapping, or null if none exists
     */
    fun getMapping(keyCode: String, direction: SwipeDirection): ShortSwipeMapping? {
        val key = "${keyCode.lowercase()}:${direction.name}"
        return mappingCache[key]
    }

    /**
     * Get all mappings for a specific key.
     *
     * O(1), zero-allocation lookup against the pre-computed [byKeyIndex] (rebuilt on mutation).
     * Called per key per frame from [Keyboard2View]'s `onDraw`, so it must not allocate. Returns
     * the shared immutable inner map (or [emptyMap] when the key has no custom mappings); callers
     * must treat the result as read-only.
     *
     * @param keyCode The key identifier
     * @return Map of direction to mapping (immutable; empty when none)
     */
    fun getMappingsForKey(keyCode: String): Map<SwipeDirection, ShortSwipeMapping> {
        return byKeyIndex[keyCode.lowercase()] ?: emptyMap()
    }

    /**
     * Get all custom mappings.
     */
    fun getAllMappings(): List<ShortSwipeMapping> {
        return mappingCache.values.toList()
    }

    /**
     * Set or update a custom mapping.
     *
     * @param mapping The mapping to save
     */
    suspend fun setMapping(mapping: ShortSwipeMapping) {
        fileMutex.withLock {
            loadLocked()
            val key = mapping.toStorageKey()
            val previous = mappingCache[key]
            mappingCache[key] = mapping
            val failure = saveMappingsLocked() ?: return
            if (previous == null) mappingCache.remove(key) else mappingCache[key] = previous
            rebuildByKeyIndex()   // the keyboard draws from this index, not from the cache
            throw MappingNotSavedException(failure)
        }
    }

    /**
     * Remove a custom mapping.
     *
     * @param keyCode The key identifier
     * @param direction The swipe direction
     * @return true if mapping existed and was removed
     */
    suspend fun removeMapping(keyCode: String, direction: SwipeDirection): Boolean {
        fileMutex.withLock {
            loadLocked()
            val key = "${keyCode.lowercase()}:${direction.name}"
            val previous = mappingCache.remove(key) ?: return false
            val failure = saveMappingsLocked() ?: return true
            mappingCache[key] = previous
            rebuildByKeyIndex()
            throw MappingNotSavedException(failure)
        }
    }

    /**
     * Remove all mappings for a specific key.
     *
     * @param keyCode The key identifier
     * @return Number of mappings removed
     */
    suspend fun removeMappingsForKey(keyCode: String): Int {
        fileMutex.withLock {
            loadLocked()
            val normalizedKey = keyCode.lowercase()
            val toRemove = mappingCache.filterKeys { it.startsWith("$normalizedKey:") }
            if (toRemove.isEmpty()) return 0
            toRemove.keys.forEach { mappingCache.remove(it) }
            val failure = saveMappingsLocked() ?: return toRemove.size
            mappingCache.putAll(toRemove)
            rebuildByKeyIndex()   // the keyboard draws from this index, not from the cache
            throw MappingNotSavedException(failure)
        }
    }

    /**
     * Reset all custom mappings.
     *
     * @return false when the reset could not be saved, in which case nothing was changed
     */
    suspend fun resetAll(): Boolean {
        val saved = fileMutex.withLock { changeLocked { it.clear() } }
        if (saved) Log.i(TAG, "Reset all custom short swipe mappings")
        return saved
    }

    // ========== Export/Import ==========

    /**
     * Export mappings to JSON string for backup.
     */
    fun exportToJson(): String {
        val mappingList = mappingCache.values.toList()
        val customizations = ShortSwipeCustomizations.fromMappingList(mappingList)
        return gson.toJson(customizations)
    }

    /**
     * Import mappings from JSON string.
     *
     * @param json The JSON string to import
     * @param merge If true, merge with existing mappings — on a key+direction collision
     *   the IMPORTED mapping wins, non-colliding existing mappings survive (G-3,
     *   maintainer decision 2026-09-08; collisions are surfaced beforehand as `changed`
     *   rows in the import-preview diff). If false, replace all.
     * @return Number of mappings imported; 0 when [json] holds none
     * @throws IOException when the mappings could not be saved; the existing ones are kept
     */
    suspend fun importFromJson(json: String, merge: Boolean = false): Int {
        // Parse outside the lock; mutate + persist inside it so the import can't
        // interleave with loadMappings' clear+repopulate or other mutators.
        val mappingList: List<ShortSwipeMapping> = try {
            val customizations = gson.fromJson(json, ShortSwipeCustomizations::class.java)
            val converted = customizations?.convert()
            if ((converted?.skipped ?: 0) > 0) {
                Log.w(
                    TAG,
                    "Import: skipped ${converted?.skipped} malformed entr" +
                        (if (converted?.skipped == 1) "y" else "ies") +
                        " from the payload"
                )
            }
            converted?.mappings.orEmpty()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import mappings from JSON", e)
            emptyList()
        }

        // G-2 (comprehensive audit 2026-09-06): an import that parses to ZERO mappings
        // must not touch the existing set. REPLACE used to clear FIRST and only then
        // discover the payload was empty/unparseable — destroying the user's
        // customizations for an import that delivered nothing. Clearing everything is
        // an explicit resetAll() action, never an import side effect.
        if (mappingList.isEmpty()) {
            Log.w(TAG, "Import parsed 0 mappings — existing customizations left untouched")
            return 0
        }

        fileMutex.withLock { applyAndSaveLocked(mappingList, merge) }
        Log.i(TAG, "Imported ${mappingList.size} mappings (merge=$merge)")
        return mappingList.size
    }

    /**
     * Import mappings from a list of ShortSwipeMapping objects.
     *
     * @param mappings The list of mappings to import
     * @param merge If true, merge with existing mappings — imported mappings win
     *   key+direction collisions, non-colliding existing mappings survive (G-3, same
     *   semantics as [importFromJson]). If false, replace all.
     *   An empty list with [merge] false clears the set, which a rollback needs.
     * @return Number of mappings imported
     * @throws IOException when the mappings could not be saved; the existing ones are kept
     */
    suspend fun importFromMappings(mappings: List<ShortSwipeMapping>, merge: Boolean = false): Int {
        fileMutex.withLock { applyAndSaveLocked(mappings, merge) }
        Log.i(TAG, "Imported ${mappings.size} mappings from list (merge=$merge)")
        return mappings.size
    }

    // ========== Statistics ==========

    /**
     * Get the number of custom mappings.
     */
    val mappingCount: Int
        get() = mappingCache.size

    /**
     * Get the number of keys with custom mappings.
     */
    val customizedKeyCount: Int
        get() = mappingCache.values.map { it.keyCode }.toSet().size

    /**
     * Check if any custom mappings exist.
     */
    val hasCustomMappings: Boolean
        get() = mappingCache.isNotEmpty()

    companion object {
        private const val TAG = "ShortSwipeCustomMgr"
        private const val FILE_NAME = "short_swipe_customizations.json"
        private const val SCRATCH_SUFFIX = ".tmp"
        private const val UNREADABLE_SUFFIX = ".unreadable"

        /**
         * Whether a key whose main value's string is [keyCode] can carry custom mappings: non-empty
         * and at most 4 characters (longer strings are special keys' names). Shared by the draw
         * overlay in `Keyboard2View` and the subkey popover, so a slot the popover lets the user
         * assign is always one the keyboard will draw.
         */
        @JvmStatic
        fun isMappableKeyCode(keyCode: String): Boolean = keyCode.isNotEmpty() && keyCode.length <= 4

        /**
         * Build the per-key render index from a set of mappings.
         *
         * Pure (no Android/IO deps) so it is unit-testable and reused by [rebuildByKeyIndex].
         *
         * Semantics are byte-for-byte equivalent to the former per-frame lookup
         * `values.filter { it.keyCode == normalizedKey }.associateBy { it.direction }`:
         *  - grouped by the mapping's **raw** `keyCode` (NOT re-lowercased), because the old
         *    filter compared `it.keyCode` against the already-lowercased query — a mapping whose
         *    stored keyCode is uppercase was unreachable via a lowercase lookup then, and stays
         *    unreachable now. [getMappingsForKey] lowercases the query key before indexing.
         *  - within a key, later entries win on a direction collision, matching `associateBy`'s
         *    "last wins" behavior. (In practice the storage key is `keyCode:direction`, so the
         *    cache can hold at most one mapping per (keyCode,direction) pair anyway.)
         *
         * @return an immutable map of immutable inner maps, safe to publish and read lock-free.
         */
        internal fun buildByKeyIndex(
            mappings: Collection<ShortSwipeMapping>
        ): Map<String, Map<SwipeDirection, ShortSwipeMapping>> {
            if (mappings.isEmpty()) return emptyMap()
            val grouped = HashMap<String, LinkedHashMap<SwipeDirection, ShortSwipeMapping>>()
            for (m in mappings) {
                grouped.getOrPut(m.keyCode) { LinkedHashMap() }[m.direction] = m
            }
            // Freeze into immutable snapshots (inner maps too) for safe cross-thread publication.
            return grouped.mapValues { (_, inner) -> inner.toMap() }
        }

        // Process-lifetime singleton holding only the applicationContext (see getInstance),
        // so it never leaks an Activity/Service. The reference lives as long as the process.
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: ShortSwipeCustomizationManager? = null

        /**
         * Get singleton instance.
         */
        fun getInstance(context: Context): ShortSwipeCustomizationManager {
            return instance ?: synchronized(this) {
                instance ?: ShortSwipeCustomizationManager(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}

/**
 * What the user is told after a short swipe change made on its own: the success text when it was
 * made, otherwise one of the two strings for the ways it was not. Never the success text for a
 * change that did not happen — until round 17 a failed save was confirmed as a success.
 *
 * Beside the manager rather than in the file that shows the toast, so that it can be tested in
 * this package, which is compiled without the app's resources.
 */
enum class ShortSwipeToastText { SUCCESS, FAILED, NOTHING_TO_REMOVE }

fun toastTextFor(outcome: ShortSwipeCustomizationManager.SaveOutcome): ShortSwipeToastText = when (outcome) {
    ShortSwipeCustomizationManager.SaveOutcome.SAVED, ShortSwipeCustomizationManager.SaveOutcome.REMOVED -> ShortSwipeToastText.SUCCESS
    ShortSwipeCustomizationManager.SaveOutcome.NOTHING_TO_REMOVE -> ShortSwipeToastText.NOTHING_TO_REMOVE
    ShortSwipeCustomizationManager.SaveOutcome.FAILED -> ShortSwipeToastText.FAILED
}
