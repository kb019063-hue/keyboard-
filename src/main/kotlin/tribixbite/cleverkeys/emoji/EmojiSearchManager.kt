package tribixbite.cleverkeys

import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView

/**
 * Manages emoji search with a visible EditText input field.
 *
 * #41 v4: Complete redesign with proper search UI:
 * - Visible EditText for search input (user sees what they type)
 * - Clear button (X) to reset search
 * - "No results" message when search returns empty
 * - Focus-based routing (typing goes to EditText only when focused)
 * - Auto-detect word before cursor for initial query
 *
 * @since v1.2.10
 */
class EmojiSearchManager {

    private var searchInput: EditText? = null
    private var clearButton: ImageButton? = null
    private var closeButton: ImageButton? = null
    private var noResultsView: TextView? = null
    private var emojiGrid: EmojiGridView? = null
    private var groupButtonsBar: EmojiGroupButtonsBar? = null

    private var isInitialized = false
    private var textWatcher: TextWatcher? = null

    /**
     * True while this manager changes the field itself, so the watcher does not treat it as typing.
     *
     * The watcher is the *typing* path: it runs the search for what the user wrote. The manager also
     * clears the field for its own reasons — the pane closing, a category tap, the clear button —
     * and every one of those used to run the watcher anyway, i.e. a full grid population (a group
     * filter over every cell, with a glyph probe per emoji not already cached, an adapter update and
     * a results report) for text the user never typed:
     *
     *  - **on close**, right before [releasePaneViews] drops the whole tree: pure waste, on the main
     *    thread, in the frame that hands the keyboard back;
     *  - **on the clear button**, via [clearSearch], which then restored browsing *again* explicitly
     *    — two populations per tap;
     *  - **on a category tap**, where the browse entry the clear painted was overwritten by the
     *    chosen group in the very next statement.
     */
    private var updatingFieldSilently = false

    // #41 v5: Simple flag like ClipboardManager.searchMode - set true when pane open
    private var searchActive = false

    // Callback to close emoji pane and return to keyboard
    private var onCloseCallback: (() -> Unit)? = null
    private var onBrowseCallback: (() -> Unit)? = null

