package tribixbite.cleverkeys.gif

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * SQLite database handler for offline GIF storage with FTS4 full-text search.
 *
 * Uses FTS4 (not FTS5) for universal Android compatibility — FTS5 is not
 * available in android.database.sqlite on all devices/OEM builds.
 *
 * V4 Schema (incremental pack import):
 * - categories: Emotion category definitions (shared across packs)
 * - gifs: GIF metadata with search_text column (for content-synced FTS4)
 * - gif_category_map: WITHOUT ROWID, clustered by (category_id, gif_id)
 * - gifs_fts: Content-synced FTS4 (content="gifs") — supports per-row delete
 * - gif_usage: Usage tracking for "recently used" (created on-device)
 * - installed_packs: Tracks which packs are imported (pack_id TEXT, not integer)
 *
 * Pack import: ATTACH mini pack.db, INSERT INTO main tables in single transaction.
 * Pack removal: DELETE from gifs/category_map, then rebuild FTS4 index.
 * Asset filenames derived at runtime: String.format("%06d.webp", gif_id)
 */
class GifDatabase private constructor(private val appContext: Context) {

    private val dbHelper: GifDatabaseHelper = GifDatabaseHelper(appContext)

    /**
     * Search GIFs using FTS4 full-text search with compound word fallback.
     * Content-synced FTS4 — joins via docid matching gif_id.
     *
     * If the initial FTS query returns no results and the query is a single word
     * longer than 4 chars, tries splitting it into two subwords and re-searching.
     * This handles compound words like "eyeroll" matching "eye roll" in the index.
     */
    suspend fun searchGifs(query: String, limit: Int = 100, offset: Int = 0): List<Gif> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()

        val db = dbHelper.readableDatabase
        val sanitizedQuery = sanitizeFtsQuery(query)
        var results = executeFtsSearch(db, sanitizedQuery, limit, offset)

        // Compound word fallback: if single word > 4 chars with no FTS results,
        // try splitting into two subwords. Handles "eyeroll" → "eye* roll*".
        //
        // Audit E-3: the fallback must run at EVERY offset with the SAME split-selection
        // rule countSearchResults uses (first split whose COUNT > 0), or pagination lies:
        // the count advertises N pages while pages past the first re-run only the raw
        // query (empty) and render blank. Count-based selection is offset-independent, so
        // page k fetches the same effective query the pagination math was computed from.
        if (results.isEmpty()) {
            val word = query.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
            if (word.length > 4 && !query.trim().contains(" ")) {
                for (i in 3..(word.length - 3)) {
                    val splitQuery = "${word.substring(0, i)}* ${word.substring(i)}*"
                    if (countFtsResults(db, splitQuery) > 0) {
                        results = executeFtsSearch(db, splitQuery, limit, offset)
                        break
                    }
                }
            }
        }

