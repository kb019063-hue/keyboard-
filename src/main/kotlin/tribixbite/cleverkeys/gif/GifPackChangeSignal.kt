package tribixbite.cleverkeys.gif

/**
 * In-process "the installed GIF packs changed" signal.
 *
 * The GIF pane loads its tiles once, on open, from `GifDatabase`. Pack import and removal happen
 * on the Settings side of the same process (`GifPackManager` → `GifDatabase.removePack`), which
 * deletes the rows *and* the thumbnail/full files — but nothing told the live grid. So removing a
 * pack while its category was on screen (the IME keeps its view around; it is only hidden while
 * Settings is in front) left the removed pack's tiles in the grid: they rendered with their files
 * already gone, and tapping one went down `GifInsertPolicy` with `hasLocalMedia = false` — a URL
 * text commit, or "GIF media unavailable" — for a tile the user could still see. A freshly
 * installed pack was invisible the same way until the pane was reopened.
 *
 * Deliberately free of Android types — including `android.util.Log`, which is a throwing stub in
 * the pure-JVM test runner — so the whole contract (registration, snapshot publish, isolation
 * between listeners) is testable: [GifPackChangeSignalTest]. Failures are reported to the caller
 * as a count instead, and `GifPackManager` logs them where a Log is safe.
 *
 * Threading: [subscribe]/[unsubscribe] are meant for the main thread (the grid subscribes in its
 * `init` and unsubscribes in `destroy`); [publish] is called from `GifPackManager`, which runs on
 * `Dispatchers.IO`, so every listener must marshal to its own thread before touching UI state
 * (`GifGridManager` hops to its main-confined scope, which is also where its load gate lives).
 */
object GifPackChangeSignal {

    private val lock = Any()
    private val listeners = ArrayList<() -> Unit>(2)

    /**
     * Register [listener] and return its unregister handle.
     *
     * The handle is idempotent and removes *every* registration of that callback instance, so a
     * missed double-subscribe cannot leave the same callback firing twice after a close.
     */
    fun subscribe(listener: () -> Unit): () -> Unit {
        synchronized(lock) { listeners.add(listener) }
        var released = false
        return {
            if (!released) {
                released = true
                synchronized(lock) { listeners.removeAll { it === listener } }
            }
        }
    }

    /**
     * Notify every current listener.
     *
     * Publishes over a snapshot, so a listener that unsubscribes (or subscribes) while it runs
     * neither skips a sibling nor gets called twice. A throwing listener is isolated — one broken
     * consumer must not abort a pack removal half-way through its file cleanup — and counted, so
     * the publisher can say so in its own log instead of losing it.
     *
     * @return how many listeners threw
     */
    fun publish(): Int {
        val snapshot = synchronized(lock) { listeners.toList() }
        var failures = 0
        for (listener in snapshot) {
            try {
                listener()
            } catch (t: Throwable) {
                failures++
                lastFailure = t
            }
        }
        return failures
    }

    /** The most recent listener exception — publish never rethrows, so this is where it goes. */
    @Volatile
    var lastFailure: Throwable? = null
        private set

    /** Number of registered listeners — for tests and leak assertions. */
    fun listenerCount(): Int = synchronized(lock) { listeners.size }

    /** Drop every registration — tests only; production code holds and calls its own handle. */
    fun reset() {
        synchronized(lock) { listeners.clear() }
        lastFailure = null
    }
}
