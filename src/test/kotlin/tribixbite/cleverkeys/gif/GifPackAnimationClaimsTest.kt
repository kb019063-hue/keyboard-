package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * `has_full_gif` is a per-(gif, pack) claim, not a pack-wide one (2026-12-17 audit, round 76).
 *
 * [GifDatabase.importPack] used to write one boolean — "this archive contains at least one
 * animation" — onto **every** row of the pack. A pack shipping 5 animations for 200 GIFs therefore
 * claimed 200. `removePack()` reads that flag twice: to pick the animation files it may delete, and
 * to spare the ones another installed pack still claims. So the over-claim, not the animation, was
 * what kept a file on disk: removing the pack that really shipped GIF 100's animation while the
 * over-claiming pack still listed GIF 100 spared the file, and it stayed there with no installed
 * pack able to explain it — counted by the storage number, reclaimable only by "remove all".
 *
 * The claim now comes from [GifPackAnimationClaims] — the same predicate
 * [GifAssetManager.importFullGifs] copies with — so `has_full_gif = 1` means "this pack put this
 * animation on disk", and removing the last pack that did can reclaim it.
 */
class GifPackAnimationClaimsTest {

    // ── the predicate ────────────────────────────────────────────────────────

    @Test
    fun anAnimationFileNameNamesTheGifItShips() {
        assertThat(GifPackAnimationClaims.idOf("123.webp")).isEqualTo(123L)
        assertThat(GifPackAnimationClaims.idOf("0007.webp")).isEqualTo(7L)
        assertThat(GifPackAnimationClaims.idOf("9223372036854775807.webp")).isNotNull()
    }

    @Test
    fun anythingTheCopierSkipsIsNeverClaimed() {
        // Non-numeric stem: the copier's `toLongOrNull() ?: return@forEach` skips it, so a claim
        // would pin a file nothing can address.
        assertThat(GifPackAnimationClaims.idOf("cover.webp")).isNull()
        assertThat(GifPackAnimationClaims.idOf("packdb.webp")).isNull()
        // Extension must be exactly what File.extension reports as "webp".
        assertThat(GifPackAnimationClaims.idOf("123.PNG")).isNull()
        assertThat(GifPackAnimationClaims.idOf("123.WEBP")).isNull()
        // Not a single-dot numeric stem.
        assertThat(GifPackAnimationClaims.idOf("12.3.webp")).isNull()
        assertThat(GifPackAnimationClaims.idOf(".webp")).isNull()
        assertThat(GifPackAnimationClaims.idOf("123")).isNull()
        assertThat(GifPackAnimationClaims.idOf("")).isNull()
    }