        // Do NOT hydrate Gif.categories here. It cost one gif_category_map
        // lookup per result row — with no usable gif_id index that was a full
        // map-table scan × 100 per keystroke, the O(results × pack size) term
        // behind issue #152 (130k pack "unusably slow"). No production code
        // reads categories on list results; getGifById() hydrates the one row
        // that actually needs it.
        results
    }

    /**
     * Count total search results for pagination.
     */
    suspend fun countSearchResults(query: String): Int = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext 0
        val db = dbHelper.readableDatabase
        val sanitizedQuery = sanitizeFtsQuery(query)
        var count = countFtsResults(db, sanitizedQuery)

        // Compound word fallback for count too
        if (count == 0) {
            val word = query.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
            if (word.length > 4 && !query.trim().contains(" ")) {
                for (i in 3..(word.length - 3)) {
                    val splitQuery = "${word.substring(0, i)}* ${word.substring(i)}*"
                    count = countFtsResults(db, splitQuery)
                    if (count > 0) break
                }
            }
        }
        count
    }

    /**
     * Execute a single FTS4 MATCH query and return raw Gif results.
     */
    private fun executeFtsSearch(db: SQLiteDatabase, ftsQuery: String, limit: Int, offset: Int = 0): List<Gif> {
        val results = mutableListOf<Gif>()
        try {
            val cursor = db.rawQuery(
                """
                SELECT g.gif_id, g.width, g.height, g.duration_ms, g.file_size,
                       g.pack_id, g.search_text
                FROM gifs_fts fts
                JOIN gifs g ON g.gif_id = fts.docid
                WHERE fts.search_text MATCH ?
                ORDER BY g.gif_id
                LIMIT ? OFFSET ?
                """.trimIndent(),
                arrayOf(ftsQuery, limit.toString(), offset.toString())
            )
            cursor.use {
                while (it.moveToNext()) {
                    results.add(cursorToGif(it))
                }
            }
        } catch (e: Exception) {
            // The query is what the user typed in the GIF pane. A keyboard must not put typed
            // text in logcat — ungated logs are readable by any bug-report tool — so the
            // failure line carries the exception, not the query.
            Log.w(TAG, "FTS search failed (${e.javaClass.simpleName}): ${e.message}")
        }
        return results
    }

    /**
     * Count FTS results without loading full rows.
     */
    private fun countFtsResults(db: SQLiteDatabase, ftsQuery: String): Int {
        return try {
            val cursor = db.rawQuery(
                "SELECT COUNT(*) FROM gifs_fts WHERE search_text MATCH ?",
                arrayOf(ftsQuery)
            )
            cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
        } catch (e: Exception) {
            Log.w(TAG, "FTS count failed (${e.javaClass.simpleName}): ${e.message}")
            0
        }
    }

    /**
     * Get all available GIFs in a specific category.
     */
    suspend fun getGifsByCategory(category: GifCategory, limit: Int = 200, offset: Int = 0): List<Gif> =
        withContext(Dispatchers.IO) {
            if (category == GifCategory.RECENTLY_USED) {
                // Audit E-4: thread the offset through — dropping it made Recent's page 2
                // repeat page 1 whenever usage rows exceeded a page.
                return@withContext getRecentlyUsedGifs(limit, offset)
            }
            if (category == GifCategory.ALL) {
                return@withContext getAllGifs(limit, offset)
            }

            val results = mutableListOf<Gif>()
            val db = dbHelper.readableDatabase

            val cursor = db.rawQuery(
                """
                SELECT g.gif_id, g.width, g.height, g.duration_ms, g.file_size,
                       g.pack_id, g.search_text
                FROM gifs g
                JOIN gif_category_map gcm ON g.gif_id = gcm.gif_id
                WHERE gcm.category_id = ?
                ORDER BY g.gif_id
                LIMIT ? OFFSET ?
                """.trimIndent(),
                arrayOf(category.id.toString(), limit.toString(), offset.toString())
            )

            cursor.use {
                while (it.moveToNext()) {
                    results.add(cursorToGif(it).copy(categories = listOf(category)))
                }
            }

            results
        }

    /**
     * Get recently used GIFs sorted by last use time.
     */
    suspend fun getRecentlyUsedGifs(limit: Int = 50, offset: Int = 0): List<Gif> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Gif>()
        val db = dbHelper.readableDatabase

        val cursor = db.rawQuery(
            """
            SELECT g.gif_id, g.width, g.height, g.duration_ms, g.file_size,
                   g.pack_id, g.search_text
            FROM gifs g
            JOIN gif_usage u ON g.gif_id = u.gif_id
            WHERE u.use_count > 0
            ORDER BY u.last_used DESC, g.gif_id
            LIMIT ? OFFSET ?
            """.trimIndent(),
            arrayOf(limit.toString(), offset.toString())
        )

        cursor.use {
            while (it.moveToNext()) {
                // No category hydration — see searchGifs (issue #152)
                results.add(cursorToGif(it))
            }
        }

        results
    }

    /**
     * Record that a GIF was used (for recently used tracking).
     *
     * Audit E-1: written as a portable two-statement upsert. `INSERT ... ON CONFLICT DO
     * UPDATE` needs SQLite >= 3.24, which Android only ships from API 29 — on API 24-28
     * (SQLite 3.9.2-3.22) the old single-statement form was a parse-time SQLiteException
     * on EVERY GIF tap, escaping an unhandled `scope.launch` and killing the IME process.
     * Never reintroduce upsert syntax here (pinned by [GifSqlCompatDriftTest]).
     *
     * Defensive try/catch: this bookkeeping runs fire-and-forget from the tap handler; a
     * storage-layer failure must degrade to "recently used not recorded", never crash.
     */
    suspend fun recordGifUsage(gifId: Long) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        try {
            val db = dbHelper.writableDatabase
            db.beginTransaction()
            try {
                // UPDATE first; if the row doesn't exist yet, the OR IGNORE insert seeds it.
                db.execSQL(
                    "UPDATE gif_usage SET use_count = use_count + 1, last_used = ? WHERE gif_id = ?",
                    arrayOf(now, gifId)
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO gif_usage (gif_id, use_count, last_used) VALUES (?, 1, ?)",
                    arrayOf(gifId, now)
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.w(TAG, "recordGifUsage failed for $gifId: ${e.message}")
        }
    }

    /**
     * Get a single GIF by ID.
     */
    suspend fun getGifById(gifId: Long): Gif? = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT g.gif_id, g.width, g.height, g.duration_ms, g.file_size,
                   g.pack_id, g.search_text
            FROM gifs g WHERE g.gif_id = ?
            """.trimIndent(),
            arrayOf(gifId.toString())
        )

        cursor.use {
            if (it.moveToFirst()) {
                cursorToGif(it).copy(categories = getCategoriesForGif(gifId))
            } else {
                null
            }
        }
    }

    /**
     * Get all GIFs regardless of category (for initial overview display).
     */
    suspend fun getAllGifs(limit: Int = 200, offset: Int = 0): List<Gif> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Gif>()
        val db = dbHelper.readableDatabase

        val cursor = db.rawQuery(
            """
            SELECT g.gif_id, g.width, g.height, g.duration_ms, g.file_size,
                   g.pack_id, g.search_text
            FROM gifs g
            ORDER BY g.gif_id
            LIMIT ? OFFSET ?
            """.trimIndent(),
            arrayOf(limit.toString(), offset.toString())
        )

        cursor.use {
            while (it.moveToNext()) {
                results.add(cursorToGif(it))
            }
        }

        results
    }

    /**
     * Get total count of GIFs in the database.
     */
    fun getTotalGifCount(): Int {
        val db = dbHelper.readableDatabase
        val cursor = db.rawQuery("SELECT COUNT(*) FROM gifs", null)
        return cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    /**
     * Get count of GIFs in a category. Suspend + IO: previously this ran a
     * blocking query on the caller's (main) thread at every panel open and
     * category tap.
     */
    suspend fun getCategoryCount(category: GifCategory): Int = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        when (category) {
            GifCategory.RECENTLY_USED -> {
                val cursor = db.rawQuery("SELECT COUNT(*) FROM gif_usage WHERE use_count > 0", null)
                cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
            }
            // ALL.id = -1 matches no gif_category_map rows — without this branch
            // the "All" view reported 0 items and pagination never advanced past
            // page one (found during #152 triage).
            GifCategory.ALL -> getTotalGifCount()
            else -> {
                // COUNT over the map's (category_id, gif_id) PK alone — the old
                // JOIN gifs added a per-row PK probe for nothing (FK integrity is
                // guaranteed by import).
                val cursor = db.rawQuery(
                    "SELECT COUNT(*) FROM gif_category_map WHERE category_id = ?",
                    arrayOf(category.id.toString())
                )
                cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
            }
        }
    }

    // ==================== PACK IMPORT ====================

    /**
     * Import a GIF pack from a mini SQLite database file.
     * Uses ATTACH DATABASE to merge pack entries into the main DB in a single transaction.
     *
     * The pack.db must have tables: gifs (with search_text), gif_category_map, categories.
     *
     * @param packDbFile Absolute path to the extracted pack.db file
     * @param packId Unique string identifier for this pack
     * @param packName Display name
     * @param gifCount Number of GIFs in pack
     * @param sizeBytes Total size of pack data on disk
     * @param fullGifIds GIF ids this pack ships a full animation for ([GifPackAnimationClaims]).
     *   Empty for a thumbnails-only pack. This is a **per-row** claim, not a pack-wide one: see
     *   [GifPackAnimationClaims] for why "the archive contains any animation" was wrong (round 76).
     * @return Number of GIFs actually imported
     */
    suspend fun importPack(
        packDbFile: File,
        packId: String,
        packName: String,
        gifCount: Int,
        sizeBytes: Long,
        fullGifIds: Set<Long> = emptySet()
    ): Int = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        var imported = 0

        try {
            db.execSQL("ATTACH DATABASE ? AS pack_db", arrayOf(packDbFile.absolutePath))

            db.beginTransaction()
            try {
                // Register pack in packs lookup table to get an integer ID for gifs FK
                db.execSQL("""
                    INSERT OR IGNORE INTO packs (name, gif_count) VALUES (?, ?)
                """, arrayOf(packId, gifCount))
                val intPackIdCursor = db.rawQuery(
                    "SELECT pack_id FROM packs WHERE name = ?", arrayOf(packId)
                )
                val intPackId = intPackIdCursor.use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                }

                // Merge categories (ignore duplicates)
                db.execSQL("""
                    INSERT OR IGNORE INTO categories (category_id, name, icon, sort_order)
                    SELECT category_id, name, icon, sort_order FROM pack_db.categories
                """)

                // Import GIFs — INSERT OR IGNORE so the first pack to provide a gif_id
                // owns the row. Later packs with overlapping IDs won't overwrite.
                db.execSQL("""
                    INSERT OR IGNORE INTO gifs (gif_id, width, height, duration_ms, file_size, pack_id, search_text, created_at)
                    SELECT gif_id, width, height, duration_ms, file_size, ?, search_text, created_at
                    FROM pack_db.gifs
                """, arrayOf(intPackId))

                // Audit E-9: the honest import count is what the OR IGNORE actually
                // inserted — overlapping rows owned by an earlier pack are skipped and
                // must not be reported as imported. changes() must be read IMMEDIATELY
                // after the gifs insert, before any other row-changing statement.
                val changesCursor = db.rawQuery("SELECT changes()", null)
                imported = changesCursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }

                // Audit E-8: cross-pack gid backfill. OR IGNORE means the first pack to
                // provide a gif_id owns the row — so a rebuilt pack imported under a NEW
                // pack_id could never deliver the #149 `gid:` marker over a legacy row,
                // and those rows stayed URL-less forever. When the incoming row carries a
                // gid: marker and the owned row doesn't, adopt the incoming search_text
                // (keywords are the same corpus; the marker is strictly additive).
                db.execSQL("""
                    UPDATE gifs SET search_text = (
                        SELECT p.search_text FROM pack_db.gifs p WHERE p.gif_id = gifs.gif_id
                    )
                    WHERE search_text NOT LIKE '%gid:%'
                      AND gif_id IN (
                          SELECT p2.gif_id FROM pack_db.gifs p2
                          WHERE p2.search_text LIKE '%gid:%'
                      )
                """)

                // Import category mappings (ignore duplicates)
                db.execSQL("""
                    INSERT OR IGNORE INTO gif_category_map (category_id, gif_id)
                    SELECT category_id, gif_id FROM pack_db.gif_category_map
                """)

                // Record pack membership for each gif — enables clean multi-pack removal.
                //
                // Round 76: `has_full_gif` is claimed PER ROW, from what this pack actually ships
                // ([GifPackAnimationClaims]). It used to be one pack-wide boolean, so a pack with
                // five animations claimed all of its Gifs and removePack() spared animation files
                // that no installed pack could explain (they stayed on disk forever). Insert every
                // row unclaimed, then flip exactly the ids the copier will place; the reset also
                // clears a stale flag left by an interrupted earlier import of the same pack.
                db.execSQL("""
                    INSERT OR IGNORE INTO gif_pack_membership (gif_id, pack_id, has_full_gif)
                    SELECT gif_id, ?, 0 FROM pack_db.gifs
                """, arrayOf(packId))
                db.execSQL(
                    "UPDATE gif_pack_membership SET has_full_gif = 0 WHERE pack_id = ?",
                    arrayOf(packId)
                )
                for (chunk in fullGifIds.toList().chunked(FULL_CLAIM_CHUNK)) {
                    val placeholders = chunk.joinToString(",") { "?" }
                    db.execSQL(
                        "UPDATE gif_pack_membership SET has_full_gif = 1 " +
                            "WHERE pack_id = ? AND gif_id IN ($placeholders)",
                        arrayOf(packId, *chunk.map { it.toString() }.toTypedArray())
                    )
                }

                // Rebuild FTS4 index to include new rows
                db.execSQL("INSERT INTO gifs_fts(gifs_fts) VALUES('rebuild')")

                // Track installed pack
                val now = System.currentTimeMillis()
                db.execSQL("""
                    INSERT OR REPLACE INTO installed_packs (pack_id, name, gif_count, installed_at, size_bytes)
                    VALUES (?, ?, ?, ?, ?)
                """, arrayOf(packId, packName, gifCount, now, sizeBytes))

                // E-9: `imported` was captured via SELECT changes() right after the gifs
                // insert above — counting pack_db.gifs here overcounted OR IGNOREd rows.

                db.setTransactionSuccessful()
                Log.i(
                    TAG,
                    "Imported pack '$packId': $imported GIFs (animations=${fullGifIds.size})"
                )
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import pack '$packId'", e)
            throw e
        } finally {
            try {
                db.execSQL("DETACH DATABASE pack_db")
            } catch (e: Exception) {
                Log.w(TAG, "DETACH failed (may not be attached): ${e.message}")
            }
        }

        imported
    }

    /**
     * Drop this pack's rows for GIFs whose thumbnail never landed (round 82).
     *
     * A membership row promises the grid a tile, and a tile needs its thumbnail on disk. The
     * importer's pre-flight ([GifPackCompleteness]) can only compare the pack's **declared**
     * `gif_count` with the thumbnails it carries: `gif_count` is optional, and a directory can hold
     * two names for one id (`1.webp` and `000001.webp`) that count twice. So a pack can install with
     * rows whose thumbnail was never inside the archive — the grid binds them through Coil, the
     * request fails, the holder stays on the blank bitmap it was cleared to, and the tile is still
     * tappable and still reports "GIF media unavailable".
     *
     * This deletes exactly those rows, for this pack only, and answers with the ids whose media may
     * now be deleted — computed the same way [removePack] does it, so a GIF another pack still lists
     * (and a shared animation another pack still claims) survives. Deleting the rows without that
     * second step would strand an animation file nothing claims, which is round 81's leak.
     *
     * @param gifIds the ids of this pack whose thumbnail is absent; ignored when empty
     * @return the ids whose thumbnail/animation files no longer have an owner
     */
    fun dropUnrenderableGifs(packId: String, gifIds: Collection<Long>): RemovePackResult {
        if (gifIds.isEmpty()) return RemovePackResult(emptyList(), emptyList())
        val db = dbHelper.writableDatabase
        val orphanedIds = mutableListOf<Long>()
        val orphanedFullIds = mutableListOf<Long>()
        db.beginTransaction()
        try {
            for (chunk in gifIds.toList().chunked(FULL_CLAIM_CHUNK)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = arrayOf(packId, *chunk.map { it.toString() }.toTypedArray(), packId)

                db.rawQuery(
                    "SELECT m.gif_id FROM gif_pack_membership m " +
                        "WHERE m.pack_id = ? AND m.gif_id IN ($placeholders) " +
                        "AND m.gif_id NOT IN (" +
                        "SELECT gif_id FROM gif_pack_membership WHERE pack_id != ?)",
                    args,
                ).use { cursor -> while (cursor.moveToNext()) orphanedIds.add(cursor.getLong(0)) }

                db.rawQuery(
                    "SELECT m.gif_id FROM gif_pack_membership m " +
                        "WHERE m.pack_id = ? AND m.gif_id IN ($placeholders) AND m.has_full_gif = 1 " +
                        "AND m.gif_id NOT IN (" +
                        "SELECT gif_id FROM gif_pack_membership " +
                        "WHERE pack_id != ? AND has_full_gif = 1)",
                    args,
                ).use { cursor -> while (cursor.moveToNext()) orphanedFullIds.add(cursor.getLong(0)) }

                db.execSQL(
                    "DELETE FROM gif_pack_membership WHERE pack_id = ? AND gif_id IN ($placeholders)",
                    arrayOf(packId, *chunk.map { it.toString() }.toTypedArray()),
                )
            }

            if (orphanedIds.isNotEmpty()) {
                for (chunk in orphanedIds.chunked(FULL_CLAIM_CHUNK)) {
                    val placeholders = chunk.joinToString(",") { "?" }
                    val args = chunk.map { it.toString() }.toTypedArray()
                    db.execSQL("DELETE FROM gif_category_map WHERE gif_id IN ($placeholders)", args)
                    db.execSQL("DELETE FROM gif_usage WHERE gif_id IN ($placeholders)", args)
                    db.execSQL("DELETE FROM gifs WHERE gif_id IN ($placeholders)", args)
                }
                // Content-synced FTS4: the shadow index follows an explicit rebuild, exactly as the
                // import and the removal do it.
                db.execSQL("INSERT INTO gifs_fts(gifs_fts) VALUES('rebuild')")
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return RemovePackResult(orphanedThumbIds = orphanedIds, orphanedFullIds = orphanedFullIds)
    }

    // ==================== PACK REMOVAL ====================

    /**
     * Remove a GIF pack — deletes memberships and any orphaned gifs.
     * Returns [RemovePackResult] with IDs for thumbnail/full file cleanup.
     *
     * Multi-pack safe: only deletes gifs that have NO remaining memberships
     * from other packs. Full GIF files are only flagged for deletion if no
     * other pack claims them with has_full_gif=1.
     */
    suspend fun removePack(packId: String): RemovePackResult = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val orphanedIds = mutableListOf<Long>()
        val orphanedFullIds = mutableListOf<Long>()

        db.beginTransaction()
        try {
            // Find gif_ids that ONLY belong to this pack (orphaned after removal)
            val orphanCursor = db.rawQuery("""
                SELECT m.gif_id FROM gif_pack_membership m
                WHERE m.pack_id = ?
                  AND m.gif_id NOT IN (
                      SELECT gif_id FROM gif_pack_membership WHERE pack_id != ?
                  )
            """, arrayOf(packId, packId))
            orphanCursor.use {
                while (it.moveToNext()) orphanedIds.add(it.getLong(0))
            }

            // Find gif_ids where this pack provided full GIFs and no other pack does
            val fullOrphanCursor = db.rawQuery("""
                SELECT m.gif_id FROM gif_pack_membership m
                WHERE m.pack_id = ? AND m.has_full_gif = 1
                  AND m.gif_id NOT IN (
                      SELECT gif_id FROM gif_pack_membership
                      WHERE pack_id != ? AND has_full_gif = 1
                  )
            """, arrayOf(packId, packId))
            fullOrphanCursor.use {
                while (it.moveToNext()) orphanedFullIds.add(it.getLong(0))
            }

            // Delete memberships for this pack
            db.execSQL("DELETE FROM gif_pack_membership WHERE pack_id = ?", arrayOf(packId))

            // Delete orphaned gifs (no remaining memberships) and their category mappings
            if (orphanedIds.isNotEmpty()) {
                for (chunk in orphanedIds.chunked(500)) {
                    val ph = chunk.joinToString(",") { "?" }
                    val args = chunk.map { it.toString() }.toTypedArray()
                    db.execSQL("DELETE FROM gif_category_map WHERE gif_id IN ($ph)", args)
                    db.execSQL("DELETE FROM gif_usage WHERE gif_id IN ($ph)", args)
                    db.execSQL("DELETE FROM gifs WHERE gif_id IN ($ph)", args)
                }
            }

            // Rebuild FTS4 index
            db.execSQL("INSERT INTO gifs_fts(gifs_fts) VALUES('rebuild')")

            // Remove from installed_packs and packs lookup table
            db.execSQL("DELETE FROM installed_packs WHERE pack_id = ?", arrayOf(packId))
            db.execSQL("DELETE FROM packs WHERE name = ?", arrayOf(packId))

            db.setTransactionSuccessful()
            Log.i(TAG, "Removed pack '$packId': ${orphanedIds.size} orphaned gifs deleted, " +
                "${orphanedFullIds.size} full GIF files to clean")
        } finally {
            db.endTransaction()
        }

        // No VACUUM here (2026-12-17): the rewrite is O(file size), it holds the write lock of the
        // one connection every GIF query shares, and doing it inside this call meant the pack-change
        // signal — and so the grid's refresh and the settings list — waited behind it, for every
        // removal however small. The caller reclaims afterwards, when [GifVacuumPolicy] says the
        // removal actually freed enough to be worth a rewrite. A *replace* (the same path, before
        // re-import) never reclaims: the incoming rows reuse the freed pages.

        RemovePackResult(
            orphanedThumbIds = orphanedIds,
            orphanedFullIds = orphanedFullIds
        )
    }

    /**
     * Rewrite the database file, reclaiming the space deleted rows left behind.
     *
     * Separate from [removePack] on purpose: this blocks every other GIF query for the duration of a
     * whole-file rewrite, so it must not sit in front of the change notification. Call it only when
     * [GifVacuumPolicy.shouldReclaim] says the removal freed a meaningful share, and after the
     * removal has been published. Never throws: a failed reclaim leaves the freelist in place, which
     * is where the space would have been reused from anyway.
     */
    suspend fun reclaimSpace() = withContext(Dispatchers.IO) {
        try {
            dbHelper.writableDatabase.execSQL("VACUUM")
            Log.i(TAG, "Reclaimed GIF database space after a pack removal")
        } catch (e: Exception) {
            Log.w(TAG, "VACUUM after pack removal failed: ${e.message}")
        }
    }

    /**
     * Remove all GIF data — deletes the database file entirely.
     * Caller must also call GifAssetManager.clearAll() and release singletons.
     */
    fun removeAllData(): Boolean {
        // Round 83: `close()` is attempted but not trusted to succeed, and neither the call's
        // exception nor `File.delete()`'s boolean may decide whether the file is really gone —
        // every step runs, and the answer is the file system's, checked at the end. The caller
        // only deletes media when this returns true, so a database that survived keeps the
        // animation/thumbnail files it still refers to.
        try {
            close()
        } catch (e: Exception) {
            Log.w(TAG, "Could not close the GIF database before deleting it: ${e.message}")
        }
        val dbFile = appContext.getDatabasePath(DATABASE_NAME)
        if (dbFile.exists() && dbFile.delete()) {
            Log.i(TAG, "Deleted GIF database")
        }
        // Also delete journal/wal files
        File(dbFile.path + "-journal").delete()
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()
        return !dbFile.exists()
    }

    /**
     * Snapshot the regular GIF tables into [snapshot] without closing the shared connection.
     *
     * Copying the database file while another grid query is active can either race a writer or
     * require closing the helper underneath that query. A second SQLite database avoids both:
     * the schema and rows are copied through SQL in one transaction, and the live connection stays
     * open throughout. The FTS table is deliberately rebuilt from [gifs] on restore rather than
     * copied as a virtual table and its shadow tables.
     *
     * The caller keeps [snapshot] until the replacement either succeeds or has been rolled back.
     */
    @Synchronized
    fun snapshotDatabase(snapshot: File) {
        if (snapshot.exists() && !snapshot.delete()) {
            throw IOException("Could not clear GIF database snapshot")
        }
        snapshot.parentFile?.let {
            if (!it.isDirectory && !it.mkdirs() && !it.isDirectory) {
                throw IOException("Could not create GIF snapshot directory")
            }
        }

        val db = dbHelper.writableDatabase
        var snapshotDb: SQLiteDatabase? = null
        var attached = false
        var transaction = false
        try {
            snapshotDb = SQLiteDatabase.openOrCreateDatabase(snapshot.absolutePath, null)
            for (table in SNAPSHOT_TABLES) {
                val sql = db.rawQuery(
                    "SELECT sql FROM main.sqlite_master WHERE type = 'table' AND name = ?",
                    arrayOf(table),
                ).use { cursor ->
                    if (!cursor.moveToFirst()) null else cursor.getString(0)
                } ?: throw IOException("GIF database table is missing: $table")
                snapshotDb.execSQL(sql)
            }
            snapshotDb.close()
            snapshotDb = null

            db.execSQL("ATTACH DATABASE ? AS gif_snapshot", arrayOf(snapshot.absolutePath))
            attached = true
            db.beginTransaction()
            transaction = true
            for (table in SNAPSHOT_TABLES) {
                db.execSQL(
                    "INSERT INTO gif_snapshot.${quoteIdentifier(table)} " +
                        "SELECT * FROM main.${quoteIdentifier(table)}"
                )
            }
            db.setTransactionSuccessful()
        } finally {
            snapshotDb?.close()
            if (transaction) db.endTransaction()
            if (attached) {
                try {
                    db.execSQL("DETACH DATABASE gif_snapshot")
                } catch (e: Exception) {
                    Log.w(TAG, "Could not detach GIF snapshot: ${e.message}")
                }
            }
        }
    }

    /**
     * Restore [snapshot] in one transaction on the existing connection. No database file is
     * replaced, so an open grid cursor never inherits a closed helper or a stale WAL file.
     */
    @Synchronized
    fun restoreDatabaseSnapshot(snapshot: File) {
        if (!snapshot.isFile) throw IOException("GIF database snapshot is missing")
        val db = dbHelper.writableDatabase
        var attached = false
        var transaction = false
        try {
            db.execSQL("ATTACH DATABASE ? AS gif_snapshot", arrayOf(snapshot.absolutePath))
            attached = true
            db.beginTransaction()
            transaction = true

            // Children first, then parents; this keeps the restore valid with foreign keys on.
            for (table in SNAPSHOT_TABLES.reversed()) {
                db.execSQL("DELETE FROM main.${quoteIdentifier(table)}")
            }
            for (table in SNAPSHOT_TABLES) {
                db.execSQL(
                    "INSERT INTO main.${quoteIdentifier(table)} " +
                        "SELECT * FROM gif_snapshot.${quoteIdentifier(table)}"
                )
            }
            db.execSQL("INSERT INTO gifs_fts(gifs_fts) VALUES('rebuild')")
            db.setTransactionSuccessful()
        } finally {
            if (transaction) db.endTransaction()
            if (attached) {
                try {
                    db.execSQL("DETACH DATABASE gif_snapshot")
                } catch (e: Exception) {
                    Log.w(TAG, "Could not detach GIF snapshot: ${e.message}")
                }
            }
        }
    }

    /**
     * Put **one** pack back from a snapshot, leaving every other pack's rows alone (round 86).
     *
     * [restoreDatabaseSnapshot] is a whole-database rollback: it wipes the live tables and copies the
     * snapshot's, so every pack imported after the snapshot disappears — round 85 could only delete
     * the media that left behind. The feature this snapshot exists for is "undo an interrupted
     * *replacement of pack X*", so the restore does exactly that now: the pack's own memberships,
     * gifs, category mappings, `packs` and `installed_packs` rows are replaced by the snapshot's
     * copy, and nothing else is touched.
     *
     * Column lists are explicit, like [importPack]'s, so the copy does not depend on both databases
     * having identical column order; `gifs.pack_id` is resolved through the live `packs` lookup
     * rather than copied, which is what keeps this pack's integer id from colliding with one another
     * pack received since the snapshot was taken. `gif_usage` (recents) is live user data and is
     * deliberately not restored.
     *
     * The snapshot is asked first whether it holds any row for [packId]: deleting the live rows and
     * inserting nothing would be a pack removal dressed as a restore.
     *
     * @throws IOException when the snapshot is missing or never held [packId]
     */
    @Synchronized
    fun restorePackSnapshot(snapshot: File, packId: String) {
        if (!snapshot.isFile) throw IOException("GIF database snapshot is missing")
        val db = dbHelper.writableDatabase
        var attached = false
        var transaction = false
        try {
            db.execSQL("ATTACH DATABASE ? AS gif_snapshot", arrayOf(snapshot.absolutePath))
            attached = true
            val inSnapshot = db.rawQuery(
                "SELECT COUNT(*) FROM gif_snapshot.gif_pack_membership WHERE pack_id = ?",
                arrayOf(packId),
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            if (inSnapshot <= 0) {
                throw IOException("GIF snapshot holds no rows for pack '$packId'")
            }
            val liveIds = mutableListOf<Long>()
            db.rawQuery(
                "SELECT gif_id FROM main.gif_pack_membership WHERE pack_id = ?",
                arrayOf(packId),
            ).use { cursor -> while (cursor.moveToNext()) liveIds.add(cursor.getLong(0)) }

            db.beginTransaction()
            transaction = true

            // Drop what the live pack holds, children first — the order removePack uses.
            db.execSQL("DELETE FROM main.gif_pack_membership WHERE pack_id = ?", arrayOf(packId))
            for (chunk in liveIds.chunked(FULL_CLAIM_CHUNK)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                // Only ids no surviving membership lists: a shared GIF belongs to the other pack.
                db.execSQL(
                    "DELETE FROM main.gif_category_map WHERE gif_id IN ($placeholders) " +
                        "AND gif_id NOT IN (SELECT gif_id FROM main.gif_pack_membership)",
                    args,
                )
                db.execSQL(
                    "DELETE FROM main.gif_usage WHERE gif_id IN ($placeholders) " +
                        "AND gif_id NOT IN (SELECT gif_id FROM main.gif_pack_membership)",
                    args,
                )
                db.execSQL(
                    "DELETE FROM main.gifs WHERE gif_id IN ($placeholders) " +
                        "AND gif_id NOT IN (SELECT gif_id FROM main.gif_pack_membership)",
                    args,
                )
            }
            db.execSQL("DELETE FROM main.installed_packs WHERE pack_id = ?", arrayOf(packId))
            db.execSQL("DELETE FROM main.packs WHERE name = ?", arrayOf(packId))

            // Put the snapshot's copy of this pack back, and only this pack's.
            db.execSQL(
                "INSERT OR IGNORE INTO main.packs (name, gif_count) " +
                    "SELECT name, gif_count FROM gif_snapshot.packs WHERE name = ?",
                arrayOf(packId),
            )
            val intPackId = db.rawQuery(
                "SELECT pack_id FROM main.packs WHERE name = ?",
                arrayOf(packId),
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            db.execSQL(
                "INSERT OR IGNORE INTO main.categories (category_id, name, icon, sort_order) " +
                    "SELECT category_id, name, icon, sort_order FROM gif_snapshot.categories",
            )
            // OR IGNORE, not OR REPLACE: `importPack` gives a shared GIF row to the first pack
            // that provided it, and a restore must not move another pack's row to this pack.
            db.execSQL(
                "INSERT OR IGNORE INTO main.gifs " +
                    "(gif_id, width, height, duration_ms, file_size, pack_id, search_text, created_at) " +
                    "SELECT gif_id, width, height, duration_ms, file_size, ?, search_text, created_at " +
                    "FROM gif_snapshot.gifs WHERE gif_id IN (" +
                    "SELECT gif_id FROM gif_snapshot.gif_pack_membership WHERE pack_id = ?)",
                arrayOf(intPackId.toString(), packId),
            )
            db.execSQL(
                "INSERT OR REPLACE INTO main.gif_pack_membership (gif_id, pack_id, has_full_gif) " +
                    "SELECT gif_id, pack_id, has_full_gif FROM gif_snapshot.gif_pack_membership " +
                    "WHERE pack_id = ?",
                arrayOf(packId),
            )
            db.execSQL(
                "INSERT OR IGNORE INTO main.gif_category_map (category_id, gif_id) " +
                    "SELECT category_id, gif_id FROM gif_snapshot.gif_category_map WHERE gif_id IN (" +
                    "SELECT gif_id FROM gif_snapshot.gif_pack_membership WHERE pack_id = ?)",
                arrayOf(packId),
            )
            db.execSQL(
                "INSERT OR REPLACE INTO main.installed_packs " +
                    "(pack_id, name, gif_count, installed_at, size_bytes) " +
                    "SELECT pack_id, name, gif_count, installed_at, size_bytes " +
                    "FROM gif_snapshot.installed_packs WHERE pack_id = ?",
                arrayOf(packId),
            )
            db.execSQL("INSERT INTO main.gifs_fts(gifs_fts) VALUES('rebuild')")
            db.setTransactionSuccessful()
            Log.i(TAG, "Restored pack '$packId' from a snapshot: $inSnapshot membership row(s)")
        } finally {
            if (transaction) db.endTransaction()
            if (attached) {
                try {
                    db.execSQL("DETACH DATABASE gif_snapshot")
                } catch (e: Exception) {
                    Log.w(TAG, "Could not detach GIF snapshot: ${e.message}")
                }
            }
        }
    }

    private fun quoteIdentifier(identifier: String): String = "\"${identifier.replace("\"", "\"\"")}\""

    /** Regular tables only; [gifs_fts] and its shadow tables are rebuilt from [gifs]. */
    private val SNAPSHOT_TABLES = listOf(
        "categories",
        "packs",
        "gifs",
        "gif_category_map",
        "gif_usage",
        "installed_packs",
        "gif_pack_membership",
    )

    /** All GIF IDs claimed by [packId], including IDs shared with other packs. */
    fun packGifIds(packId: String): List<Long> {
        val db = dbHelper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT gif_id FROM gif_pack_membership WHERE pack_id = ?",
            arrayOf(packId),
        )
        val ids = mutableListOf<Long>()
        cursor.use {
            while (it.moveToNext()) ids.add(it.getLong(0))
        }
        return ids
    }

    /**
     * Every stored animation claim, one row per (gif, pack) pair with `has_full_gif = 1` (round 80).
     *
     * Rows written before round 76 over-claim, and they are what `removePack` consults before it
     * deletes an animation; [GifPackManager.healFalseFullClaims] decides which of them are provably
     * wrong and [clearFullClaims] drops those.
     */
    fun fullClaims(): List<GifFullClaim> {
        val db = dbHelper.readableDatabase
        val claims = mutableListOf<GifFullClaim>()
        db.rawQuery(
            "SELECT gif_id, pack_id FROM gif_pack_membership WHERE has_full_gif = 1",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) claims.add(GifFullClaim(cursor.getLong(0), cursor.getString(1)))
        }
        return claims
    }

    /**
     * Clear the animation claim for [gifIds] on one pack, in bounded statements (round 80).
     *
     * Only ever turns a claim off; the membership row itself stays, because the pack still ships the
     * GIF's thumbnail. Returns how many rows changed.
     */
    fun clearFullClaims(packId: String, gifIds: Collection<Long>): Int {
        if (gifIds.isEmpty()) return 0
        val db = dbHelper.writableDatabase
        var cleared = 0
        db.beginTransaction()
        try {
            for (chunk in gifIds.toList().chunked(FULL_CLAIM_CHUNK)) {
                val placeholders = chunk.joinToString(",") { "?" }
                db.execSQL(
                    "UPDATE gif_pack_membership SET has_full_gif = 0 " +
                        "WHERE pack_id = ? AND gif_id IN ($placeholders) AND has_full_gif = 1",
                    arrayOf(packId, *chunk.map { it.toString() }.toTypedArray()),
                )
                cleared += changesOf(db)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return cleared
    }

    /** `SELECT changes()` for the statement just executed. */
    private fun changesOf(db: SQLiteDatabase): Int =
        db.rawQuery("SELECT changes()", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /**
     * Which of [gifIds] the database still has a row for (round 85).
     *
     * A restored snapshot replaces the whole GIF database with an older copy, so a pack imported
     * since the snapshot loses its rows while its media stay in the shared directory. The media are
     * reclaimable only if nothing refers to them any more — this is how "nothing" is asked.
     */
    fun existingGifIds(gifIds: Collection<Long>): Set<Long> {
        if (gifIds.isEmpty()) return emptySet()
        val db = dbHelper.readableDatabase
        val existing = HashSet<Long>()
        for (chunk in gifIds.toList().chunked(FULL_CLAIM_CHUNK)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT gif_id FROM gifs WHERE gif_id IN ($placeholders)",
                chunk.map { it.toString() }.toTypedArray(),
            ).use { cursor -> while (cursor.moveToNext()) existing.add(cursor.getLong(0)) }
        }
        return existing
    }

    // ==================== PACK QUERIES ====================

    /**
     * Get list of installed packs.
     */
    fun getInstalledPacks(): List<InstalledPackInfo> {
        val db = dbHelper.readableDatabase
        val results = mutableListOf<InstalledPackInfo>()
        val cursor = db.rawQuery(
            "SELECT pack_id, name, gif_count, installed_at, size_bytes FROM installed_packs ORDER BY installed_at DESC",
            null
        )
        cursor.use {
            while (it.moveToNext()) {
                results.add(
                    InstalledPackInfo(
                        packId = it.getString(0),
                        name = it.getString(1),
                        gifCount = it.getInt(2),
                        installedAt = it.getLong(3),
                        sizeBytes = it.getLong(4)
                    )
                )
            }
        }
        return results
    }

    /**
     * Check if a pack is already installed.
     */
    fun isPackInstalled(packId: String): Boolean {
        val db = dbHelper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT 1 FROM installed_packs WHERE pack_id = ?",
            arrayOf(packId)
        )
        return cursor.use { it.moveToFirst() }
    }

    // ==================== INTERNAL HELPERS ====================

    /**
     * Look up the integer pack_id for a string pack identifier.
     * The packs table maps string names → integer IDs used as FK in gifs table.
     */
    private fun getIntPackId(packId: String): Int? {
        val db = dbHelper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT pack_id FROM packs WHERE name = ?",
            arrayOf(packId)
        )
        return cursor.use { if (it.moveToFirst()) it.getInt(0) else null }
    }

    private fun getCategoriesForGif(gifId: Long): List<GifCategory> {
        val db = dbHelper.readableDatabase
        val categories = mutableListOf<GifCategory>()
        val cursor = db.rawQuery(
            "SELECT category_id FROM gif_category_map WHERE gif_id = ?",
            arrayOf(gifId.toString())
        )
        cursor.use {
            while (it.moveToNext()) {
                GifCategory.fromId(it.getInt(0))?.let { cat -> categories.add(cat) }
            }
        }
        return categories
    }

    /**
     * Convert cursor row to Gif object.
     * V3 schema: includes search_text column.
     */
    private fun cursorToGif(cursor: Cursor): Gif {
        return Gif(
            id = cursor.getLong(cursor.getColumnIndexOrThrow("gif_id")),
            width = cursor.getInt(cursor.getColumnIndexOrThrow("width")),
            height = cursor.getInt(cursor.getColumnIndexOrThrow("height")),
            durationMs = cursor.getInt(cursor.getColumnIndexOrThrow("duration_ms")),
            fileSize = cursor.getInt(cursor.getColumnIndexOrThrow("file_size")),
            packId = cursor.getInt(cursor.getColumnIndexOrThrow("pack_id")),
            searchText = cursor.getString(cursor.getColumnIndexOrThrow("search_text")) ?: ""
        )
    }

    fun close() {
        dbHelper.close()
    }

    companion object {
        private const val TAG = "GifDatabase"

        /** Ids per statement when claiming animations — same bound as removePack()'s deletes. */
        private const val FULL_CLAIM_CHUNK = 500
        const val DATABASE_NAME = "gifs_v5.db"
        const val DATABASE_VERSION = 5

        /**
         * Audit E-7: normalize to the SAME alphabet the compound fallback uses (lowercase
         * a-z0-9 + spaces) BEFORE starring tokens. The old char-blacklist (`"'*-`) let FTS4
         * syntax through — a colon compiles to a column filter (`re:* hello*` → "no such
         * column: re"), the MATCH throws, the catch swallows it, and the search silently
         * reported zero results. Also drops a bare `gid` token: the #149 marker indexes the
         * constant `gid` on every new-pack row, so prefix-starring it matched the whole pack.
         *
         * Stateless, in the companion (and internal) so it is pin-testable in runPureTests
         * ([GifFtsSanitizerTest]) without an Android SQLite instance.
         */
        @androidx.annotation.VisibleForTesting
        internal fun sanitizeFtsQuery(query: String): String {
            val sanitized = query
                .lowercase()
                .replace(Regex("[^a-z0-9 ]"), " ")
                .trim()
            return sanitized.split(" ")
                .filter { it.isNotBlank() && it != "gid" }
                .joinToString(" ") { "$it*" }
        }

        @Volatile
        private var instance: GifDatabase? = null

        fun getInstance(context: Context): GifDatabase {
            return instance ?: synchronized(this) {
                instance ?: GifDatabase(context.applicationContext).also { instance = it }
            }
        }

        fun release() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }
    }
}

/** Installed pack metadata (from installed_packs table). */
data class InstalledPackInfo(
    val packId: String,
    val name: String,
    val gifCount: Int,
    val installedAt: Long,
    val sizeBytes: Long
)

/** One stored animation claim: [packId] asserts it ships [gifId]'s animated file (round 80). */
data class GifFullClaim(
    val gifId: Long,
    val packId: String
)

/** Result of removing a pack — separated IDs for thumbnail vs full file cleanup. */
data class RemovePackResult(
    /** Gif IDs whose thumbnails should be deleted (no other pack references them). */
    val orphanedThumbIds: List<Long>,
    /** Gif IDs whose full animated files should be deleted (no other pack provides them). */
    val orphanedFullIds: List<Long>
)

/**
 * SQLiteOpenHelper for GIF database.
 * Creates V4 schema with content-synced FTS4 and installed_packs tracking.
 */
class GifDatabaseHelper(context: Context) : SQLiteOpenHelper(
    context,
    GifDatabase.DATABASE_NAME,
    null,
    GifDatabase.DATABASE_VERSION
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_CATEGORIES_TABLE)
        db.execSQL(CREATE_GIFS_TABLE)
        db.execSQL(CREATE_GIF_CATEGORY_MAP_TABLE)
        db.execSQL(CREATE_GIFS_FTS_TABLE)
        db.execSQL(CREATE_GIF_USAGE_TABLE)
        db.execSQL(CREATE_USAGE_INDEX)
        db.execSQL(CREATE_INSTALLED_PACKS_TABLE)
        db.execSQL(CREATE_PACKS_TABLE)
        db.execSQL(CREATE_GIF_PACK_MEMBERSHIP_TABLE)

        // Insert default categories
        for (category in GifCategory.entries) {
            if (category != GifCategory.RECENTLY_USED) {
                db.execSQL(
                    "INSERT INTO categories (category_id, name, icon, sort_order) VALUES (?, ?, ?, ?)",
                    arrayOf(category.id, category.displayName, category.icon, category.ordinal)
                )
            }
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // gif_category_map's PK is (category_id, gif_id) — unusable for gif_id
        // probes (getGifById's category resolution). Created in onOpen instead
        // of a version bump because onUpgrade drops every table, which would
        // force users to re-import multi-GB packs (issue #152).
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_gcm_gif ON gif_category_map(gif_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Since GIF data comes entirely from imported packs, a clean recreation is safe.
        db.execSQL("DROP TABLE IF EXISTS gif_pack_membership")
        db.execSQL("DROP TABLE IF EXISTS gifs_fts")
        db.execSQL("DROP TABLE IF EXISTS gif_category_map")
        db.execSQL("DROP TABLE IF EXISTS gif_usage")
        db.execSQL("DROP TABLE IF EXISTS gifs")
        db.execSQL("DROP TABLE IF EXISTS categories")
        db.execSQL("DROP TABLE IF EXISTS packs")
        db.execSQL("DROP TABLE IF EXISTS installed_packs")
        onCreate(db)
    }

    companion object {
        private const val CREATE_CATEGORIES_TABLE = """
            CREATE TABLE IF NOT EXISTS categories (
                category_id INTEGER PRIMARY KEY,
                name TEXT NOT NULL UNIQUE,
                icon TEXT NOT NULL,
                sort_order INTEGER NOT NULL
            )
        """

        // Packs lookup: maps string pack names → integer IDs used as FK in gifs
        private const val CREATE_PACKS_TABLE = """
            CREATE TABLE IF NOT EXISTS packs (
                pack_id INTEGER PRIMARY KEY,
                name TEXT NOT NULL UNIQUE,
                version INTEGER DEFAULT 1,
                gif_count INTEGER DEFAULT 0
            )
        """

        // V4: search_text column for content-synced FTS4
        private const val CREATE_GIFS_TABLE = """
            CREATE TABLE IF NOT EXISTS gifs (
                gif_id INTEGER PRIMARY KEY,
                width INTEGER NOT NULL,
                height INTEGER NOT NULL,
                duration_ms INTEGER DEFAULT 0,
                file_size INTEGER DEFAULT 0,
                pack_id INTEGER DEFAULT 0 REFERENCES packs(pack_id),
                search_text TEXT DEFAULT '',
                created_at INTEGER DEFAULT 0
            )
        """

        // WITHOUT ROWID: clustered by (category_id, gif_id) for fast category lookups
        private const val CREATE_GIF_CATEGORY_MAP_TABLE = """
            CREATE TABLE IF NOT EXISTS gif_category_map (
                category_id INTEGER NOT NULL,
                gif_id INTEGER NOT NULL,
                PRIMARY KEY (category_id, gif_id),
                FOREIGN KEY (gif_id) REFERENCES gifs(gif_id) ON DELETE CASCADE,
                FOREIGN KEY (category_id) REFERENCES categories(category_id) ON DELETE CASCADE
            )
        """

        // V4: Content-synced FTS4 — universally available on all Android versions.
        // FTS5 is NOT reliably available in android.database.sqlite across OEM builds.
        private const val CREATE_GIFS_FTS_TABLE = """
            CREATE VIRTUAL TABLE IF NOT EXISTS gifs_fts USING fts4(
                search_text,
                content="gifs"
            )
        """

        private const val CREATE_GIF_USAGE_TABLE = """
            CREATE TABLE IF NOT EXISTS gif_usage (
                gif_id INTEGER PRIMARY KEY,
                use_count INTEGER DEFAULT 0,
                last_used INTEGER DEFAULT 0,
                FOREIGN KEY (gif_id) REFERENCES gifs(gif_id) ON DELETE CASCADE
            )
        """

        private const val CREATE_USAGE_INDEX =
            "CREATE INDEX IF NOT EXISTS idx_gif_usage ON gif_usage(last_used DESC)"

        // Tracks installed packs (string pack_id, not integer)
        private const val CREATE_INSTALLED_PACKS_TABLE = """
            CREATE TABLE IF NOT EXISTS installed_packs (
                pack_id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                gif_count INTEGER DEFAULT 0,
                installed_at INTEGER DEFAULT 0,
                size_bytes INTEGER DEFAULT 0
            )
        """

        // V5: Multi-pack ownership — tracks which gif_ids belong to which packs.
        // A gif can be in multiple packs. On removal, only delete gifs with zero
        // remaining memberships so overlapping packs don't lose shared entries.
        // has_full_gif: 1 if THIS pack ships the full animation for THIS gif (not just a thumb).
        // Written per row from GifPackAnimationClaims; removePack() deletes an animation file only
        // when the removed pack claims it and no remaining pack does.
        private const val CREATE_GIF_PACK_MEMBERSHIP_TABLE = """
            CREATE TABLE IF NOT EXISTS gif_pack_membership (
                gif_id INTEGER NOT NULL,
                pack_id TEXT NOT NULL,
                has_full_gif INTEGER DEFAULT 0,
                PRIMARY KEY (gif_id, pack_id)
            )
        """
    }
}
