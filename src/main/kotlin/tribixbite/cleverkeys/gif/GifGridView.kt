package tribixbite.cleverkeys.gif

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.ImageLoader
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.size.Scale
import kotlinx.coroutines.*
import java.io.File

/**
 * Manages a RecyclerView-based GIF grid with Coil image loading and pagination.
 *
 * Replaces the legacy GridView+BaseAdapter approach with RecyclerView+ViewHolder
 * for better view recycling in the memory-constrained IME context.
 *
 * Pagination: 100 items per page (same as clipboard). When total items exceed
 * ITEMS_PER_PAGE, the onPaginationChanged callback fires with page info for
 * the UI to show prev/next controls.
 *
 * Coil handles:
 * - Async thumbnail loading from files
 * - Memory + disk caching with configurable limits
 * - Automatic cancellation on view recycling
 */
class GifGridManager(
    private val context: Context,
    private val recyclerView: RecyclerView,
    private val columns: Int = 3
) {
    private var gifList: List<Gif> = emptyList()
    private var currentCategory: GifCategory = GifCategory.RECENTLY_USED
    private var currentSearchQuery: String = ""
    private var currentPage: Int = 0

    /**
     * Item totals and pager validity for the view on screen. The total is tagged with the view it
     * was published for, so a chip tap or a new query cannot leave the arrows acting on the
     * previous view's count — see [GifPagingState].
     */
    private val paging = GifPagingState(ITEMS_PER_PAGE)

    private val assetManager = GifAssetManager.getInstance(context)
    private val database = GifDatabase.getInstance(context)
    private val adapter = GifRecyclerAdapter()

    // Audit E-1: an uncaught exception in a root coroutine of this scope reaches the default
    // handler and KILLS THE IME PROCESS (the recordGifUsage upsert crash rode exactly this
    // path on API 24-28). Grid work is best-effort UI plumbing — log and survive.
    private val crashGuard = CoroutineExceptionHandler { _, t ->
        android.util.Log.e("GifGridManager", "GIF grid coroutine failed", t)
    }
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob() + crashGuard)
    private var searchJob: Job? = null

    /**
     * The grid load in flight. Starting another load cancels this one, but a query already inside
     * [GifDatabase]'s `withContext(Dispatchers.IO)` keeps running — see [loadGate].
     */
    private var loadJob: Job? = null

    /**
     * Last-request-wins for the grid's loads. Cancelling [loadJob] does not stop a query that is
     * already on the IO dispatcher, so without this the *slower* of two loads would paint last:
     * tapping "All" right after "Recently used" could leave All's larger result under the newer
     * chip, and a page step finishing late could paint page n of the previous category.
     */
    private val loadGate = GifGridLoadGate()

    /**
     * Unregister handle for [GifPackChangeSignal] — released in [destroy], so a closed grid is not
     * kept alive by the signal (and a publish aimed at it is not a no-op reload of a dead view).
     */
    private var unsubscribePackChanges: (() -> Unit)? = null

    /** Coil image loader with IME-friendly memory limits.
     * Default Coil cache is 25% of available RAM (~200-300MB on modern phones).
     * Cap at 32MB — Coil caches uncompressed ARGB_8888 bitmaps (~160KB at 200px),
     * so 32MB holds ~200 images — enough for two 100-item pages. Prevents IME
     * from bloating to 500MB+. */
    private val imageLoader: ImageLoader = ImageLoader.Builder(context)
        .memoryCache {
            MemoryCache.Builder(context)
                .maxSizeBytes(32 * 1024 * 1024) // 32 MB cap (vs ~250MB default)
                .build()
        }
        .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
        .diskCachePolicy(coil.request.CachePolicy.DISABLED) // Files already on disk
        .crossfade(false) // Minimize animation overhead in IME
        .build()

    /** Callback for GIF selection (tap). */
    var onGifSelected: ((Gif) -> Unit)? = null

    /** Callback for long-press preview. */
    var onGifLongPress: ((Gif, View) -> Unit)? = null

    /**
     * Pagination state callback.
     * @param needsPagination true if total items exceed ITEMS_PER_PAGE
     * @param currentPage 1-indexed page number
     * @param totalPages total number of pages
     */
    var onPaginationChanged: ((needsPagination: Boolean, currentPage: Int, totalPages: Int) -> Unit)? = null

    /**
     * Audit E-5: fired on the MAIN thread every time an async search (or category) load actually
     * lands, with the query it belongs to and the size of the result set behind it (a category's
     * total, a search's hit count — never the current page's size). The "No results" indicator
     * must key off this: asking the grid for its count synchronously after [search] returns (search
     * debounces, then queries on IO) reads the PREVIOUS list, so the indicator was always one query
     * stale and effectively never showed. See [GifEmptyStatePolicy] for why the category landings
     * had to report too, and for what the count is allowed to be.
     */
    var onResultsChanged: ((query: String, count: Int) -> Unit)? = null

    init {
        recyclerView.layoutManager = GridLayoutManager(context, columns)
        recyclerView.adapter = adapter
        recyclerView.setHasFixedSize(true)
        recyclerView.itemAnimator = null // No animations for perf

        // Load recently used on init, fall back to "All" if empty. Through the gate, so a chip
        // tapped while this is still in flight is not repainted by it.
        loadJob = scope.launch { loadDefaultView(loadGate.begin()) }

        // Pack import/removal happens in Settings, in this same process, and deletes the rows and
        // files behind tiles that are still on screen. Re-read what is displayed when it does.
        unsubscribePackChanges = GifPackChangeSignal.subscribe { refreshAfterPackChange() }
    }

    /**
     * A pack was installed or removed while this grid was on screen.
     *
     * The visible set changed underneath [gifList]: a removed pack's tiles would keep their now
     * missing thumbnails and stay tappable (the tap then falls back to a URL commit or "media
     * unavailable"), and an installed pack would stay invisible until the pane was reopened. Both
     * entry points re-read from page 1 and refresh the counts the removal changed — a stale total
     * would otherwise keep pagination offering a page that no longer exists (both entry points
     * void the old total through [GifPagingState.viewChanged] before they load).
     *
     * [GifPackChangeSignal.publish] can arrive on Settings' IO thread, and [loadGate] (plus every
     * other piece of grid state) is main-confined, so the work hops onto [scope] first.
     */
    private fun refreshAfterPackChange() {
        scope.launch {
            currentPage = 0
            if (currentSearchQuery.isNotBlank()) {
                // Re-runs the real search path, which owns its count and empty-state reporting.
                search(currentSearchQuery)
            } else {
                // Takes a fresh gate token and page 0, and re-reads the category count.
                setCategory(currentCategory)
            }
        }
    }

    /**
     * Recently-used view, falling back to "All" when there is no usage history yet.
     *
     * Audit E-4: the fallback must also MOVE [currentCategory] to ALL — the old init left
     * it at RECENTLY_USED while displaying the All list, so the next-page reload fetched
     * recently-used (empty on a fresh install) and blanked the grid.
     */
    private suspend fun loadDefaultView(token: Int) {
        currentCategory = GifCategory.RECENTLY_USED
        loadCategory(GifCategory.RECENTLY_USED, token)
        if (gifList.isEmpty() && loadGate.isCurrent(token)) {
            // No usage history yet — show all available GIFs
            currentCategory = GifCategory.ALL
            loadCategory(GifCategory.ALL, token)
        }
        // Announce the landING category, not the one that was asked for. loadDefaultView is also
        // what a cleared search restores, so the category bar has no other reliably-timed signal
        // that the grid moved to ALL on a fresh install. (2026-11-21, `gif`/look pass.)
        if (loadGate.isCurrent(token)) notifyPagination()
    }

    /**
     * Load GIFs for a specific category.
     */
    fun setCategory(category: GifCategory) {
        currentCategory = category
        currentSearchQuery = ""
        currentPage = 0
        searchJob?.cancel() // a pending debounced search must not overwrite the category view
        // A new view: the previous view's total no longer describes what the arrows would act on.
        // Announce immediately, so the pager hides (and its arrows go inert) while this category
        // loads instead of offering a page step against the old count.
        paging.viewChanged()
        notifyPagination()
        launchCategoryLoad(category)
    }

    /** Start [category]'s load as THE load; an older category/page load may no longer paint. */
    private fun launchCategoryLoad(category: GifCategory) {
        val token = loadGate.begin()
        loadJob?.cancel()
        loadJob = scope.launch { loadCategory(category, token) }
    }

    /**
     * Search GIFs by query.
     */
    // notifyDataSetChanged is correct here: the entire gifList is swapped for a new page/
    // search result set (every item changes), so there is no meaningful granular delta.
    @SuppressLint("NotifyDataSetChanged")
    fun search(query: String) {
        currentSearchQuery = query
        currentPage = 0
        // Every query (a cleared one included) is a new view — same reasoning as [setCategory].
        paging.viewChanged()
        notifyPagination()
        // The caller invokes this on every keystroke with no debounce. Cancel the
        // in-flight search so fast typing doesn't queue N full FTS passes behind
        // one SQLite connection (issue #152), and coalesce keystrokes briefly.
        searchJob?.cancel()
        loadJob?.cancel() // an older category/page load may no longer paint
        searchJob = scope.launch {
            if (query.isBlank()) {
                // Audit E-4: a cleared search restores the DEFAULT view (recent, falling
                // back to All + category tracking) — the old bare recently-used load
                // emptied the grid on any install without usage history. loadDefaultView
                // notifies adapter/pagination itself.
                currentPage = 0
                loadDefaultView(loadGate.begin())
                // No report here: loadDefaultView reports through loadCategory's landing(s), which
                // are gate-checked. This extra call was the one report NOT made by a landing — it
                // ran even when the gate had rejected those paints, i.e. it could describe a view
                // that was no longer on screen, and it passed the page's size rather than the
                // view's (see the search landing below and GifEmptyStatePolicy).
            } else {
                delay(SEARCH_DEBOUNCE_MS) // cancelled by the next keystroke
                // A search supersedes a load already inside the database, so it takes the gate
                // too — the mirror of what [searchJob] does for a pending category view.
                val token = loadGate.begin()
                val page = database.searchGifs(query, ITEMS_PER_PAGE, 0)
                // A partial first page IS the complete result set — skip the
                // second FTS traversal that countSearchResults would run.
                val total = if (page.size < ITEMS_PER_PAGE) page.size
                    else database.countSearchResults(query)
                if (loadGate.isCurrent(token)) {
                    paging.publishTotal(total)
                    gifList = page
                    adapter.notifyDataSetChanged()
                    recyclerView.scrollToPosition(0)
                    notifyPagination()
                    // Audit E-5: report the size of THIS query's result set (main thread here).
                    // `total`, not `gifList.size`: the two differ whenever the hits span more than
                    // one page, and the count is documented as the view's size, never the page's —
                    // the same number `paging` was just given.
                    onResultsChanged?.invoke(query, total)
                }
            }
        }
    }

    /*
     * TOMBSTONE (2026-12-17): `fun getResultCount(): Int = gifList.size` ("Current result count on
     * this page") lived here. Nothing called it — production or test — and it could not have helped
     * anyone who did: it returns the list the adapter is showing, so a caller asking right after
     * [search] returns (before the debounced query lands) reads the PREVIOUS view's count, which is
     * exactly the mistake that made the "No GIFs found" indicator permanently stale (audit E-5).
     * The name invited that call. The landed, gate-checked count arrives through
     * [onResultsChanged]; a view's size for paging lives in [GifPagingState.total]. Do not restore
     * an accessor that answers "how many are there" from the list on screen.
     */

    /**
     * The category actually on screen.
     *
     * Not the same thing as the last one requested: [loadDefaultView] opens on RECENTLY_USED and
     * silently moves to ALL when there is no usage history, so on a fresh install the grid is
     * showing ALL while the caller asked for RECENTLY_USED. The category bar keys its selected
     * state off this, not off what it tapped.
     */
    fun shownCategory(): GifCategory = currentCategory

    /** Navigate to next page. */
    fun nextPage() {
        if (!hasNextPage()) return
        currentPage++
        launchReload()
    }

    /** Navigate to previous page. */
    fun previousPage() {
        if (currentPage <= 0) return
        currentPage--
        launchReload()
    }

    /** Start the page load as THE load; a late one may not paint over a newer category/search. */
    private fun launchReload() {
        val token = loadGate.begin()
        loadJob?.cancel()
        loadJob = scope.launch { reloadCurrentView(token) }
    }

    fun hasNextPage(): Boolean = paging.hasNextPage(currentPage)
    fun hasPreviousPage(): Boolean = currentPage > 0

    // notifyDataSetChanged is correct here: the entire gifList is swapped for a new category
    // page (every item changes), so there is no meaningful granular delta.
    @SuppressLint("NotifyDataSetChanged")
    private suspend fun loadCategory(category: GifCategory, token: Int) {
        val total = database.getCategoryCount(category)
        val gifs = database.getGifsByCategory(category, ITEMS_PER_PAGE, currentPage * ITEMS_PER_PAGE)
        // Superseded while those queries ran: leave the newer load's result on screen.
        if (!loadGate.isCurrent(token)) return
        paging.publishTotal(total)
        gifList = gifs
        withContext(Dispatchers.Main) {
            adapter.notifyDataSetChanged()
            recyclerView.scrollToPosition(0)
            notifyPagination()
            // Every chip tap, page reset, the opening view and its recently-used→all fallback land
            // here — and this used to be the one landing that never reported, so an empty category
            // was a blank grid and a stale "No GIFs found" from an earlier search could sit over a
            // full one. Report the VIEW's size (the category total), never the page's.
            onResultsChanged?.invoke(currentSearchQuery, total)
        }
    }

    /** Reload current view (category or search) at current page offset. */
    // notifyDataSetChanged is correct here: the entire gifList is swapped for a new page
    // (every item changes), so there is no meaningful granular delta.
    @SuppressLint("NotifyDataSetChanged")
    private suspend fun reloadCurrentView(token: Int) {
        val gifs = if (currentSearchQuery.isNotBlank()) {
            database.searchGifs(currentSearchQuery, ITEMS_PER_PAGE, currentPage * ITEMS_PER_PAGE)
        } else {
            database.getGifsByCategory(currentCategory, ITEMS_PER_PAGE, currentPage * ITEMS_PER_PAGE)
        }
        // Superseded while the query ran: a newer category/search owns the grid now.
        if (!loadGate.isCurrent(token)) return
        gifList = gifs
        withContext(Dispatchers.Main) {
            adapter.notifyDataSetChanged()
            recyclerView.scrollToPosition(0)
            notifyPagination()
        }
    }

    private fun notifyPagination() {
        val totalPages = getTotalPages()
        onPaginationChanged?.invoke(
            paging.showsPager(),
            currentPage + 1,  // 1-indexed for display
            totalPages
        )
    }

    private fun getTotalPages(): Int {
        val total = paging.total
        return if (total <= 0) 1
        else (total + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE
    }

    /**
     * Release everything this grid owns: its coroutine scope and its Coil [imageLoader] — a 32 MB
     * memory cache plus the loader's own dispatcher and threads. One pane visit builds one grid, so
     * whoever drops the view must call this, or every visit leaks a loader in a process the system
     * keeps alive for the keyboard. Idempotent.
     */
    fun destroy() {
        unsubscribePackChanges?.invoke()
        unsubscribePackChanges = null
        scope.cancel()
        imageLoader.shutdown()
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  RecyclerView Adapter + ViewHolder
    // ─────────────────────────────────────────────────────────────────────────

    private inner class GifViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val imageView: ImageView = itemView as ImageView

        init {
            itemView.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val gif = gifList.getOrNull(pos) ?: return@setOnClickListener
                usageWriteScope.launch { database.recordGifUsage(gif.id) }
                onGifSelected?.invoke(gif)
            }
            itemView.setOnLongClickListener { v ->
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnLongClickListener false
                val gif = gifList.getOrNull(pos) ?: return@setOnLongClickListener false
                onGifLongPress?.invoke(gif, v)
                true
            }
        }

        fun bind(gif: Gif) {
            // Clear BEFORE the request. `notifyDataSetChanged` (every category, page and reload)
            // re-binds holders in place, so a tile whose thumbnail is missing — or whose request
            // fails — would otherwise keep showing the previous GIF's bitmap. `onViewRecycled`
            // covers the recycled case; this covers the re-bound-in-place one.
            imageView.setImageDrawable(null)

            // No `File.exists()` here. This runs once per bound tile — up to ITEMS_PER_PAGE (100)
            // per paint, again on every scroll-in and on every reload — and `exists()` is a
            // blocking filesystem stat: 100 of them in a frame, on the IME's main thread, is a
            // jank source where the keyboard is the thing the user is typing into. Coil's file
            // fetcher runs on its own IO dispatcher and simply fails for a missing file, leaving
            // the target cleared — exactly what the explicit check produced, off the main thread.
            val request = ImageRequest.Builder(context)
                .data(File(context.filesDir, gif.getThumbnailPath()))
                .target(imageView)
                .scale(Scale.FILL)
                .size(THUMB_SIZE_PX)
                .build()
            imageLoader.enqueue(request)
        }
    }

    private inner class GifRecyclerAdapter : RecyclerView.Adapter<GifViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GifViewHolder {
            val imageView = ImageView(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    squareCellPx(parent)
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                // CENTER_CROP with a fixed width means the height must follow the width, or the
                // cell crops unevenly. Do not set adjustViewBounds: it makes the ImageView
                // re-derive its own bounds from the drawable and fights the fixed cell.
                val pad = GifGridGeometry.dpToPx(2, parent.context.resources.displayMetrics.density)
                setPadding(pad, pad, pad, pad)
            }
            return GifViewHolder(imageView)
        }

        override fun onBindViewHolder(holder: GifViewHolder, position: Int) {
            gifList.getOrNull(position)?.let { holder.bind(it) }
        }

        override fun getItemCount(): Int = gifList.size

        override fun onViewRecycled(holder: GifViewHolder) {
            // Coil cancels requests automatically on target reuse,
            // but clear drawable to free memory immediately
            holder.imageView.setImageDrawable(null)
        }
    }

    /**
     * Side of one grid cell, in pixels: the pane's width divided into [columns] equal cells.
     *
     * 2026-11-21 (`gif`/look pass): the cell height was the literal `dpToPx(80)` while only the
     * COLUMN COUNT is configurable (`gif_thumbnail_columns`, 2..5 — `Defaults.GIF_THUMBNAIL_COLUMNS`
     * is 3). On a 392dp-wide pane that made one cell 194x80dp at two columns and 78x80dp at five:
     * a 2.4x swing in aspect ratio, so the same thumbnail was cropped hard through its sides at two
     * columns and nearly square at five. A square cell whose side comes from the width keeps every
     * cell the same shape at every column count, which is what the colour-coded emotion packs and
     * the Coil `Scale.FILL` request both assume.
     *
     * The width is read from the RecyclerView rather than the screen: the pane is the keyboard's
     * width, which is not the same thing on a split or floating layout.
     */
    private fun squareCellPx(parent: ViewGroup): Int {
        val usable = (parent.width - parent.paddingLeft - parent.paddingRight)
            .takeIf { it > 0 }
            // Before the first layout pass the width is 0. Fall back to a third of the screen,
            // which is the default column count and corrects itself on the first rebind.
            ?: (parent.context.resources.displayMetrics.widthPixels / columns)
        return GifGridGeometry.cellSizePx(usable, 0, columns, parent.context.resources.displayMetrics.density)
    }

    companion object {
        /** Items per page — matches clipboard pagination (100 items). */
        const val ITEMS_PER_PAGE = 100

        /**
         * Keystroke coalescing window for search-as-you-type (issue #152).
         *
         * Raised from 150 ms on 2026-11-21 (`gif`/tool pass). 150 ms is shorter than the gap
         * between keystrokes for anyone typing at a normal pace, so it coalesced nothing: at
         * 250 ms per character every single keystroke started its own FTS5 MATCH over the pack
         * index plus a 100-row read, on the IME's one SQLite connection, while the user was
         * typing into the keyboard. `searchJob.cancel()` only drops the coroutine; it does not
         * interrupt a query already inside SQLite, so the discarded passes still cost a full
         * traversal each. 300 ms is the value `DictionaryManagerActivity` already uses for the
         * same job, and it lets a whole short word settle into one pass.
         */
        private const val SEARCH_DEBOUNCE_MS = 300L

        /** Thumbnail decode target size (px). Keeps Coil memory low. */
        private const val THUMB_SIZE_PX = 200

        /**
         * Usage writes must outlive the pane. A tap runs `onGifSelected`, which closes the GIF pane
         * in the same frame, and closing it now calls [destroy] — cancelling the grid's scope — so a
         * write launched there would be dropped and the GIF would never reach Recently used (the
         * default view, and what `loadDefaultView` falls back from). It is one upsert; it belongs
         * to no view, so it gets a scope of its own.
         */
        private val usageWriteScope: CoroutineScope = run {
            // Same reasoning as the grid's own crashGuard: an uncaught throw in a root coroutine
            // reaches the default handler and KILLS THE IME PROCESS (the recordGifUsage upsert
            // crashed exactly this way on API 24-28). Detaching the write must not drop the guard.
            val guard = CoroutineExceptionHandler { _, t ->
                android.util.Log.e("GifGridManager", "GIF usage write failed", t)
            }
            CoroutineScope(SupervisorJob() + Dispatchers.IO + guard)
        }

    }
}