    /**
     * Initialize the search manager with views from the emoji pane.
     * Call this when the emoji pane is inflated.
     */
    fun initialize(emojiPane: ViewGroup) {
        searchInput = emojiPane.findViewById(R.id.emoji_search_input)
        clearButton = emojiPane.findViewById(R.id.emoji_search_clear)
        closeButton = emojiPane.findViewById(R.id.emoji_close_button)
        noResultsView = emojiPane.findViewById(R.id.emoji_no_results)
        emojiGrid = emojiPane.findViewById(R.id.emoji_grid)
        groupButtonsBar = emojiPane.findViewById(R.id.emoji_group_buttons)

        // The empty state is decided from the LANDING, not from the keystroke (see
        // EmojiEmptyStatePolicy): the grid re-filters itself when EmojiCompat's font settles, and a
        // zero-hit search can become a populated grid without another keystroke.
        emojiGrid?.onResultsChanged = ::onGridResultsLanded

        setupTextWatcher()
        setupClearButton()
        setupCloseButton()

        isInitialized = true
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "EmojiSearchManager initialized")
    }

    /**
     * Set callback to close emoji pane and return to keyboard.
     */
    fun setOnCloseCallback(callback: () -> Unit) {
        onCloseCallback = callback
    }

    /** Called when the user picks a category: they are browsing the grid, not typing a search. */
    fun setOnBrowseCallback(callback: () -> Unit) {
        onBrowseCallback = callback
    }

    /**
     * Set up text change listener for search input.
     */
    private fun setupTextWatcher() {
        textWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                // The manager's own clears must not repopulate the grid — see [setQuerySilently].
                if (updatingFieldSilently) return
                val query = s?.toString() ?: ""
                onSearchQueryChanged(query)
            }
        }
        searchInput?.addTextChangedListener(textWatcher)
    }

    /**
     * Set up clear button click listener.
     */
    private fun setupClearButton() {
        clearButton?.setOnClickListener {
            clearSearch()
        }
    }

    /**
     * Set up close button to dismiss emoji pane.
     */
    private fun setupCloseButton() {
        closeButton?.setOnClickListener {
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Close button clicked")
            onCloseCallback?.invoke()
        }
    }

    /**
     * Handle search query changes.
     */
    private fun onSearchQueryChanged(query: String) {
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Search query changed: '$query'")

        // Show/hide clear button
        clearButton?.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE

        if (query.isBlank()) {
            // Empty query - back to browsing: recents when there is history, else the first group
            // (an empty recents grid is a blank pane with no explanation - see
            // EmojiBrowseEntryPolicy).
            showGrid()
            emojiGrid?.showBrowseEntry()
        } else {
            // Perform search. The grid reports the landed count back through [onGridResultsLanded]
            // — including on its own EmojiCompat re-filter — so there is no decision to make here
            // from this keystroke's result.
            emojiGrid?.searchEmojis(query)
        }
    }

    /**
     * The grid landed a population: decide the message from it.
     *
     * Called for a search, a category tap and the EmojiCompat re-filter alike, so a message that
     * went up while the font was still loading comes down as soon as the results are drawable.
     */
    private fun onGridResultsLanded(query: String?, count: Int) {
        // The policy only answers true for a real query with nothing behind it, so the message can
        // always name one.
        if (query != null && EmojiEmptyStatePolicy.showsNoResults(query, count)) {
            showNoResults(query)
        } else {
            showGrid()
        }
    }

    /**
     * Show the emoji grid, hide no results message.
     */
    private fun showGrid() {
        emojiGrid?.visibility = View.VISIBLE
        noResultsView?.visibility = View.GONE
    }

    /**
     * Show "no results" message, hide emoji grid.
     */
    private fun showNoResults(query: String) {
        emojiGrid?.visibility = View.GONE
        noResultsView?.let { it.text = it.context.getString(R.string.emoji_no_results_query, query) }
        noResultsView?.visibility = View.VISIBLE
    }

    /**
     * Put [text] in the field WITHOUT running the typing path ([onSearchQueryChanged]).
     *
     * For the manager's own clears — a close, a category tap, the clear button — where the paint
     * that follows (or the teardown that follows) is the one that should run, not a search on text
     * nobody typed. The typed paths ([appendToSearch], [backspaceSearch], [replaceSearchText],
     * opening the pane with a pre-filled query) keep using `setText`, because for them the watcher
     * *is* the point.
     */
    private fun setQuerySilently(text: String) {
        val input = searchInput ?: return
        updatingFieldSilently = true
        try {
            input.setText(text)
            input.setSelection(input.text?.length ?: 0)
        } finally {
            updatingFieldSilently = false
        }
    }

    /**
     * Clear the search and reset to default state.
     */
    fun clearSearch() {
        // Silent: the restore below is the paint this path wants, and letting the watcher run it
        // meant populating the grid twice per tap.
        setQuerySilently("")
        searchInput?.clearFocus()
        clearButton?.visibility = View.GONE
        showGrid()
        emojiGrid?.showBrowseEntry()
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Search cleared")
    }

    /**
     * Called when emoji pane is opened.
     * Optionally pre-fills search with detected word before cursor.
     * #41 v5: Sets searchActive flag for routing
     */
    fun onPaneOpened(initialQuery: String? = null) {
        if (!isInitialized) {
            Log.w(TAG, "onPaneOpened called before initialization")
            return
        }

        // #41 v6: Activate search routing (like ClipboardManager.searchMode)
        searchActive = true
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Search active = true, searchInput=$searchInput")

        // Reset state
        showGrid()
        noResultsView?.visibility = View.GONE

        // #41 v7: ALWAYS focus search input when pane opens so typing goes there
        searchInput?.requestFocus()

        if (!initialQuery.isNullOrBlank()) {
            // Pre-fill search with detected word
            searchInput?.setText(initialQuery)
            searchInput?.setSelection(initialQuery.length)
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Pane opened with initial query: '$initialQuery'")
        } else {
            // No initial query - show last used emojis (silent: the browse entry below is the paint)
            setQuerySilently("")
            clearButton?.visibility = View.GONE
            emojiGrid?.showBrowseEntry()
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Pane opened (no initial query)")
        }
    }

    /**
     * Called when emoji pane is closed.
     * #41 v5: Clears searchActive flag for routing
     */
    fun onPaneClosed() {
        // #41 v5: Deactivate search routing (like ClipboardManager.searchMode)
        searchActive = false
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Search active = false")

        // Clear search state when pane closes, then let go of the pane's views: the pane is about
        // to be removed from the container, and this manager outlives it. The clear is SILENT: a
        // watcher-driven one repopulated the grid (a group filter plus glyph probes) in the same
        // frame that throws it away.
        setQuerySilently("")
        searchInput?.clearFocus()
        clearButton?.visibility = View.GONE
        showGrid()
        releasePaneViews()
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Pane closed, search reset")
    }

    /**
     * Called when a category button is tapped.
     * Clears the search to show the selected category.
     */
    fun onCategorySelected() {
        onBrowseCallback?.invoke()
        if (searchInput?.text?.isNotEmpty() == true) {
            // Silent: the category the user tapped paints in the very next statement, so a
            // watcher-driven browse entry here was a full grid filter that nobody ever saw.
            setQuerySilently("")
            clearButton?.visibility = View.GONE
            showGrid()
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Category selected, search cleared")
        }
    }

    /**
     * Called when an emoji is selected from the grid.
     * #41 v8: Temporarily deactivates search routing so emoji is inserted into app, not search bar.
     * Must be called BEFORE the emoji key_up event is processed.
     */
    fun onEmojiSelected() {
        // Deactivate routing so the emoji goes to InputConnection, not search
        searchActive = false
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Emoji selected, searchActive temporarily disabled")
    }

    /**
     * Called after emoji selection to re-enable search routing.
     * #41 v8: Re-activates search routing after emoji is inserted.
     */
    fun onEmojiInserted() {
        // Re-enable routing for continued searching
        if (isInitialized) {
            searchActive = true
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Emoji inserted, searchActive re-enabled")
        }
    }

    /**
     * Check if emoji search is active.
     * Used to determine if keyboard input should be routed to search.
     * #41 v6: Simple flag like ClipboardManager.searchMode
     */
    fun isEmojiPaneOpen(): Boolean {
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "isEmojiPaneOpen() called, searchActive=$searchActive")
        return searchActive
    }

    /**
     * Append text to the search query.
     * Called from KeyEventHandler when emoji pane is open.
     * This programmatically updates the EditText since IME can't type into its own views.
     */
    fun appendToSearch(text: String) {
        val input = searchInput ?: return
        val current = input.text?.toString() ?: ""
        val newText = current + text
        input.setText(newText)
        input.setSelection(newText.length)
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Appended to search: '$text' -> '$newText'")
    }

    /**
     * Handle backspace in search.
     * Called from KeyEventHandler when emoji pane is open.
     */
    fun backspaceSearch() {
        val input = searchInput ?: return
        val current = input.text?.toString() ?: ""
        if (current.isNotEmpty()) {
            val newText = InlineFieldState.withoutLastCharacter(current)
            input.setText(newText)
            input.setSelection(newText.length)
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "Backspace in search: '$current' -> '$newText'")
        }
    }

    /**
     * The search field's text for swipe typing (an append-only field: caret at the end), or
     * null without a field. The session is the view's identity.
     */
    fun searchFieldState(): InlineFieldState? {
        val input = searchInput ?: return null
        return InlineFieldState.appendOnly(
            input.text?.toString() ?: "", System.identityHashCode(input).toLong()
        )
    }

    /**
     * Replace [start, end) of the query with [text] (the range must end at the query's end —
     * the field only ever edits there). setText + setSelection like [appendToSearch], so the
     * text watcher re-runs the search. False when there is no field or the range is invalid.
     */
    fun replaceSearchText(start: Int, end: Int, text: String): Boolean {
        val input = searchInput ?: return false
        val newText = InlineFieldState.appendOnlyReplace(
            input.text?.toString() ?: "", start, end, text
        ) ?: return false
        input.setText(newText)
        input.setSelection(newText.length)
        return true
    }

    /**
     * Request focus on search input.
     */
    fun focusSearch() {
        searchInput?.requestFocus()
    }

    /**
     * Clear focus from search input.
     */
    fun unfocusSearch() {
        searchInput?.clearFocus()
    }

    /**
     * Extracts the word immediately before cursor (for auto-detecting search query).
     */
    fun extractWordBeforeCursor(textBeforeCursor: CharSequence?): String? {
        if (textBeforeCursor.isNullOrEmpty()) return null

        val text = textBeforeCursor.toString()

        // If ends with space or symbol, no word to extract
        val lastChar = text.lastOrNull() ?: return null
        if (lastChar.isWhitespace() || !lastChar.isLetterOrDigit()) return null

        // Find the start of the last word
        var wordStart = text.length - 1
        while (wordStart > 0 && text[wordStart - 1].isLetterOrDigit()) {
            wordStart--
        }

        val word = text.substring(wordStart)
        return if (word.isNotBlank()) word else null
    }

    /**
     * Drop every view reference this manager holds.
     *
     * This manager is a service-lifetime singleton (#41 v5: it persists across
     * `onStartInputView`), but the pane it binds to is inflated fresh on every open and removed on
     * every close. Nothing used to release them, so closing the pane left the singleton holding its
     * whole detached tree — the grid and its adapter, the search field, the buttons, the
     * no-results view — until the pane was opened again or the process died, and left
     * [isInitialized] claiming a pane that no longer exists (so [onEmojiInserted] could re-enable
     * search routing onto a field that is not on screen).
     *
     * The next [initialize] re-binds everything, so this is safe on every close.
     */
    private fun releasePaneViews() {
        emojiGrid?.onResultsChanged = null
        textWatcher?.let { watcher -> searchInput?.removeTextChangedListener(watcher) }
        textWatcher = null
        searchInput = null
        clearButton = null
        closeButton = null
        noResultsView = null
        emojiGrid = null
        groupButtonsBar = null
        isInitialized = false
    }

    /**
     * Clean up resources. Called when the IME itself is torn down; a pane close only needs
     * [releasePaneViews] (via [onPaneClosed]).
     */
    fun cleanup() {
        releasePaneViews()
        onCloseCallback = null
        onBrowseCallback = null
        searchActive = false
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TAG, "EmojiSearchManager cleaned up")
    }

    companion object {
        private const val TAG = "EmojiSearchManager"
    }
}
