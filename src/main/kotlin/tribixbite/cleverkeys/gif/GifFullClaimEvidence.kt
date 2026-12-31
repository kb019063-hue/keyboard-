package tribixbite.cleverkeys.gif

/**
 * Deciding when a stored "this pack ships the animation" claim is provably wrong (round 80).
 *
 * Before round 76, `gif_pack_membership.has_full_gif` was written pack-wide: a pack shipping five
 * animations for two hundred GIFs claimed all two hundred. Round 76 fixed the writer, so a pack
 * imported since then carries the truth. The rows written *before* still lie, and they are what
 * `removePack` consults when it decides whether an animation file may be deleted:
 *
 * ```sql
 * -- spare the file when another installed pack claims it
 * WHERE pack_id != ? AND has_full_gif = 1
 * ```
 *
 * So removing the pack that really shipped GIF 100's animation while an over-claiming pack is still
 * installed spares the file — and nothing reclaims it later, because that pack's claim protects it
 * forever. The leak is exactly the one round 76 documented; what could not be healed then is now
 * decidable, from evidence the device already has.
 *
 * **The evidence.** A pack that ships an animation for a GIF writes that file during its own import:
 * `importFullGifs` stages it and renames it into place, so the file's modification time is the
 * import's — never the pack's *installedAt* or earlier. Therefore a claim whose animation file is
 * older than the claiming pack's install **cannot** have been shipped by that pack. Two further
 * cases are known: a claim with no file behind it at all, and a claim on a pack whose `installed_at`
 * is missing (`0`, older databases) or a file whose mtime is unreadable (`0`) — those are unknown,
 * not false, and are left alone.
 *
 * The margin is deliberate. `installed_at` is written inside the import transaction, before the
 * media copy, so a genuine file is always *newer*; [MIN_GAP_MS] makes the rule insensitive to
 * clock granularity and to a copy that starts within the same second as the row.
 *
 * The rule only ever **clears** a claim, never deletes a file: the file is reclaimed by the ordinary
 * orphan logic of the *next* removal once no installed pack claims it any more. That ordering is why
 * this is safe to run before any pack removal — it can only turn "kept forever" into "reclaimable
 * when it becomes orphaned", never into "deleted while an installed pack still ships it".
 */
internal object GifFullClaimEvidence {

    /** How much older than the install the file must be before the claim is called false. */
    const val MIN_GAP_MS = 60_000L

    /**
     * @param fileExists whether the animation file for this GIF is on disk
     * @param fileModifiedAt its modification time, or `0` when unknown
     * @param packInstalledAt the claiming pack's `installed_at`, or `0` when unknown
     */
    fun isProvablyFalse(fileExists: Boolean, fileModifiedAt: Long, packInstalledAt: Long): Boolean {
        // A claimed animation that is not on disk is not this pack's: there is nothing to protect.
        if (!fileExists) return true
        // Unknown evidence is not evidence: keep the claim and keep the file.
        if (fileModifiedAt <= 0L || packInstalledAt <= 0L) return false
        return fileModifiedAt < packInstalledAt - MIN_GAP_MS
    }
}