    @Test
    fun shippingIdsIsTheSetTheDirectoryActuallyDelivers() {
        val ids = GifPackAnimationClaims.shippingIds(
            listOf("1.webp", "2.webp", "notes.txt", "cover.webp", "4")
        )
        // Directory walks pass bare names; anything with a bogus stem is dropped, duplicates fold.
        assertThat(ids).containsExactly(1L, 2L)
        assertThat(GifPackAnimationClaims.shippingIds(emptyList())).isEmpty()
        assertThat(
            GifPackAnimationClaims.shippingIds(listOf("9.webp", "9.webp", "9.webp"))
        ).containsExactly(9L)
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private val database = code(readSource("gif/GifDatabase.kt"))
    private val manager = code(readSource("gif/GifPackManager.kt"))
    private val assets = code(readSource("gif/GifAssetManager.kt"))

    @Test
    fun theImportTakesTheIdsRatherThanABoolean() {
        assertThat(database).contains("fullGifIds: Set<Long> = emptySet()")
        assertThat(database).doesNotContain("hasFullGifs: Boolean")

        // Every membership row is inserted UNCLAIMED...
        assertThat(database).contains("SELECT gif_id, ?, 0 FROM pack_db.gifs")
        assertThat(database).doesNotContain("val hasFullInt = if (hasFullGifs)")

        // ...a stale flag from an earlier import of the same pack is cleared...
        val reset = database.indexOf("UPDATE gif_pack_membership SET has_full_gif = 0 WHERE pack_id = ?")
        val flip = database.indexOf("UPDATE gif_pack_membership SET has_full_gif = 1")
        assertThat(reset).isGreaterThan(-1)
        assertThat(flip).isGreaterThan(reset)

        // ...and only the shipped ids are flipped, in bounded statements scoped to this pack.
        assertThat(database).contains("WHERE pack_id = ? AND gif_id IN (\$placeholders)")
        assertThat(database).contains("chunked(FULL_CLAIM_CHUNK)")
        assertThat(database).contains("private const val FULL_CLAIM_CHUNK = 500")
    }

    @Test
    fun theManagerClaimsWhatTheCopierWillPlace() {
        assertThat(manager).contains("GifPackAnimationClaims.shippingIds(")
        assertThat(manager).contains("fullGifIds = shippedFullIds")
        assertThat(manager).doesNotContain("hasFullGifs = hasFullGifs")

        // The copier decides with the same predicate — one rule, two callers. Round 81 narrowed it
        // to the ids this pack can claim at all, so the file and the membership row still agree.
        val fullGifCopy = assets.substringAfter("suspend fun importFullGifs(")
        assertThat(fullGifCopy).contains(
            "GifPackAnimationClaims.copyableId(srcFile.name, memberIds)"
        )
        assertThat(fullGifCopy.substringBefore("FullGifImportResult(count")).doesNotContain(
            "toLongOrNull()"
        )
    }

    // ── round 81: a file that cannot be claimed is not copied ───────────────

    @Test
    fun onlyIdsThePackHasARowForAreCopyable() {
        val members = setOf(1L, 2L, 3L)
        assertThat(GifPackAnimationClaims.copyableId("2.webp", members)).isEqualTo(2L)
        // The archive carries an animation for a GIF its own table does not list: the database can
        // never claim it, so it must not be placed — no removal could ever reclaim it.
        assertThat(GifPackAnimationClaims.copyableId("9.webp", members)).isNull()
        // Still the round-76 predicate first: a name that maps to no id is not a GIF at all.
        assertThat(GifPackAnimationClaims.copyableId("cover.webp", members)).isNull()
        assertThat(GifPackAnimationClaims.copyableId("2.PNG", members)).isNull()
        assertThat(GifPackAnimationClaims.copyableId("2.webp", emptySet())).isNull()

        assertThat(
            GifPackAnimationClaims.copyableIds(
                listOf("1.webp", "2.webp", "9.webp", "notes.txt"), members
            )
        ).containsExactly(1L, 2L)
    }

    @Test
    fun theCopierAndTheClaimAreGivenTheSameIdSet() {
        // The manager reads the pack's membership ids after its rows are written and hands exactly
        // those to the copier; importPack claims exactly the membership rows among its ids.
        val rowsWritten = manager.indexOf("database.importPack(")
        val membersRead = manager.indexOf("database.packGifIds(manifest.packId).toSet()")
        val copied = manager.indexOf("assetManager.importFullGifs(fullDir, packMemberIds)")
        assertThat(rowsWritten).isAtLeast(0)
        // The rows must exist before their ids can be read, and the copy must use that same set.
        assertThat(membersRead).isGreaterThan(rowsWritten)
        assertThat(copied).isGreaterThan(membersRead)
        assertThat(manager).contains("fullGifIds = shippedFullIds")
        assertThat(database).contains("WHERE pack_id = ? AND gif_id IN (\$placeholders)")

        // The copier takes the set as a parameter — there is no overload that copies without deciding.
        val copier = assets.substringAfter("suspend fun importFullGifs(")
        assertThat(copier.substringBefore("): FullGifImportResult")).contains("memberIds: Set<Long>")
        // And it counts what it refused, so a pack that ships unattributable media says so in the log.
        assertThat(assets).contains("\$unattributable not claimed by this pack")
    }

    @Test
    fun removalStillTrustsOnlyThePerRowFlag() {
        // The two reads removePack() acts on: what to delete, and what another pack still claims.
        assertThat(database).contains("WHERE m.pack_id = ? AND m.has_full_gif = 1")
        assertThat(database).contains("WHERE pack_id != ? AND has_full_gif = 1")
        // The claim is what the removal path is allowed to consult — not the file system.
        val removePack = database.substringAfter("suspend fun removePack(")
            .substringBefore("\n    }")
        assertThat(removePack).contains("has_full_gif = 1")
        assertThat(removePack).doesNotContain("File(")
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun readSource(relative: String): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys", relative)
        check(file.isFile) {
            "${file.path} not found — drift test must run with the project root as CWD."
        }
        return file.readText()
    }

    /** Drops comment-only lines, so a documented claim cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines()
            .filterNot { line ->
                val t = line.trim()
                t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
            }
            .joinToString("\n")
}
