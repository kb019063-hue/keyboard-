package tribixbite.cleverkeys.gif

/**
 * What a snapshot restore drops, and which media therefore lose their owner (round 85).
 *
 * A replacement snapshot restores the **whole GIF database** from its `database.db`. That is what
 * makes a restore a rollback: any pack installed *after* the snapshot was taken has no rows in it, so
 * the restore removes that pack from the library — its memberships, its gifs rows, its
 * `installed_packs` entry — while the pack's thumbnails and animations stay in the shared media
 * directory.
 *
 * Nothing refers to those files afterwards, and nothing scans for them: `removePack` acts on rows,
 * `GifVacuumPolicy` is database-only, and the snapshot sweep only touches the cache. They are the
 * round-81 class ("media no claim covers") reached through the recovery path, and the pack that owned
 * them is no longer even listed, so the user cannot remove it to get them back.
 *
 * The rule kept here is the cautious one: an id loses its media only when the *restored* database has
 * no `gifs` row for it at all. Two packs usually share ids, and a restore keeps every pack the
 * snapshot knows about, so an id any surviving row still names is never touched.
 *
 * Pure, so both halves of the decision are unit-tested ([GifSnapshotOrphansTest]); the queries are
 * `GifDatabase.getInstalledPacks` / `packGifIds` / `existingGifIds`, and the deletion is the ordinary
 * [GifAssetManager.removeThumbnails].
 */
internal object GifSnapshotOrphans {

    /** Packs the restore removes: present before it, absent from the restored database. */
    fun vanishedPacks(
        installedBefore: Collection<String>,
        installedAfter: Set<String>,
    ): Set<String> = installedBefore.filterNot { it in installedAfter }.toSet()

    /**
     * The ids whose media only the vanished packs still held.
     *
     * @param vanishedGifIds every GIF id the vanished packs had a membership for
     * @param survivingGifIds the ids the restored database still has a `gifs` row for
     */
    fun orphanedMediaIds(
        vanishedGifIds: Collection<Long>,
        survivingGifIds: Set<Long>,
    ): List<Long> = vanishedGifIds.distinct().filterNot { it in survivingGifIds }
}
