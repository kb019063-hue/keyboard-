package tribixbite.cleverkeys

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.app.AlertDialog
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Resources
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.FrameLayout
import android.widget.LinearLayout
import tribixbite.cleverkeys.minimize.KeyboardMinimizer
import tribixbite.cleverkeys.minimize.MinimizedKeyboardView
import tribixbite.cleverkeys.minimize.MinimizedStyle
import tribixbite.cleverkeys.ml.SwipeMLData

/**
 * Main InputMethodService implementation for Unexpected Keyboard.
 *
 * This class serves as the central coordinator for the keyboard, managing:
 * - **View Lifecycle**: Creates and manages keyboard views, content panes (emoji/clipboard), and input views
 * - **Layout Management**: Delegates to [LayoutManager] for keyboard layout loading and switching
 * - **Input Processing**: Coordinates with [KeyEventHandler] for key events and text input
 * - **Prediction System**: Manages swipe typing and tap prediction via [PredictionCoordinator]
 * - **Configuration**: Maintains keyboard settings through [ConfigurationManager]
 * - **Clipboard**: Handles clipboard history via [ClipboardManager]
 * - **Suggestions**: Displays word predictions through [SuggestionBar] and [SuggestionHandler]
 *
 * ## Architecture
 * The class has undergone extensive refactoring (v1.32.341-v1.32.412) to extract concerns into
 * specialized helper classes. This improves maintainability while keeping the InputMethodService
 * lifecycle methods (onCreate, onCreateInputView, onStartInputView, etc.) in this class.
 *
 * ## Prediction Strategy
 * All predictions wait for gesture completion to avoid premature suggestions — a partial trace
 * is not evidence about the intended word, and decoding one produces suggestions the user never
 * asked for.
 *
 * ## Key Lifecycle Methods
 * - [onCreate]: Initialize managers and load configuration
 * - [onCreateInputView]: Create keyboard view and UI components
 * - [onStartInputView]: Configure keyboard for current input field (restarting={true/false})
 * - [onFinishInputView]: Clean up when keyboard is hidden
 * - [onDestroy]: Release resources and unregister listeners
 *
 * @since v1.0 (migrated to Kotlin in v1.32.884)
 */
class CleverKeysService : InputMethodService(),
    SharedPreferences.OnSharedPreferenceChangeListener,
    SuggestionBar.OnSuggestionSelectedListener,
    ConfigChangeListener {

    // Unified prediction strategy: all predictions wait for gesture completion, so a partial
    // trace never produces a suggestion.
    private lateinit var _keyboardView: Keyboard2View

    /**
     * gh #175: the minimize_bar / minimize_fab commands swap the input view for a thin bar or a
     * floating button; every setInputView goes through it (see [setInputView]).
     */
    private val _minimizer: KeyboardMinimizer<View> = KeyboardMinimizer(
        show = { setInputView(it) },
        createMinimized = {
            MinimizedKeyboardView(this).apply { onExpand = { _minimizer.expand() } }
        },
    )
    private lateinit var _keyeventhandler: KeyEventHandler

    // Layout management (v1.32.363: extracted to LayoutManager)
    private var _layoutManager: LayoutManager? = null

    private var _emojiPane: ViewGroup? = null
    private var _contentPaneContainer: FrameLayout? = null // Container for emoji/clipboard panes
    private var _topPane: FrameLayout? = null // TopPane that holds scrollView or contentPaneContainer
    private var _scrollView: android.widget.HorizontalScrollView? = null // ScrollView with suggestion bar
    var actionId: Int = 0 // Action performed by the Action key.
    private lateinit var _handler: Handler

    // Clipboard management (v1.32.349: extracted to ClipboardManager)
    private lateinit var _clipboardManager: ClipboardManager

    // Configuration management (v1.32.345: extracted to ConfigurationManager)
    private lateinit var _configManager: ConfigurationManager
    private var _config: Config? = null // Cached reference from _configManager, updated by ConfigChangeListener

    // Track the theme ID used to create the current keyboard view (for stale view detection)
    private var _currentViewThemeId: Int = 0
    /**
     * Theme NAME the current keyboard view was inflated with. Runtime themes (decorative/custom)
     * all share one style id, so [_currentViewThemeId] alone cannot tell two of them apart.
     */
    private var _currentViewThemeName: String = ""

    // Prediction coordination (v1.32.346: extracted to PredictionCoordinator)
    private var _predictionCoordinator: PredictionCoordinator? = null

    // UI components (remain in CleverKeysService for view integration)
    private var _suggestionBar: SuggestionBar? = null

    /** The suggestion strip's band at full height, captured when the hierarchy is built. */
    private var _stripFullHeightPx: Int = 0
    // Toolbar row above the suggestion strip (HeliBoard gap analysis phase 1).
    private var _keyboardToolbar: KeyboardToolbar? = null

    /**
     * The IME window root while one-handed mode may be active (HeliBoard gap analysis phase 2).
     *
     * Unlike the views inside it, this is created once and kept for the service's lifetime: it is
     * the wrapper every `setInputView` passes through, so it is never rebuilt by a theme change or
     * a pane swap — those replace its CHILD. That is why a direct reference is safe here even
     * though `PreferenceUIUpdateHandler` deliberately refuses to hold references to the views
     * within, and why the handler still reads it through a provider for consistency.
     */
    private var _oneHandedRoot: OneHandedRoot? = null
    private var _floatingRoot: FloatingRoot? = null
    private var _inputViewContainer: LinearLayout? = null

    // Prediction context tracking (v1.32.342: extracted to PredictionContextTracker)
    private lateinit var _contextTracker: PredictionContextTracker

    // Contraction mappings for apostrophe insertion (v1.32.341: extracted to ContractionManager)
    private lateinit var _contractionManager: ContractionManager

    // Input coordination (v1.32.350: extracted to InputCoordinator)
    private lateinit var _inputCoordinator: InputCoordinator

    // Suggestion handling (v1.32.361: extracted to SuggestionHandler)
    private lateinit var _suggestionHandler: SuggestionHandler

    // Keyboard dimensions helper (v1.32.362: extracted from this class)
    private lateinit var _keyboardDimensionsHelper: KeyboardDimensionsHelper

    // Subtype management (v1.32.365: extracted to SubtypeManager)
    private var _subtypeManager: SubtypeManager? = null

    // Event handling (v1.32.368: extracted to KeyboardReceiver)
    private var _receiver: KeyboardReceiver? = null

    // Emoji search management (#41 v5: persistent to survive onStartInputView recreations)
    private var _emojiSearchManager: EmojiSearchManager? = null

    // KeyEventHandler bridge (v1.32.390: extracted to KeyEventReceiverBridge)
    private lateinit var _receiverBridge: KeyEventReceiverBridge

    // Composition root (ARC-072 slice 3: the six *Initializer files collapsed into
    // wiring/KeyboardComponentGraph). Built in onCreate once config exists; the
    // manager fields below are cached reads from it.
    private lateinit var _graph: KeyboardComponentGraph

    // ML data collection (v1.32.370: extracted to MLDataCollector)
    private lateinit var _mlDataCollector: MLDataCollector

    // Debug logging management (v1.32.384: extracted to DebugLoggingManager)
    private lateinit var _debugLoggingManager: DebugLoggingManager

    // Config propagation (v1.32.386: extracted to ConfigPropagator)
    private var _configPropagator: ConfigPropagator? = null

    // Suggestion/prediction bridge (v1.32.406: extracted to SuggestionBridge)
    private lateinit var _suggestionBridge: SuggestionBridge


    // Layout bridge (v1.32.408: extracted to LayoutBridge)
    private lateinit var _layoutBridge: LayoutBridge

    // Preference UI update handler (v1.32.412: extracted to PreferenceUIUpdateHandler)
    private var _preferenceUIUpdateHandler: PreferenceUIUpdateHandler? = null

    // GH #186/#61: the single language-change path, built by the composition root.
    private var _activeLanguageSync: ActiveLanguageSync? = null

    // Theme change broadcast receiver
    private var _themeChangeReceiver: BroadcastReceiver? = null

    companion object {
        /** Broadcast action sent when theme changes in ThemeSettingsActivity */
        const val ACTION_THEME_CHANGED = "tribixbite.cleverkeys.ACTION_THEME_CHANGED"

        /** Logcat tag for the Quick Settings tile diagnostics (verbose builds only). */
        const val TILE_TAG = "CleverKeys/Tile"

        /** How long a returned process-text result waits for an editor to restart input. */
        private const val PROCESS_TEXT_SETTLE_MS = 3_000L

        /**
         * Characters read before the caret for the suggestion row's placeholder (2026-11-13):
         * the longest word it echoes plus the separator before it. One bounded read per caret
         * change, never on the keystroke path beyond that.
         */
        private const val NEEDED_BEFORE_CHARS = SuggestionStripBandPolicy.MAX_WORD_CHARS + 8

        /** Flag indicating we're in short swipe customization mode (for UI to react) */
        @Volatile
        private var _customizationMode: Boolean = false

        /** Reference to the current service instance for UI components */
        // Self-reference to the live IME service (a Context). Not a leak: it is assigned in
        // onCreate() and cleared in onDestroy() (guarded by `_instance == this`), so it never
        // outlives the service. Callers need the actual service instance for IME operations,
        // so applicationContext cannot substitute here.
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var _instance: CleverKeysService? = null

        /** Set whether we're in short swipe customization mode */
        @JvmStatic
        fun setCustomizationMode(enabled: Boolean) {
            _customizationMode = enabled
        }

        /** Check if we're in short swipe customization mode */
        @JvmStatic
        fun isCustomizationMode(): Boolean = _customizationMode

        /** Get the current service instance (may be null if service not running) */
        @JvmStatic
        fun getInstance(): CleverKeysService? = _instance

        /**
         * Re-warms the geometric swipe engine after a Full Geometric Settings knob change
         * (WP9 audit m-3). The adapter bakes the three user knobs into an immutable
         * `GeometricEngineConfig`, so a change invalidates the built engine AND its template
         * cache; without this hook the rebuild happened lazily inside the first post-change
         * swipe (150-400 ms on the decode thread — no jank, but the first swipe pays it),
         * which made the "background re-warm" claim in the spec and the activity header
         * aspirational rather than true.
         *
         * Safe to call from any UI in this process (settings run in the IME's process): a
         * no-op when the service is not running, when swipe typing is off, when the mode does
         * not route to the geometric engine, or when the keyboard view is not laid out yet —
         * in which case `onStartInputView`'s prewarm covers the next appearance anyway. The
         * warm-up itself runs in the adapter's BACKGROUND task slot, so it can never cancel an
         * in-flight decode (audit M-2).
         *
         * Must be called on the main thread (it touches the live keyboard view).
         */
        @JvmStatic
        fun requestGeometricRewarm() {
            val instance = _instance ?: return
            if (!instance::_inputCoordinator.isInitialized) return
            instance._inputCoordinator.prewarmGeometricEngine()
        }

        /**
         * Settings imported or deleted the language pack [language]: reload it if the keyboard is
         * using it (see [ActiveLanguageSync.reloadLanguage]). A no-op when the service is not
         * running. Main thread only.
         */
        fun onLanguagePackChanged(language: String) {
            _instance?._activeLanguageSync?.reloadLanguage(language)
        }

        /**
         * Find a key by its main character in the current keyboard layout.
         * This looks through all rows and keys to find one where the main key (index 0)
         * matches the given character.
         *
         * @param char The lowercase character to search for
         * @return The KeyboardData.Key if found, null otherwise
         */
        @JvmStatic
        fun findKeyByChar(char: String): KeyboardData.Key? {
            val instance = _instance ?: return null
            val layout = try {
                instance.current_layout()
            } catch (e: Exception) {
                return null
            }

            // Search through all rows and keys
            for (row in layout.rows) {
                for (key in row.keys) {
                    // Check if the main key (index 0) matches the character
                    val mainKv = key.keys.getOrNull(0) ?: continue
                    val mainChar = when (mainKv.getKind()) {
                        KeyValue.Kind.Char -> mainKv.getChar().lowercaseChar().toString()
                        KeyValue.Kind.String -> mainKv.getString().lowercase()
                        else -> continue
                    }
                    if (mainChar == char.lowercase()) {
                        return key
                    }
                }
            }
            return null
        }

        /**
         * Get the row height for a key in the current layout.
         * Searches for the key and returns the height of its containing row.
         *
         * @param key The key to find the row height for
         * @return The row height, or 1.0f if not found
         */
        @JvmStatic
        fun getRowHeightForKey(key: KeyboardData.Key): Float {
            val instance = _instance ?: return 1.0f
            val layout = try {
                instance.current_layout()
            } catch (e: Exception) {
                return 1.0f
            }

            for (row in layout.rows) {
                if (row.keys.contains(key)) {
                    return row.height
                }
            }
            return 1.0f
        }
    }

    /**
     * Layout currently visible before it has been modified.
     * (v1.32.363: Delegated to LayoutManager)
     * (v1.32.408: Delegated to LayoutBridge)
     */
    fun current_layout_unmodified(): KeyboardData {
        return _layoutBridge.getCurrentLayoutUnmodified()
    }

    /**
     * Layout currently visible.
     * (v1.32.363: Delegated to LayoutManager)
     * (v1.32.408: Delegated to LayoutBridge)
     */
    fun current_layout(): KeyboardData {
        return _layoutBridge.getCurrentLayout()
    }

    /**
     * Set text layout by index.
     * (v1.32.363: Delegated to LayoutManager)
     * (v1.32.408: Delegated to LayoutBridge)
     */
    fun setTextLayout(l: Int) {
        _layoutBridge.setTextLayout(l)
    }

    /**
     * Cycle to next/previous text layout.
     * (v1.32.363: Delegated to LayoutManager)
     * (v1.32.408: Delegated to LayoutBridge)
     */
    fun incrTextLayout(delta: Int) {
        _layoutBridge.incrTextLayout(delta)
    }

    /**
     * Set special layout (numeric, emoji, etc.).
     * (v1.32.363: Delegated to LayoutManager)
     * (v1.32.408: Delegated to LayoutBridge)
     */
    fun setSpecialLayout(l: KeyboardData) {
        _layoutBridge.setSpecialLayout(l)
    }

    /**
     * Load a layout from resources.
     * (v1.32.363: Delegated to LayoutManager)
     * (v1.32.408: Delegated to LayoutBridge)
     */
    fun loadLayout(layout_id: Int): KeyboardData? {
        return _layoutBridge.loadLayout(layout_id)
    }

    /**
     * Load a layout that contains a numpad.
     * (v1.32.363: Delegated to LayoutManager)
     * (v1.32.408: Delegated to LayoutBridge)
     */
    fun loadNumpad(layout_id: Int): KeyboardData? {
        return _layoutBridge.loadNumpad(layout_id)
    }

    /**
     * Load a pinentry layout.
     * (v1.32.363: Delegated to LayoutManager)
     * (v1.32.408: Delegated to LayoutBridge)
     */
    fun loadPinentry(layout_id: Int): KeyboardData? {
        return _layoutBridge.loadPinentry(layout_id)
    }

    override fun onCreate() {
        super.onCreate()
        // Start-up timing (LatencyMeter): each mark below closes the step named in it. They are
        // plain statements between the existing ones on purpose -- nothing is wrapped or moved.
        LatencyMeter.createBegin(msSinceProcessStart())
        // Write down that the keyboard was set up from nothing just now (ProcessStartLog): how
        // often that happens on the owner's phone is the one thing about "it appears late" that
        // neither the code nor the emulator can say. A few bytes, on a thread of its own.
        // onDestroy writes the matching "let go of normally" line.
        val startLogContext = applicationContext
        Thread({
            try {
                ProcessStartLog.record(processStartLogFile(startLogContext), System.currentTimeMillis())
            } catch (_: Exception) {
                // No storage yet, no record: never the keyboard's problem.
            }
        }, "ck-start-log").start()

        // Store instance for static access (needed by ShortSwipeCustomizationActivity)
        _instance = this

        // Initialize ComposeKeyData early (required for shift key modifier operations)
        ComposeKeyData.initialize(this)
        LatencyMeter.mark("compose")

        val prefs = DirectBootAwarePreferences.get_shared_preferences(this)
        LatencyMeter.mark("prefs")
        _handler = Handler(mainLooper)

        // Create bridge for KeyEventHandler to KeyboardReceiver delegation (v1.32.390)
        // Receiver will be initialized later and set on the bridge
        _receiverBridge = KeyEventReceiverBridge.create(this, _handler)
        _keyeventhandler = KeyEventHandler(_receiverBridge)
        // textAssist / replaceText: when a result arrives and no editor restarts input to take
        // it (onStartInput below), deliver it anyway after a short settle delay.
        ProcessTextReturn.onResultReady = {
            _handler.postDelayed({ _keyeventhandler.deliverProcessTextResult() }, PROCESS_TEXT_SETTLE_MS)
        }

        // Create FoldStateTracker for device fold state monitoring
        val foldStateTracker = FoldStateTracker(this)

        // Per-layout theme binding: let Config tell a missing bound theme (deleted DIY theme,
        // backup from another device) from an available one, so it renders the global theme.
        // Installed BEFORE initGlobalConfig, whose refresh resolves the first effective theme.
        val themeProvider = tribixbite.cleverkeys.theme.ThemeProvider.getInstance(this)
        Config.themeAvailability = themeProvider::isAvailable
        LatencyMeter.mark("theme")

        // Initialize global config for KeyEventHandler
        Config.initGlobalConfig(prefs, resources, _keyeventhandler, foldStateTracker.isUnfolded())
        LatencyMeter.mark("config")

        // Prewarm emoji keyword index for fast search (loads in background on IO thread)
        EmojiKeywordIndex.prewarm(this)
        // ...and the emoji table itself (same reason, same thread). The index that powers emoji
        // search was warmed here while the ~4,100-entry table both its results and the pane's grid
        // are resolved against was still parsed on the main thread at first open — the one piece of
        // pane-open work left on the UI thread. Emoji.init() stays the fallback; see Emoji.prewarm.
        Emoji.prewarm(resources)

        // Let the pure CTC language table see this device's imported language packs. Must run
        // before the first swipe: `performCtcSwipeTyping` asks CtcEngineAdapter.supportsLanguage
        // BEFORE it creates the adapter, so without this the first swipe in an
        // imported-pack language would fall to geometric even with a measured-eligible pack.
        // Cheap — it registers a resolver and touches no file. Pinned by CoreImeHygieneDriftTest.
        tribixbite.cleverkeys.swipe.CtcInstalledPacks.bind(this)

        // Initialize configuration manager (v1.32.345: extracted configuration management)
        _configManager = ConfigurationManager(this, Config.globalConfig(), foldStateTracker)
        _config = _configManager.getConfig() // Cache reference for convenience
        _configManager.registerConfigChangeListener(this) // Register for config change notifications

        // Register ConfigurationManager as SharedPreferences listener
        prefs.registerOnSharedPreferenceChangeListener(_configManager)
        // This service's own preference handling ([onSharedPreferenceChanged] below) reads Config,
        // so it must run AFTER the manager has refreshed it. It therefore goes through the
        // manager rather than being a second listener on the preferences: Android runs such
        // listeners in an unspecified order, and whenever this one ran first the open keyboard
        // applied the value from before the change (one-handed mode one tap behind, 2026-11-11).
        _configManager.setAfterRefreshListener(this)

        // Register theme change broadcast receiver (for immediate theme updates from ThemeSettingsActivity)
        _themeChangeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == ACTION_THEME_CHANGED) {
                    // 1. Refresh config to pick up new values (colors, etc.)
                    //    A theme ID/name change already recreates the view:
                    //    ConfigurationManager.refresh() fires onThemeChanged for it.
                    val themeBefore = _config?.let { it.theme to it.themeName }
                    _configManager.refresh(resources)
                    val themeAfter = _config?.let { it.theme to it.themeName }

                    // 2. FORCE view recreation when the id did NOT change (editing an active
                    //    custom theme's colours) — that is the case the refresh cannot see.
                    //    Doing it unconditionally rebuilt the whole view TWICE per switch, which
                    //    is a visible hitch on the very action the owner just asked to feel
                    //    instant. Passing 0, 0 forces the logic in onThemeChanged to run.
                    if (isInputViewShown && (themeBefore == null || themeBefore == themeAfter)) {
                        onThemeChanged(0, 0)
                    }
                }
            }
        }
        val filter = IntentFilter(ACTION_THEME_CHANGED)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(_themeChangeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(_themeChangeReceiver, filter)
        }

        // Check if we're the default IME and remind user if not
        checkAndPromptDefaultIME()
        LatencyMeter.mark("listeners")
        _keyboardView = inflate_view(R.layout.keyboard) as Keyboard2View
        _keyboardView.reset()
        LatencyMeter.mark("inflate")
        Logs.set_debug_logs(resources.getBoolean(R.bool.debug_logs))
        ClipboardHistoryService.on_startup(this, _keyeventhandler)
        LatencyMeter.mark("clipboard")

        // Fold state change callback is handled by ConfigurationManager

        // Build the composition root (ARC-072 slice 3: was ManagerInitializer +
        // PredictionInitializer + PropagatorInitializer wiring spread over 6 files).
        // The read order below is the construction order — the graph's `by lazy` members
        // fire on first read, preserving the retired Initializers' exact sequence.
        val config = _config ?: return  // Early return if config not initialized
        // A-2: hand the graph a PROVIDER, not the view instance — onThemeChanged (and the
        // stale-theme branch of onStartInputView) replace _keyboardView, and everything the
        // graph wires (receiver, bridges, coordinators, propagator) must follow to the live view.
        _graph = KeyboardComponentGraph(this, config, { _keyboardView }, _keyeventhandler, _handler, _receiverBridge, foldStateTracker)

        // Managers (first read constructs the whole cluster in dependency order)
        _contractionManager = _graph.contractionManager
        _clipboardManager = _graph.clipboardManager
        _contextTracker = _graph.contextTracker
        _receiverBridge.setContextTracker(_contextTracker)  // v1.2.7: for smart punctuation
        _predictionCoordinator = _graph.predictionCoordinator
        _inputCoordinator = _graph.inputCoordinator
        _suggestionHandler = _graph.suggestionHandler
        // Learning-system audit 2026-09-26 (W2/W5): the #110 backspace undos and Enter / the IME
        // action are only visible to KeyEventHandler; route them to the learn-funnel owner.
        _keyeventhandler.learningHooks = _suggestionHandler
        _keyboardDimensionsHelper = _graph.keyboardDimensionsHelper
        _mlDataCollector = _graph.mlDataCollector
        // Read right after the managers so its seed is the languages they were built with.
        _activeLanguageSync = _graph.activeLanguageSync

        // Suggestion bridge (v1.32.406: extracted to SuggestionBridge; built by the graph)
        _suggestionBridge = _graph.suggestionBridge
        LatencyMeter.mark("graph")

        // Wire the view's service handle (unconditional) and load prediction models if enabled
        _graph.wireSwipeTypingComponents()
        LatencyMeter.mark("swipe")

        // Initialize debug logging manager (v1.32.384)
        _debugLoggingManager = DebugLoggingManager(this, packageName)
        _debugLoggingManager.initializeLogWriter()

        // Connect debug logger to input coordinator for prediction handling logging
        // This enables prediction selection/insertion logs to appear in SwipeDebugActivity
        _inputCoordinator.setDebugLogger { message -> _debugLoggingManager.sendDebugLog(message) }

        // Provide the LIVE input connection/editor so the cold-start swipe replay can drop a
        // deferred commit when the focused field has changed since the swipe (avoids writing
        // into a stale/other field). Reads the service's current values at call time.
        _inputCoordinator.setCurrentInputProvider { currentInputConnection to currentInputEditorInfo }

        // Propagators (v1.32.396; ARC-072: built by the graph). Creates and registers the
        // DebugModePropagator, then builds the ConfigPropagator with all managers.
        // _layoutManager/_subtypeManager are still null here — same values the retired
        // PropagatorInitializer captured at this point in onCreate.
        _configPropagator = _graph.buildConfigPropagator(
            _debugLoggerImpl,
            _debugLoggingManager,
            _layoutManager,
            _subtypeManager
        )

        // Register broadcast receiver for debug mode control (v1.32.384: delegated to DebugLoggingManager)
        _debugLoggingManager.registerDebugModeReceiver(this)
        LatencyMeter.mark("propagate")
        startFrameTiming()
        LatencyMeter.createEnd()
    }

    /** How long this process had been alive when `onCreate` began; negative when unknown. */
    private fun msSinceProcessStart(): Long = try {
        android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
    } catch (_: Throwable) {
        -1L
    }

    // The platform's own per-frame timing for the keyboard window, delivered on a thread of its
    // own so that measuring the UI thread does not add work to it. API 24, which is minSdk.
    private var _frameTimingThread: android.os.HandlerThread? = null
    private val _frameTimingListener =
        android.view.Window.OnFrameMetricsAvailableListener { _, fm, _ ->
            LatencyMeter.frame(
                totalNanos = fm.getMetric(android.view.FrameMetrics.TOTAL_DURATION),
                waitNanos = fm.getMetric(android.view.FrameMetrics.UNKNOWN_DELAY_DURATION),
                inputNanos = fm.getMetric(android.view.FrameMetrics.INPUT_HANDLING_DURATION) +
                    fm.getMetric(android.view.FrameMetrics.ANIMATION_DURATION),
                layoutNanos = fm.getMetric(android.view.FrameMetrics.LAYOUT_MEASURE_DURATION),
                drawNanos = fm.getMetric(android.view.FrameMetrics.DRAW_DURATION),
                syncNanos = fm.getMetric(android.view.FrameMetrics.SYNC_DURATION),
                gpuNanos = fm.getMetric(android.view.FrameMetrics.COMMAND_ISSUE_DURATION) +
                    fm.getMetric(android.view.FrameMetrics.SWAP_BUFFERS_DURATION),
                windowShown = fm.getMetric(android.view.FrameMetrics.FIRST_DRAW_FRAME) != 0L
            )
        }

    private fun startFrameTiming() {
        try {
            val win = window?.window ?: return
            val thread = android.os.HandlerThread("ck-frame-timing").also { it.start() }
            _frameTimingThread = thread
            win.addOnFrameMetricsAvailableListener(_frameTimingListener, Handler(thread.looper))
        } catch (t: Throwable) {
            // Timing is an instrument. It must never be the reason the keyboard fails to start.
            Log.w(LatencyMeter.TAG, "frame timing unavailable: ${t.javaClass.simpleName}")
        }
    }

    private fun stopFrameTiming() {
        try {
            window?.window?.removeOnFrameMetricsAvailableListener(_frameTimingListener)
        } catch (_: Throwable) {
            // Never registered, or the window is already gone.
        }
        _frameTimingThread?.quitSafely()
        _frameTimingThread = null
    }

    override fun onDestroy() {
        super.onDestroy()
        // The keyboard is being let go of in the ordinary way (another keyboard was chosen, the
        // system unbound this one). Written down so that the next start is not mistaken for one
        // that follows a kill (ProcessStartLog). At once, not on a thread: nothing promises this
        // process another second. A few hundred bytes, and never on a typing path.
        try {
            ProcessStartLog.recordStop(processStartLogFile(applicationContext), System.currentTimeMillis())
        } catch (_: Exception) {
            // No storage, no record.
        }
        stopFrameTiming()
        // Tile: stop the deferred-show loop so no callback outlives the service.
        _tileShow.cancel()
        if (::_handler.isInitialized) _handler.removeCallbacks(_tileShowTick)
        ProcessTextReturn.onResultReady = null

        // Clear static instance reference
        if (_instance == this) {
            _instance = null
        }
        ClipboardHistoryService.setQuickPasteListener(null)

        // Unregister theme change broadcast receiver
        _themeChangeReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: Exception) {
                // Receiver may not have been registered
            }
            _themeChangeReceiver = null
        }

        // The SharedPreferences listener registered in onCreate is the ConfigurationManager, and
        // it forwards to this service. SharedPreferences keeps only weak references, but
        // unregistering is still the lifecycle contract and stops callbacks reaching a destroyed
        // IME; clearing the forward does the same for a trailing refresh that is still queued.
        val prefs = DirectBootAwarePreferences.get_shared_preferences(this)
        if (::_configManager.isInitialized) {
            prefs.unregisterOnSharedPreferenceChangeListener(_configManager)
            _configManager.setAfterRefreshListener(null)
        }

        // Dictation owns a SpeechRecognizer and transient audio focus. Input-finish cancels a
        // session; service destruction must destroy the recogniser itself.
        _receiver?.destroy()

        // Cleanup all managers (v1.32.404: extracted to CleanupHandler)
        CleanupHandler.create(
            this,
            _configManager,
            _clipboardManager,
            _predictionCoordinator,
            _debugLoggingManager,
            if (::_inputCoordinator.isInitialized) _inputCoordinator else null,
            if (::_suggestionHandler.isInitialized) _suggestionHandler else null
        ).cleanup()

        // Cleanup DirectBootManager (v1.1.75: Direct Boot compatibility)
        DirectBootManager.getInstance(this).cleanup()
    }

    /**
     * Send debug log message to SwipeDebugActivity if debug mode is enabled.
     * (v1.32.384: Delegated to DebugLoggingManager)
     */
    private fun sendDebugLog(message: String) {
        _debugLoggingManager.sendDebugLog(message)
    }

    /**
     * DebugLogger implementation for SuggestionHandler.
     */
    private val _debugLoggerImpl = object : SuggestionHandler.DebugLogger {
        override fun sendDebugLog(message: String) {
            this@CleverKeysService.sendDebugLog(message)
        }
    }

    /**
     * Refreshes IME subtype settings and initializes managers.
     * (v1.32.365: Simplified by delegating to SubtypeManager)
     * (v1.32.409: extracted to SubtypeLayoutInitializer; ARC-072: absorbed into the graph)
     */
    private fun refreshSubtypeImm(changedTo: InputMethodSubtype? = null) {
        if (!::_graph.isInitialized) {
            // Degenerate pre-config path: onCreate early-returned before building the graph
            // (config was null). Preserves the retired SubtypeLayoutInitializer's null-config
            // behavior — create the SubtypeManager, leave LayoutManager/LayoutBridge unset.
            _subtypeManager = _subtypeManager ?: SubtypeManager(this)
            return
        }
        val result =
            _graph.refreshSubtypeAndLayout(_subtypeManager, _layoutManager, resources, changedTo)

        _subtypeManager = result.subtypeManager
        _layoutManager = result.layoutManager

        // Initialize LayoutBridge on first call (result.layoutBridge is non-null only on first call)
        result.layoutBridge?.let { _layoutBridge = it }
    }

    /**
     * Refresh action label configuration from EditorInfo.
     *
     * v1.32.379: EditorInfo parsing extracted to EditorInfoHelper (Kotlin).
     * Extracts action label, action ID, and Enter/Action key swap behavior.
     */
    private fun refresh_action_label(info: EditorInfo) {
        // #139: the "Enter always inserts a new line" preference keeps Enter a newline key
        // in multi-line fields. Read per field start, so a change applies from the next field.
        val actionInfo = EditorInfoHelper.extractActionInfo(
            info, resources, _config?.enter_always_newline ?: Defaults.ENTER_ALWAYS_NEWLINE
        )

        _config?.actionLabel = actionInfo.actionLabel
        actionId = actionInfo.actionId
        _config?.swapEnterActionKey = actionInfo.swapEnterActionKey
    }

    /** Might re-create the keyboard view. [_keyboardView.setKeyboard()] and
     [setInputView()] must be called soon after. */
    private fun refresh_config() {
        // Delegate to ConfigurationManager, which will trigger listener callbacks
        _configManager.refresh(resources)
    }

    // ConfigChangeListener implementation (v1.32.345)

    /**
     * Called when configuration has been refreshed.
     * Updates local config reference and propagates to components.
     */
    override fun onConfigChanged(newConfig: Config) {
        // Update cached reference
        _config = newConfig

        // Propagate config to all managers (v1.32.386: delegated to ConfigPropagator)
        _configPropagator?.propagateConfig(newConfig, resources)

        // GH #186/#61: the ONE language-change path. Runs after every Config refresh, so a
        // layout switch onto/off a layout with a language binding reloads exactly like a
        // language preference change does. Guarded like the other propagation: a failed
        // dictionary reload must never take the IME down.
        try {
            _activeLanguageSync?.apply(newConfig.activeLanguages())
        } catch (t: Throwable) {
            android.util.Log.e("CleverKeysService", "Active language sync failed", t)
        }
    }

    /**
     * GH #186/#61: called by the primary/secondary language toggles. While the current layout
     * has a language binding the toggles would change nothing visible, so say which language
     * the layout sets instead.
     *
     * @return true when a binding is active (the toggle must then do nothing else).
     */
    fun explainLayoutLanguageBinding(): Boolean {
        val bound = _config?.layout_bound_language ?: return false
        val name = LanguageDisplayNames.displayName(bound, resources.configuration.locales[0])
        showSuggestionBarMessage(getString(R.string.keyboard_lang_bound_by_layout, name))
        return true
    }

    /**
     * GH #186/#61: tell the user a layout's language binding changed the active language,
     * and warn when that language has no dictionary on this device (the layout still works;
     * predictions and autocorrect stay empty until its language pack is imported).
     */
    fun announceLayoutLanguage(language: String) {
        val name = LanguageDisplayNames.displayName(language, resources.configuration.locales[0])
        if (LanguageAvailability.isAvailable(this, language)) {
            showSuggestionBarMessage(getString(R.string.keyboard_lang_layout_active, name))
        } else {
            // Longer: the warning has to be readable, not just glimpsed.
            showSuggestionBarMessage(getString(R.string.keyboard_lang_layout_missing, name), 3000L)
        }
    }

    /**
     * Called when theme has changed.
     * Re-creates keyboard views with new theme.
     */
    override fun onThemeChanged(oldTheme: Int, newTheme: Int) {
        // The rebuilt keyboard starts without a pane, so an open one is closed properly first.
        _receiver?.closeOpenPane()
        // Recreate views with new theme
        _keyboardView = inflate_view(R.layout.keyboard) as Keyboard2View
        _emojiPane = null

        // Clean up clipboard manager views for theme change
        _clipboardManager.cleanup()

        // CRITICAL: Set the keyboard layout on the new view to enable swipe/touch handling
        // Without this, _keyboard is null and key positions aren't calculated
        _keyboardView.setKeyboard(current_layout())

        // Re-initialize swipe typing components on the new view
        // Pass null for word predictor (re-wired by PredictionViewSetup on next input)
        // The service reference enables swipe handling callbacks
        _keyboardView.setSwipeTypingComponents(null, this)

        // Per-layout theme binding: a theme change can arrive MID-TYPING (switching onto a layout
        // bound to another theme). Handing the bare view to setInputView would drop the
        // suggestion strip until the next field focus, so while the keyboard is shown rebuild
        // the whole input hierarchy now through the same setup onStartInputView uses (it sees
        // the container no longer holds this view and rebuilds it, suggestion bar included).
        // Hidden: the next onStartInputView does that rebuild.
        val info = currentInputEditorInfo
        if (isInputViewShown && info != null && _config != null) {
            installPredictionViews(info)
        } else {
            setInputView(_keyboardView)
        }
    }

    /**
     * Determine special layout based on input type.
     * (v1.32.363: Delegated to LayoutManager)
     */
    private fun refresh_special_layout(info: EditorInfo): KeyboardData? {
        return _layoutManager?.refresh_special_layout(info)
    }

    /**
     * textAssist / replaceText (2026-10-17): a process-text app's result waits in
     * [ProcessTextReturn] until an editor starts input again; deliver it then (posted, so the
     * connection is settled). Our own trampoline activity is skipped — it has no editor.
     */
    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        // A new input session, or the same field restarted by its app (which apps do after
        // changing the text themselves): nothing the keyboard believed about the word at the
        // caret is known to hold, so the next caret report gets a prompt re-read whatever it
        // looks like (TypedLetterEcho, CursorSyncPace).
        if (::_contextTracker.isInitialized) {
            _contextTracker.noteInputStarted(attribute?.initialSelStart ?: -1, attribute?.initialSelEnd ?: -1)
        }
        if (::_inputCoordinator.isInitialized) _inputCoordinator.onInputStarted()
        // Tile: a deferred show armed for another app's editor must not land here.
        if (_tileShow.hasPending) tileLog { "onStartInput ${attribute?.packageName} while a deferred show is armed" }
        _tileShow.onStartInput(attribute?.packageName)
        if (ProcessTextReturn.hasResult() && attribute != null && attribute.packageName != packageName) {
            _handler.post { if (::_keyeventhandler.isInitialized) _keyeventhandler.deliverProcessTextResult() }
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        LatencyMeter.showBegin()
        // A different field earns its suggestion band afresh. `restarting` is the SAME field
        // (many editors restart input while being typed in), where the band must not move --
        // unless the restart is the app emptying the field (a sent message), which the caret
        // position says: 0 lets the band go. See StripBandLatch.
        if (!restarting) _stripBand.onNewField()
        _stripBand.onCaret(info.initialSelStart, info.initialSelEnd, _suggestionBar?.hasSuggestions() == true)
        // The row keeps its height all the time now (2026-11-13), so the only thing a field
        // changes about it is WHAT it shows: the word before the caret, or the swipe hint. The
        // text itself is read on the caret reports below, never here on the set-up path.
        applyStripHeight(_suggestionBar?.ownsRow() == true)
        _formAtFinishView = null
        _viewEditor = editorRefOf(info)
        _keyboardView.cancelContinuousSwipe()
        _suggestionHandler.onEditorSessionChanged()
        // Record a copy the clipboard listener could not see (Saga 2026-10-07): one bounded
        // read of the current clip, recorded only if this service has not observed it.
        // Pass the editor's package so password-manager exclusion identifies the app the user
        // is actually typing into, instead of a cached UsageStats guess from another app.
        ClipboardHistoryService.on_keyboard_shown(info.packageName)
        LatencyMeter.showMark("clip")
        // NOTE: Config refresh is handled by SharedPreferences listener (onSharedPreferenceChanged)
        // We only do initial config load here if config is completely null (shouldn't happen normally)
        if (_config == null) {
            refresh_config()
        }

        // ARC-006: the per-field `clearLanguageHistory()` call that stood here was deleted
        // 2026-08-28 along with UnigramLanguageDetector — it cleared a word window nothing
        // read. The remaining per-field resets live in KeyEventHandler.started(info) below.

        // Check if the current view was created with a stale theme (style id OR theme name:
        // runtime themes, and layouts bound to them, share one style id)
        val latestThemeId = _config?.theme ?: 0
        val latestThemeName = _config?.themeName ?: ""
        if (latestThemeId != 0 &&
            (_currentViewThemeId != latestThemeId || _currentViewThemeName != latestThemeName)
        ) {
            _keyboardView = inflate_view(R.layout.keyboard) as Keyboard2View
            _emojiPane = null
            _keyboardView.setKeyboard(current_layout())
            _keyboardView.setSwipeTypingComponents(null, this)
            setInputView(_keyboardView)
        } else if (_keyboardView.parent == null) {
            // Ensure view is attached if it was detached
            setInputView(_keyboardView)
        }

        LatencyMeter.showMark("view")

        // Initialize subtype and layout if not already done (v1.32.413: ensure layoutManager is ready)
        // This is needed for receiver initialization which depends on layoutManager
        if (_layoutManager == null) {
            refreshSubtypeImm()
        }

        // Initialize KeyboardReceiver if needed (v1.32.397: extracted to ReceiverInitializer;
        // ARC-072: absorbed into the graph)
        // Lazy initialization: creates receiver on first call, returns existing on subsequent calls
        // Note: createReceiverIfNeeded() may return null if layoutManager not ready (rare edge case)
        _receiver = _graph.createReceiverIfNeeded(_receiver, _layoutManager, _subtypeManager)
        LatencyMeter.showMark("receiver")

        // NOTE: Content pane state is now managed by KeyboardReceiver.resetContentPaneState()
        // which is called in onFinishInputView. No visibility manipulation needed here.

        refresh_action_label(info)

        // Set special layout if needed (v1.32.363: use LayoutManager)
        val specialLayout = refresh_special_layout(info)
        // Both operations return the selected layout. Reuse it instead of resolving the
        // current layout again on every field start (including a second modifier-cache lookup).
        val layout = if (specialLayout != null) {
            _layoutManager?.setSpecialLayout(specialLayout)
        } else {
            _layoutManager?.clearSpecialLayout()
        }

        _keyboardView.setKeyboard(layout ?: current_layout())
        LatencyMeter.showMark("layout")
        // WP9 R-1 step 8: background-warm the geometric engine when this layout routes to it,
        // so the first non-QWERTY swipe avoids the synchronous template-index build. No-op
        // unless swipe typing is on AND swipe_engine_mode is hybrid/geometric.
        if (::_inputCoordinator.isInitialized) _inputCoordinator.prewarmGeometricEngine()
        _keyeventhandler.started(info)
        LatencyMeter.showMark("editor")

        // Setup prediction views (v1.32.400: extracted prediction/swipe setup logic)
        // Handles initialization, suggestion bar creation, keyboard dimensions, and cleanup
        installPredictionViews(info)
        LatencyMeter.showMark("field")

        // Key positions are read per swipe from Keyboard2View.geometryParams()
        // The manual post() call here was causing redundant "key positions set" logs and layout updates

        _config?.let { Logs.debug_startup_input_view(info, it) }
        LatencyMeter.showStarted()
    }

    /**
     * Build (or re-propagate) the input-view hierarchy around [_keyboardView] — suggestion bar,
     * content-pane container, top pane — and install it as the input view, then apply the
     * per-field state for [info] (password mode, personalized-learning gate). The ONE setup path:
     * [onStartInputView] calls it per field, and [onThemeChanged] calls it while the keyboard is
     * shown so a theme switch from a layout binding keeps the suggestion strip.
     * (v1.32.400: prediction/swipe setup extracted to PredictionViewSetup.)
     */
    private fun installPredictionViews(info: EditorInfo) {
        val cfg = _config ?: return  // Capture for null safety
        val predCoordinator = _predictionCoordinator  // Capture for null safety

        val predictionSetup = PredictionViewSetup.create(
            this,
            cfg,
            _keyboardView,
            predCoordinator,
            _inputCoordinator,
            _suggestionHandler,
            _receiver,
            _emojiPane
        ).setupPredictionViews(_suggestionBar, _inputViewContainer, _contentPaneContainer, _topPane, _scrollView)
        LatencyMeter.showMark("strip")

        // Update components from setup result
        _suggestionBar = predictionSetup.suggestionBar
        _suggestionBar?.onRestoreCaretListener = ::moveCaretToEndOfLastWord
        _inputViewContainer = predictionSetup.inputViewContainer
        _contentPaneContainer = predictionSetup.contentPaneContainer
        _topPane = predictionSetup.topPane
        _scrollView = predictionSetup.scrollView
        _keyboardToolbar = predictionSetup.toolbar
        // Phase 4 part 2: while the strip has nothing to show, its band belongs to the keys.
        // Capture the band's full height once, while it still holds the built-in value, and let
        // the bar's occupancy reports drive it from then on.
        if (_stripFullHeightPx <= 0) _stripFullHeightPx = _topPane?.layoutParams?.height ?: 0
        // 2026-11-25 (owner's Gboard screenshots): ONE row above the keys, not two. The strip
        // and the toolbar share the same 40 dp band and take turns owning it, so the row shows
        // the configured commands when the field is empty and the words (with the toolbar's two
        // ends drawn inside the strip) once there is something to suggest. `compact` mode was
        // the earlier approximation of this — ends pushed apart with the middle buttons hidden,
        // but still a second row stacked above the strip — and is no longer used: the toolbar is
        // either the whole row or not on screen.
        _suggestionBar?.onOccupancyChanged = { occupied -> applyStripHeight(occupied) }
        wireStripRowEnds()
        val stripOccupied = _suggestionBar?.ownsRow() == true
        applyStripHeight(stripOccupied)
        setInputView(predictionSetup.inputView)
        LatencyMeter.showMark("install")

        // #41 v5: Emoji search manager persists across onStartInputView calls
        // Only create once; it gets initialized when emoji pane is first opened
        if (_emojiSearchManager == null) {
            _emojiSearchManager = EmojiSearchManager()
        }
        _receiver?.setEmojiSearchManager(_emojiSearchManager!!)

        // Password field detection: disable predictions and show eye toggle
        val isPasswordField = SuggestionBar.isPasswordField(info)
        _suggestionBar?.setPasswordMode(isPasswordField)
        _suggestionHandler?.setPasswordMode(isPasswordField)

        // M5 (review 2026-08-06): honor IME_FLAG_NO_PERSONALIZED_LEARNING —
        // incognito fields (private browser tabs etc.) suppress the learn
        // funnel, selection-adaptation recording, and next-word surfacing.
        // 2026-12-17 audit: the fold takes the field TYPE as well as the flag — a password/PIN
        // field is a secret field whether or not the host app also set the incognito flag, and the
        // type is the only signal almost any of them give.
        _suggestionHandler?.setFieldPersonalizedLearningAllowed(
            LearningGate.fieldAllowsPersonalizedLearning(info.imeOptions, info.inputType)
        )
        // #39: Allow swipe predictions in password fields if enabled
        _suggestionBar?.setAllowSwipeInPasswordMode(_config?.swipe_on_password_fields ?: false)
        // The empty strip quotes this in its hint: "Swipe to type" only while swiping types.
        _suggestionBar?.setSwipeTypingEnabled(_config?.snapshot?.swipe_typing_enabled ?: true)
        // Wire up InputConnectionProvider for accurate password text reading
        // This enables the eye toggle to show actual field content even after cursor moves
        _suggestionBar?.setInputConnectionProvider { currentInputConnection }

        // Wire clipboard quick-paste chip (idle suggestion strip + `×` dismiss)
        ClipboardHistoryService.setQuickPasteListener {
            if (::_handler.isInitialized) {
                _handler.post { maybeOfferClipboardQuickPaste() }
            }
        }
        maybeOfferClipboardQuickPaste()
    }

    private fun maybeOfferClipboardQuickPaste() {
        val bar = _suggestionBar ?: return
        val cfg = _config ?: return
        val clip = ClipboardHistoryService.recentQuickPasteClip()
        val allowed = ClipboardQuickPastePolicy.shouldOffer(
            clip = clip,
            nowMs = System.currentTimeMillis(),
            historyEffective = cfg.clipboardHistoryEffective,
            isPasswordField = bar.isInPasswordMode(),
            hasSuggestions = bar.hasSuggestions(),
            isShowingMessage = bar.isShowingMessage(),
            hasInlineAutofill = bar.isShowingInlineAutofill()
        )
        if (!allowed || clip == null) {
            bar.clearClipboardQuickPasteChip()
            return
        }
        bar.setClipboardQuickPasteChip(
            clip = clip,
            onPaste = { tapped ->
                ClipboardHistoryService.consumeQuickPasteClip(tapped.id)
                ClipboardHistoryService.paste(tapped.text)
            },
            onDismiss = { dismissed ->
                ClipboardHistoryService.dismissQuickPasteClip(dismissed.id)
            }
        )
    }

    override fun setInputView(v: View) {
        // While minimized the requested view is remembered as the one to expand back to, and
        // the minimized view stays (gh #175).
        val shown = _minimizer.resolve(v)
        // One-handed mode (HeliBoard gap analysis phase 2): the platform gets the wrapper, and the
        // requested view becomes its scaled child. host() is idempotent, so the repeated calls this
        // sees — theme change, pane swap, minimize/expand — never nest a root inside a root.
        //
        // `shown` is NOT pulled out of its parent first, as it used to be. host() moves a view
        // that lives somewhere else by itself; and removing one that is already hosted defeated
        // the idempotence host() was written for -- every call, i.e. every focused text field,
        // took the keyboard out of the window and put it back.
        //
        // WindowLayoutUtils is unaffected: it configures android.R.id.inputArea, the platform
        // container this root sits inside, and sets that container's background transparent, which
        // is what lets the gap beside a shrunken keyboard show the app behind it.
        val root = oneHandedRoot().host(shown)
        // Floating mode (phase 3 part 3) wraps the one-handed root from the outside, so the grip
        // and resize knob are never scaled with the keys; and while floating, one-handed scaling
        // is suppressed, because two independent shrinks stacking would leave the keyboard smaller
        // than either setting says. Minimized wins over both, as before.
        root.scaleSuppressed = _minimizer.style != null || floatingActive()
        val floated = floatingRoot().host(root)
        floated.setState(floatingActive())
        // Hand the outermost view to the platform only when it is not already where the
        // platform keeps it -- and when it is still attached to a frame the platform has since
        // replaced (any configuration change does that), detach it first, or the add throws and
        // takes the keyboard's process with it. Both cases are spelled out in InputViewInstall.
        val frame = window?.window?.findViewById<View>(android.R.id.inputArea)
        when (InputViewInstall.decide(floated.parent, frame)) {
            InputViewInstall.Action.KEEP -> Unit
            InputViewInstall.Action.INSTALL -> {
                LatencyMeter.installed()
                super.setInputView(floated)
            }
            InputViewInstall.Action.MOVE -> {
                (floated.parent as? ViewGroup)?.removeView(floated)
                LatencyMeter.installed()
                super.setInputView(floated)
            }
        }
        updateSoftInputWindowLayoutParams()
        applyBackdropBlur()
        root.requestApplyInsets()
    }

    /**
     * Ask the platform to blur what is behind the IME window, for themes that declare a
     * `blurRadius` (the Gboard-glass pair does; every other theme declares 0dp, which clears it).
     *
     * This is what makes the translucent themes read as glass rather than as a washed-out
     * rectangle over sharp text. Three things can take it away, and none of them may break the
     * keyboard: API < 31 (no cross-window blur at all), battery saver / an OEM that disables
     * cross-window blur, and a window that is not translucent. In all three the scrim colour still
     * carries the look, which is why [Theme.colorKeyboardBackground] keeps a substantial alpha
     * instead of relying on the blur for legibility.
     */
    private fun applyBackdropBlur() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        val win = window?.window ?: return
        val radiusPx = KeyboardBackdrop.blurRadiusPx(this, _config?.theme ?: 0)
        try {
            win.setBackgroundBlurRadius(radiusPx.toInt().coerceAtLeast(0))
            if (BuildConfig.ENABLE_VERBOSE_LOGGING) {
                // No isCrossWindowBlurEnabled() probe here: Context.getWindowManager() is not
                // reachable as a property from InputMethodService in this codebase (compile error
                // 2026-10-30), and the value would only ever be logged. The platform silently
                // ignores the radius when cross-window blur is off, which is exactly the fallback
                // the scrim is sized for.
                Log.d("CleverKeysService", "backdrop blur radius=${radiusPx.toInt()}px")
            }
        } catch (t: Throwable) {
            // A window that refuses the attribute must not take the keyboard down with it.
            Log.w("CleverKeysService", "backdrop blur unavailable: ${t.javaClass.simpleName}")
        }
    }

    /**
     * The floating wrapper root, created on first use and kept for the service's lifetime, like
     * [oneHandedRoot]. The handles report movement; the service owns what movement means -- the
     * persisted fractions and the window geometry -- so [FloatingConfig] stays the only place the
     * maths lives and the view stays arithmetic-free.
     */
    private fun floatingRoot(): FloatingRoot = _floatingRoot ?: FloatingRoot(this).also { fr ->
        fr.onDrag = { dx, dy -> moveFloating(dx, dy) }
        fr.onDragEnd = { persistFloatingPosition() }
        fr.onResize = { dx -> resizeFloating(dx) }
        fr.onResizeEnd = { persistFloatingWidth() }
        // The input view's own height is the keyboard's height. Count the times it changes
        // while the keyboard is open: each one resizes the app behind it as well.
        fr.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val height = bottom - top
            val oldHeight = oldBottom - oldTop
            if (height > 0 && oldHeight > 0 && height != oldHeight) LatencyMeter.resized()
        }
        // The window is WRAP_CONTENT around this root, so the height the y clamp needs only exists
        // after the first layout pass -- and changes when the suggestion strip, toolbar or a
        // rotation changes it. Re-resolve the geometry when that happens, otherwise a stored
        // fraction that was legal at the old height would stay where it is until some unrelated
        // event re-applied the layout. Terminates: applyFloatingWindowLayoutParams only assigns
        // when a value actually changed, so re-entering with the same height is a no-op.
        fr.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top > 0 && bottom - top != oldBottom - oldTop && floatingActive()) {
                updateSoftInputWindowLayoutParams()
            }
        }
        _floatingRoot = fr
    }

    /**
     * Floating applies only to a visible, non-minimized keyboard: a minimized bar or button is
     * already small, and wrapping the window around it would shrink the one thing left to tap.
     * Fullscreen is unreachable here (onEvaluateFullscreenMode is hardcoded false) but the check
     * costs nothing and says what the mode refuses to fight.
     */
    private fun floatingActive(): Boolean =
        (_config?.floating_enabled == true) && !isFullscreenMode && _minimizer.style == null

    /** The resolved geometry for the window manager, or null for the platform default. */
    private fun currentFloatingWindow(): FloatingWindow? {
        val cfg = _config ?: return null
        if (!floatingActive()) return null
        val dm = resources.displayMetrics
        return FloatingConfig.window(dm.widthPixels, dm.heightPixels,
            cfg.floating_width_percent, cfg.floating_x_fraction, cfg.floating_y_fraction,
            floatingWindowHeightPx())
    }

    /**
     * The height the floating window occupies, or 0 before its first layout pass.
     *
     * Measured rather than derived: the window is WRAP_CONTENT around this wrapper, so its height
     * is whatever the keyboard, suggestion strip and toolbar currently add up to. Used to keep the
     * window's bottom edge on screen ([FloatingConfig.maxYFraction]); before layout there is
     * nothing to measure and the fraction keeps its old [FloatingConfig.MAX_Y_FRACTION] cap.
     */
    private fun floatingWindowHeightPx(): Int {
        val fromRoot = _floatingRoot?.height ?: 0
        if (fromRoot > 0) return fromRoot
        return _inputViewContainer?.height ?: 0
    }

    /** Grip dragged: fold the pixel delta back into the stored fractions and relayout now. */
    private fun moveFloating(dx: Int, dy: Int) {
        val cfg = _config ?: return
        val dm = resources.displayMetrics
        val travel = dm.widthPixels - FloatingConfig.widthPixels(dm.widthPixels, cfg.floating_width_percent)
        if (travel > 0) {
            cfg.floating_x_fraction = FloatingConfig.clampXFraction(cfg.floating_x_fraction + dx.toFloat() / travel)
        }
        // Clamped against the measured window height, not just the screen: an unclamped drag can
        // otherwise bank a fraction that leaves the bottom row below the display, and the stored
        // value survives a restart.
        cfg.floating_y_fraction = FloatingConfig.clampYFraction(
            cfg.floating_y_fraction + dy.toFloat() / dm.heightPixels,
            dm.heightPixels,
            floatingWindowHeightPx()
        )
        updateSoftInputWindowLayoutParams()
    }

    /** Knob pixels not yet spent on a whole percent of width; see [FloatingConfig.resizeStep]. */
    private var _floatingResizeCarry = 0

    /**
     * Knob dragged horizontally: one percent of width per percent of screen width moved.
     *
     * The handle reports each move event's own delta, usually a few pixels, and a percent of the
     * screen is about eleven. Dividing each delta on its own rounded nearly all of them to zero,
     * so the knob only answered a flick. [FloatingConfig.resizeStep] carries the remainder from
     * one event to the next, and the window is only relaid out when the width really changed.
     */
    private fun resizeFloating(dx: Int) {
        val cfg = _config ?: return
        val step = FloatingConfig.resizeStep(
            cfg.floating_width_percent, _floatingResizeCarry, dx, resources.displayMetrics.widthPixels
        )
        _floatingResizeCarry = step.carry
        if (step.widthPercent == cfg.floating_width_percent) return
        cfg.floating_width_percent = step.widthPercent
        updateSoftInputWindowLayoutParams()
    }

    /** Grip released: the position it ended at becomes the stored position. */
    private fun persistFloatingPosition() {
        val cfg = _config ?: return
        val dm = resources.displayMetrics
        // Never bank a fraction the window would have to clamp anyway: a value imported from an
        // older build (or one edited by hand) is normalised here, on the only path that writes it.
        cfg.floating_y_fraction = FloatingConfig.clampYFraction(
            cfg.floating_y_fraction, dm.heightPixels, floatingWindowHeightPx()
        )
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putFloat(FloatingConfig.PREF_X_FRACTION, cfg.floating_x_fraction)
            .putFloat(FloatingConfig.PREF_Y_FRACTION, cfg.floating_y_fraction)
            .apply()
    }

    /** Knob released: same for the width. */
    private fun persistFloatingWidth() {
        // The next gesture starts from where this one stopped, not from its leftover pixels.
        _floatingResizeCarry = 0
        val cfg = _config ?: return
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putInt(FloatingConfig.PREF_WIDTH_PERCENT, cfg.floating_width_percent)
            .apply()
    }

    /**
     * Re-apply floating state to an already-open keyboard: the handles' visibility, the one-handed
     * suppression and the window geometry. Called from [onSharedPreferenceChanged] so a toggle from
     * Settings or the toolbar command reaches the open keyboard with no IME restart, the same
     * contract one-handed mode keeps.
     */
    private fun applyFloatingToOpenKeyboard() {
        val active = floatingActive()
        _oneHandedRoot?.scaleSuppressed = _minimizer.style != null || active
        _floatingRoot?.setState(active)
        updateSoftInputWindowLayoutParams()
    }

    /** `split_toggle` command; writes the same preference the Settings switch writes. */
    fun toggleSplit() = setSplitEnabled(!(_config?.split_enabled ?: false))

    /**
     * Explicit setter for split mode. The more-tools sheet passes `isChecked` from its own
     * checked array, so a fast second tap cannot read a stale `_config` before the
     * SharedPreferences listener has refreshed it and turn the feature back off.
     */
    private fun setSplitEnabled(enabled: Boolean) {
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putBoolean(SplitConfig.PREF_ENABLED, enabled)
            .apply()
        // `split_enabled` is mirrored into the ConfigSnapshot the draw and touch paths capture,
        // so a raw write would leave the open keyboard in the old mode until the preference
        // listener's refresh landed — the user taps the tools-sheet toggle and nothing moves.
        // `edit` applies the write and re-publishes the read-model together.
        _config?.edit { split_enabled = enabled }
        confirmToolSwitch(if (enabled) R.string.split_toast_on else R.string.split_toast_off)
    }

    /** `floating_toggle` command; writes the same preference the Settings switch writes. */
    fun toggleFloating() = setFloatingEnabled(!(_config?.floating_enabled ?: false))

    private fun setFloatingEnabled(enabled: Boolean) {
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putBoolean(FloatingConfig.PREF_ENABLED, enabled)
            .apply()
        _config?.floating_enabled = enabled
        confirmToolSwitch(if (enabled) R.string.floating_toast_on else R.string.floating_toast_off)
    }

    /**
     * Say that a tool was switched, in the suggestion strip.
     *
     * These three used a Toast. Android 13+ shows an app's toasts only while it has
     * notification permission or an activity in front, and a keyboard has neither (this app
     * does not even declare POST_NOTIFICATIONS), so the toast never appeared: the rule
     * ImeToastBanDriftTest already enforces for the files around this one. For incognito that
     * left a toolbar button or a swipe with no confirmation at all.
     *
     * While a pane (the tools panel included) covers the strip the message is not visible;
     * there the tile that lights up is the confirmation.
     */
    private fun confirmToolSwitch(messageRes: Int) = showSuggestionBarMessage(getString(messageRes))

    /** The one-handed wrapper root, created on first use and kept for the service's lifetime. */
    private fun oneHandedRoot(): OneHandedRoot =
        _oneHandedRoot ?: OneHandedRoot(this) {
            // lateinit guard: the root is created on the first setInputView, which can precede the
            // first keyboard view.
            if (::_keyboardView.isInitialized) _keyboardView.getTheme() else null
        }.also { root ->
            root.onStopOneHanded = { setOneHandedEnabled(false) }
            _config?.let { root.applyFromConfig(it) }
            _oneHandedRoot = root
        }

    /**
     * Toggle one-handed mode. Reached through the `one_handed_toggle` command, so it works from a
     * phase-1 toolbar button, a short swipe or an extra key with no second dispatch path.
     */
    fun toggleOneHandedMode() {
        setOneHandedEnabled(!(_config?.one_handed_enabled ?: false))
    }

    /**
     * `incognito_toggle` command: suspend learning, autocorrect, auto-capitalisation and
     * clipboard history until toggled again. The write goes through the same preferences the
     * Settings switch writes, so ConfigurationManager's refresh and this service's
     * onSharedPreferenceChanged apply it to an open keyboard with no IME restart -- one code path,
     * not two that could disagree. The message in the suggestion strip is the only confirmation
     * a toolbar key can give: unlike one-handed mode there is no visible geometry change to
     * notice. (It was a Toast until 2026-11-11, which a keyboard cannot show on Android 13+.)
     */
    fun toggleIncognito() = setIncognitoEnabled(!(_config?.incognito_enabled ?: false))

    private fun setIncognitoEnabled(enabled: Boolean) {
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putBoolean("incognito_enabled", enabled)
            .apply()
        _config?.incognito_enabled = enabled
        if (enabled) {
            ClipboardHistoryService.clearQuickPasteState()
            _suggestionBar?.clearClipboardQuickPasteChip()
        }
        confirmToolSwitch(if (enabled) R.string.incognito_toast_on else R.string.incognito_toast_off)
    }

    /**
     * Key sound from the tools panel: the same two writes the Accessibility switch makes.
     *
     * (Named for the sheet it used to be called from; it is the panel's switch now. Kept as its
     * own method because it writes a raw preference key rather than going through a `*Config`
     * helper the way the other four do.)
     */
    private fun setKeySoundEnabled(enabled: Boolean) {
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putBoolean("sound_enabled", enabled)
            .apply()
        _config?.sound_enabled = enabled
    }

    /**
     * Flip one switch in the tools panel (2026-11-09).
     *
     * The panel is a pane now, not a dialog: it is built and hosted by
     * [KeyboardReceiver.showToolsPanel], so this class no longer renders it. What stays here is
     * this seam, for one reason — every switch has an *explicit* setter below that takes the
     * value to write, rather than a toggle that re-reads `Config`. The panel passes the value its
     * own lit tile is showing, so a fast second tap can never invert the feature the user just
     * turned on (the same defect the dialog's `isChecked` array was written to avoid). Four of
     * those setters are private; this is the one entry point the panel has.
     */
    fun setToolsPanelSwitch(key: MoreToolsPanel.Key, enabled: Boolean) {
        when (key) {
            MoreToolsPanel.Key.INCOGNITO -> setIncognitoEnabled(enabled)
            MoreToolsPanel.Key.FLOATING -> setFloatingEnabled(enabled)
            MoreToolsPanel.Key.SPLIT -> setSplitEnabled(enabled)
            MoreToolsPanel.Key.ONE_HANDED -> setOneHandedEnabled(enabled)
            MoreToolsPanel.Key.SOUND -> setKeySoundEnabled(enabled)
            // Launchers carry no state; the panel routes them to their events and never asks
            // for a value. Ignoring them here keeps the signature honest instead of throwing
            // from a UI callback.
            MoreToolsPanel.Key.EMOJI,
            MoreToolsPanel.Key.CLIPBOARD,
            MoreToolsPanel.Key.THEME,
            MoreToolsPanel.Key.SETTINGS,
            MoreToolsPanel.Key.FONTS,
            MoreToolsPanel.Key.TEXT_EDIT -> Unit
        }
    }

    /** Dispatch a command from the dedicated Text Editing D-pad pane through the live key handler. */
    fun dispatchTextEditAction(action: TextEditPanel.Action, selecting: Boolean) {
        if (!::_keyeventhandler.isInitialized) return
        val shiftMeta = if (TextEditPanel.extendsSelection(action, selecting)) {
            KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        } else {
            0
        }
        when (action) {
            TextEditPanel.Action.UP -> {
                _receiverBridge.handle_non_text_input()
                _keyeventhandler.send_key_down_up(KeyEvent.KEYCODE_DPAD_UP, shiftMeta)
            }
            TextEditPanel.Action.DOWN -> {
                _receiverBridge.handle_non_text_input()
                _keyeventhandler.send_key_down_up(KeyEvent.KEYCODE_DPAD_DOWN, shiftMeta)
            }
            TextEditPanel.Action.LEFT -> {
                _receiverBridge.handle_non_text_input()
                _keyeventhandler.send_key_down_up(KeyEvent.KEYCODE_DPAD_LEFT, shiftMeta)
            }
            TextEditPanel.Action.RIGHT -> {
                _receiverBridge.handle_non_text_input()
                _keyeventhandler.send_key_down_up(KeyEvent.KEYCODE_DPAD_RIGHT, shiftMeta)
            }
            TextEditPanel.Action.LINE_START -> {
                _receiverBridge.handle_non_text_input()
                _keyeventhandler.send_key_down_up(KeyEvent.KEYCODE_MOVE_HOME, shiftMeta)
            }
            TextEditPanel.Action.LINE_END -> {
                _receiverBridge.handle_non_text_input()
                _keyeventhandler.send_key_down_up(KeyEvent.KEYCODE_MOVE_END, shiftMeta)
            }
            TextEditPanel.Action.BACKSPACE -> {
                _receiverBridge.handle_non_text_input()
                _keyeventhandler.send_key_down_up(KeyEvent.KEYCODE_DEL, 0)
            }
            TextEditPanel.Action.UNDO ->
                _keyeventhandler.key_up(KeyValue.getKeyByName("undo"), Pointers.Modifiers.EMPTY, false)
            TextEditPanel.Action.SELECT_ALL ->
                _keyeventhandler.key_up(KeyValue.getKeyByName("selectAll"), Pointers.Modifiers.EMPTY, false)
            TextEditPanel.Action.CUT ->
                _keyeventhandler.key_up(KeyValue.getKeyByName("cut"), Pointers.Modifiers.EMPTY, false)
            TextEditPanel.Action.COPY ->
                _keyeventhandler.key_up(KeyValue.getKeyByName("copy"), Pointers.Modifiers.EMPTY, false)
            TextEditPanel.Action.PASTE ->
                _keyeventhandler.key_up(KeyValue.getKeyByName("paste"), Pointers.Modifiers.EMPTY, false)
        }
    }

    /** Persist the selected Unicode text font and update the live Config snapshot immediately. */
    fun setTextFontStyle(style: TextFontStyle.Style) {
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putString(TextFontStyle.PREF_KEY, style.id)
            .apply()
        _config?.text_font_style = style.id
    }

    /** Move the shrunken keyboard to the other edge (`one_handed_side` command). */
    fun switchOneHandedSide() {
        val next = OneHandedConfig.otherSide(OneHandedConfig.parseSide(_config?.one_handed_side))
        // Naming the key constant at the write site is not just tidiness: SettingsSurfaceDriftTest's
        // F-8 scan resolves `const val` names to find a key's writers, and a generic
        // `writePref(key, value)` helper reads as having none, so the key would be reported as a
        // live preference nothing can change.
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putString(OneHandedConfig.PREF_SIDE, OneHandedConfig.serializeSide(next))
            .apply()
    }

    /**
     * Both writers above rely on the existing chain to apply the change: ConfigurationManager
     * refreshes [Config], then [onSharedPreferenceChanged] reaches
     * `PreferenceUIUpdateHandler.updateOneHanded`, so the open keyboard changes with no IME restart
     * and no second code path that could disagree with what Settings writes.
     *
     * That "then" is enforced, not assumed: this service is the manager's after-refresh listener
     * (see onCreate). While it was a SharedPreferences listener of its own it could run before
     * the refresh, apply the old value and never be run again — the toggle did nothing, and the
     * stop control could not undo it because writing `false` over `false` notifies nobody.
     */
    private fun setOneHandedEnabled(enabled: Boolean) {
        DirectBootAwarePreferences.get_shared_preferences(this).edit()
            .putBoolean(OneHandedConfig.PREF_ENABLED, enabled)
            .apply()
        _config?.one_handed_enabled = enabled
    }

    /** gh #175: collapse the keyboard to [style] until it is tapped or hidden. */
    fun minimizeKeyboard(style: MinimizedStyle) {
        _minimizer.minimize(style) { view ->
            (view as MinimizedKeyboardView).bind(style, _keyboardView.getTheme())
        }
    }

    // =========================================================================
    // Quick Settings tile (KeyboardTileService). The tile runs in this process on the main
    // thread and reaches this service through [getInstance], which is set in onCreate and
    // cleared in onDestroy, so the tile never holds the service past its lifetime.
    // =========================================================================

    /** Tile bookkeeping: the last visible form, the hide time and a deferred show. */
    private val _tileShow = TileShowSession()

    /**
     * Whether the IME window is on screen, from onWindowShown / onWindowHidden. Read through
     * [isTileWindowVisible], which also requires `isInputViewShown()`.
     */
    private var _windowVisible = false

    /** The editor the input view was last started for (onStartInputView). */
    private var _viewEditor: EditorRef? = null

    /** Deferred-show requests sent since the tile armed the current one (for the log). */
    private var _tileShowAttempts = 0

    /**
     * The form the window had at the last onFinishInputView, captured before the minimizer
     * resets: hideWindow runs onFinishInputView (which expands a minimized keyboard) before
     * onWindowHidden, so onWindowHidden alone would see the full keyboard. Cleared by
     * onStartInputView, so a capture from an earlier field switch is never reused; see
     * [hiddenForm].
     */
    private var _formAtFinishView: VisibleForm? = null

    /**
     * The form the window had as it hid: the live minimized style when the input view was not
     * finished first (hideWindow skips onFinishInputView when the view had not started), else
     * the capture made just before the reset, else the full keyboard.
     */
    private fun hiddenForm(): VisibleForm =
        _minimizer.style?.let { VisibleForm.Minimized(it) } ?: _formAtFinishView ?: VisibleForm.Full

    /**
     * Both visibility signals must agree: on the Saga the platform's own flags disagreed
     * (`mIsInputViewShown=true` with `mDecorViewVisible=false` on the home screen, 2026-10-20),
     * so one stale signal must never read as "the keyboard is showing".
     */
    private fun isTileWindowVisible(): Boolean = _windowVisible && isInputViewShown

    /** The editor input is bound to now, or null when input has not started / no connection. */
    private fun currentEditorRef(): EditorRef? {
        if (!currentInputStarted || currentInputConnection == null) return null
        return editorRefOf(currentInputEditorInfo)
    }

    private fun editorRefOf(info: EditorInfo?): EditorRef? = info?.let {
        EditorRef(
            packageName = it.packageName,
            fieldId = it.fieldId,
            typeNull = (it.inputType and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_NULL,
        )
    }

    /** Verbose-build-only tile diagnostics (logcat tag [TILE_TAG]). */
    private fun tileLog(message: () -> String) {
        if (BuildConfig.ENABLE_VERBOSE_LOGGING) Log.d(TILE_TAG, message())
    }

    /** The deferred-show retry loop; posted on [_handler], removed in onDestroy. */
    private val _tileShowTick = object : Runnable {
        override fun run() {
            val visible = isTileWindowVisible()
            when (_tileShow.tick(android.os.SystemClock.uptimeMillis(), visible)) {
                TileShowSession.Tick.REQUEST_SHOW -> {
                    _tileShowAttempts++
                    requestShowFromTile()
                    tileLog {
                        "retry #$_tileShowAttempts: requestShowSelf sent " +
                            "(started=$currentInputStarted editor=${currentEditorRef()})"
                    }
                    _handler.postDelayed(this, TileShowSession.RETRY_INTERVAL_MS)
                }
                TileShowSession.Tick.EXPIRED ->
                    tileLog { "deferred show expired after $_tileShowAttempts attempts, never shown" }
                TileShowSession.Tick.IDLE ->
                    tileLog { "retry loop stopped (visible=$visible pending=${_tileShow.hasPending})" }
            }
        }
    }

    /** The input window as the Quick Settings tile sees it. Main thread. */
    fun tileSnapshot(): TileWindowSnapshot = TileWindowSnapshot(
        windowVisible = isTileWindowVisible(),
        minimized = _minimizer.style != null,
        current = currentEditorRef(),
        lastVisible = _tileShow.lastVisible,
        lastEditor = _tileShow.lastEditor,
        hiddenAgeMs = _tileShow.hiddenAgeMs(android.os.SystemClock.uptimeMillis()),
        dismissedByUser = _tileShow.dismissedByUser,
    )

    /**
     * Logs one tile decision with every input (verbose builds), so a device run can be read
     * from logcat alone. [source] is "tap" or "label".
     */
    fun logTileDecision(source: String, isCurrentIme: Boolean, snapshot: TileWindowSnapshot, action: KeyboardTileAction) {
        tileLog {
            "$source: currentIme=$isCurrentIme $snapshot " +
                "flags(windowShownCb=$_windowVisible isInputViewShown=$isInputViewShown) -> $action"
        }
    }

    /**
     * Tile tap while the keyboard shows: minimize to the style last used by a minimize
     * command ([KeyboardMinimizer.lastStyle], the floating button before any), the same path
     * the `minimize_bar` / `minimize_fab` commands take.
     */
    fun minimizeFromTile() {
        _tileShow.cancel()
        minimizeKeyboard(_minimizer.lastStyle)
    }

    /** Tile tap while minimized: the same expand the bar or button itself performs. */
    fun restoreFromTile() {
        _tileShow.cancel()
        _minimizer.expand()
    }

    /**
     * Tile tap while the keyboard is hidden: arm a deferred show for [action]
     * ([KeyboardTileDecision.showTargetFor]) and start the retry loop. The first request goes
     * out at once (it works when the shade does not hold focus, e.g. `cmd statusbar
     * click-tile`); while the shade is open the system ignores it, and the loop keeps asking
     * until the app is focused again after the shade collapses. [onWindowShown] then applies
     * the requested form. The request is bound to the app the keyboard was last shown in.
     */
    fun showFromTile(action: KeyboardTileAction) {
        val target = KeyboardTileDecision.showTargetFor(action, _minimizer.lastStyle) ?: return
        val editorPackage = _tileShow.lastEditor?.packageName ?: currentEditorRef()?.packageName
        _tileShow.request(target, editorPackage, android.os.SystemClock.uptimeMillis())
        _tileShowAttempts = 0
        tileLog { "deferred show armed: $target for $editorPackage" }
        _handler.removeCallbacks(_tileShowTick)
        _tileShowTick.run()
    }

    /**
     * Ask the system to show this IME. API 28+ has [requestShowSelf]; older releases take the
     * IME window token. The system ignores either while no client is focused.
     */
    private fun requestShowFromTile() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            requestShowSelf(0)
        } else {
            val token = window?.window?.attributes?.token ?: return
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
            @Suppress("DEPRECATION")
            imm.showSoftInputFromInputMethod(token, 0)
        }
    }

    /**
     * The user's own hide_keyboard key: marks the hide as a dismissal (so the tile does not
     * read it as the shade's) before asking the system to hide the window.
     */
    fun hideKeyboardByUser() {
        _tileShow.noteUserDismiss()
        requestHideSelf(0)
    }

    override fun onWindowShown() {
        super.onWindowShown()
        _windowVisible = true
        _handler.removeCallbacks(_tileShowTick)
        val target = _tileShow.onWindowShown()
        tileLog { "onWindowShown: editor=$_viewEditor apply=$target after $_tileShowAttempts attempts" }
        when (target) {
            is ShowTarget.Minimized -> minimizeKeyboard(target.style)
            ShowTarget.Full -> _minimizer.expand()
            null -> Unit
        }
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        _windowVisible = false
        val form = hiddenForm()
        _tileShow.onWindowHidden(form, _viewEditor, android.os.SystemClock.uptimeMillis())
        tileLog { "onWindowHidden: form=$form editor=$_viewEditor byUser=${_tileShow.dismissedByUser}" }
    }

    /**
     * Back while the keyboard shows is the user dismissing it (marked for the tile); any
     * hardware key while a deferred show is armed means the user is typing: drop the show.
     */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK && isTileWindowVisible()) _tileShow.noteUserDismiss()
        if (_tileShow.hasPending) tileLog { "deferred show cancelled by key $keyCode" }
        _tileShow.onUserInput()
        return super.onKeyDown(keyCode, event)
    }

    /**
     * The floating button leaves the app the whole screen (content insets at the window's
     * bottom) and takes touches only on the button itself, so the rest of the strip it sits in
     * passes taps and scrolls through to the app. The bar keeps the default insets: the app is
     * resized to sit above it.
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val view = _minimizer.minimized as? MinimizedKeyboardView ?: return
        val plan = tribixbite.cleverkeys.minimize.MinimizedInsets.plan(
            _minimizer.style, view.isAttachedToWindow
        ) { view.rootView.height } ?: return
        outInsets.contentTopInsets = plan.topInsets
        outInsets.visibleTopInsets = plan.topInsets
        if (plan.touchRegionOnly) {
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            view.touchableArea(_touchableRect)
            outInsets.touchableRegion.set(_touchableRect)
        }
    }

    private val _touchableRect = android.graphics.Rect()

    override fun updateFullscreenMode() {
        super.updateFullscreenMode()
        updateSoftInputWindowLayoutParams()
    }

    /**
     * Updates soft input window layout parameters for IME.
     *
     * v1.32.375: Window layout management extracted to WindowLayoutUtils (Kotlin).
     * Configures edge-to-edge display, window height, input area height, and gravity.
     */
    private fun updateSoftInputWindowLayoutParams() {
        val window = window?.window ?: return
        val inputArea = window.findViewById<View>(android.R.id.inputArea)
        WindowLayoutUtils.updateSoftInputWindowLayoutParams(window, inputArea, isFullscreenMode)
        // Folded here, not at the two call sites, because this private wrapper is the one choke
        // point every window-params update passes through -- the same reasoning that put the
        // incognito fold in Config's computed reads instead of its callers.
        WindowLayoutUtils.applyFloatingWindowLayoutParams(window, currentFloatingWindow())
    }

    override fun onCurrentInputMethodSubtypeChanged(subtype: InputMethodSubtype) {
        // gh #160: pass the DELIVERED subtype through — re-deriving via the IMM inside this
        // callback can return the old subtype, and tag-only matching aliases duplicate
        // languageTags (ar/ar_TN); either way the switch was invisible.
        refreshSubtypeImm(changedTo = subtype)
        _keyboardView.setKeyboard(current_layout())
        // REMOVED: Redundant layout update - now handled exclusively by PredictionViewSetup's GlobalLayoutListener
        // This eliminates double initialization and input lag on app switches
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // CRITICAL: Refresh config when orientation changes to update landscape/portrait margins
        // Without this, landscape margins are never applied because Config.orientation_landscape
        // isn't updated when the device rotates
        refresh_config()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // Is this report only the caret arriving where a letter just typed put it? Asked of
        // every report, before anything filters them, so the bookkeeping never misses one
        // (TypedLetterEcho). The answer changes one thing: how soon the editor is re-read below.
        val afterTypedLetter = _contextTracker.noteSelection(newSelStart, newSelEnd)
        // The suggestion band is held open while a field is typed in and let go when the caret
        // is back at the very start (the field was emptied). Uses the position just reported:
        // no call to the app. False on an ordinary keystroke, so nothing is resized then.
        if (_stripBand.onCaret(newSelStart, newSelEnd, _suggestionBar?.hasSuggestions() == true)) {
            applyStripHeight(_suggestionBar?.ownsRow() == true)
        }
        // The row's dimmed placeholder echoes the word before the caret. This is the one place
        // that already knows where the caret is, so the bar is told here and does the (bounded,
        // but blocking) read itself, only when the row has no suggestions to show instead.
        // Nothing is resized: the row keeps its height whether or not the word changes.
        if (newSelStart != oldSelStart || newSelEnd != oldSelEnd) {
            _suggestionBar?.onCaretMoved(_readBeforeCaret)
        }
        // Selection UI sees every callback, including ranges owned by a suffix
        // edit. Only manual/unowned movement reaches phrase and cursor tracking.
        _keyeventhandler.selection_updated(oldSelStart, newSelStart)
        if ((oldSelStart == oldSelEnd) != (newSelStart == newSelEnd)) {
            _keyboardView.set_selection_state(newSelStart != newSelEnd)
        }
        _suggestionHandler.onEditorSelectionChanged(newSelStart, newSelEnd) {
            _keyboardView.onContinuousSelectionChanged(newSelStart, newSelEnd)

            // Cursor prediction sync applies only to collapsed, moved selections.
            if (newSelStart == newSelEnd && oldSelStart != newSelStart) {
                _inputCoordinator.onCursorMoved(
                    newPosition = newSelStart,
                    ic = currentInputConnection,
                    language = _config?.primary_language ?: "en",
                    editorInfo = currentInputEditorInfo,
                    afterTypedLetter = afterTypedLetter
                )
            }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // One or two lines of numbers per showing (LatencyMeter): durations and counts only,
        // never text. This is the channel the emulator smoke test reads.
        // On unless someone lowers the tag (`setprop log.tag.CKLatency WARN`).
        if (Log.isLoggable(LatencyMeter.TAG, Log.INFO)) {
            for (line in LatencyMeter.sessionEnd()) Log.i(LatencyMeter.TAG, line)
        } else {
            LatencyMeter.sessionEnd()
        }
        _keyboardView.cancelContinuousSwipe()
        _suggestionHandler.onEditorSessionChanged()
        super.onFinishInputView(finishingInput)
        // Tile: remember the form the keyboard had, before the reset below expands it.
        _formAtFinishView = _minimizer.style?.let { VisibleForm.Minimized(it) } ?: VisibleForm.Full
        // gh #175: a minimized keyboard comes back full size the next time it is shown.
        _minimizer.reset()
        _keyboardView.reset()

        // Clear suggestions to prevent stale state/crashes on app switch. The field's own text
        // goes first, so clearing the row neither echoes it nor asks the app for it again.
        _suggestionBar?.onFieldLeft()
        _suggestionBar?.clearSuggestions()

        // v1.2.6: Cancel any pending cursor sync
        _inputCoordinator.cancelPendingCursorSync()

        // W5 (audit 2026-09-26): the word typed right before leaving the field ("…see you" +
        // tap elsewhere) never passed through a space/punctuation completion. Learn it through
        // the normal gated funnel (password/incognito/master all apply) BEFORE the tracker is
        // cleared and the learned stores are checkpointed below.
        if (::_suggestionHandler.isInitialized) {
            _suggestionHandler.flushTypedWordOnFinishInput(currentInputConnection)
        }

        // Clear prediction context to prevent cross-app text leaking
        // (e.g., typing "t" in app A then "h" in app B showing "th" predictions)
        _contextTracker.clearAll()

        // Checkpoint learned data (context LM bigrams + user vocabulary) — the
        // natural "user left the field" moment. Async debounced-store flush;
        // no-op when nothing is dirty (2026-08-06 persistence fix).
        _predictionCoordinator?.flushLearnedData()

        // Reset content pane state (hide emoji/clipboard if open)
        _receiver?.resetContentPaneState()
    }

    // ==================== Inline Autofill Support (API 30+) ====================
    // These callbacks enable seamless password manager integration without button presses.
    // The system automatically calls these when focusing on autofill-enabled fields.

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: android.os.Bundle): android.view.inputmethod.InlineSuggestionsRequest? {
        // Always allow inline autofill suggestions when the feature is available

        return try {
            tribixbite.cleverkeys.autofill.InlineAutofillUtils.createInlineSuggestionsRequest(this)
        } catch (e: Exception) {
            android.util.Log.e("CleverKeysService", "Failed to create inline suggestions request", e)
            null
        }
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: android.view.inputmethod.InlineSuggestionsResponse): Boolean {
        // Always handle inline autofill suggestions when available

        val inlineSuggestions = response.inlineSuggestions
        if (inlineSuggestions.isEmpty()) {
            return false
        }

        return try {
            val inlineSuggestionView = tribixbite.cleverkeys.autofill.InlineAutofillUtils.createView(
                inlineSuggestions,
                this
            )

            // Display inline autofill suggestions in the suggestion bar
            _suggestionBar?.setInlineAutofillView(inlineSuggestionView)

            true
        } catch (e: Exception) {
            android.util.Log.e("CleverKeysService", "Failed to display inline suggestions", e)
            false
        }
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        // NOTE: ConfigurationManager is the ONLY SharedPreferences listener and handles the
        // config refresh. It then calls this method (setAfterRefreshListener in onCreate), so
        // everything below may rely on Config already holding the new value for [key].
        // (v1.32.412: Delegated to PreferenceUIUpdateHandler)

        // Skip if keyboard components aren't initialized yet (happens when SettingsActivity
        // triggers preference changes before keyboard has been used)
        if (!::_layoutBridge.isInitialized) {
            return
        }

        // Initialize handler lazily (depends on components that may not exist yet)
        if (_preferenceUIUpdateHandler == null) {
            // Language reloads are not here: they go through ActiveLanguageSync from
            // onConfigChanged (GH #186/#61), which also sees layout switches.
            _preferenceUIUpdateHandler = PreferenceUIUpdateHandler.create(
                _config,
                _layoutBridge,
                { _keyboardView },
                { _suggestionBar },
                { _keyboardToolbar },
                { _oneHandedRoot }
            )
        }

        _preferenceUIUpdateHandler?.handlePreferenceChange(key)

        // Floating state lives on this service (the wrapper root and the window geometry), not in
        // PreferenceUIUpdateHandler, so it is applied here where both are reachable.
        if (key == FloatingConfig.PREF_ENABLED || key == FloatingConfig.PREF_WIDTH_PERCENT ||
            key == FloatingConfig.PREF_X_FRACTION || key == FloatingConfig.PREF_Y_FRACTION) {
            applyFloatingToOpenKeyboard()
        }
        // Split mode needs no service-side state: the next draw and the next hit-test both read
        // the geometry params fresh, so a relayout is all the change requires.
        // The strip's band is service-side state (topPane lives here), so the toggle applies
        // straight away rather than on the next suggestion update.
        if (key == "suggestion_strip_always_visible") {
            applyStripHeight(_suggestionBar?.ownsRow() == true)
        }
        // The toolbar's commands are the strip's ends in the one-row layout, and whether the
        // toolbar exists at all decides which view owns the band, so both are re-applied here.
        if (key == ToolbarConfig.PREF_ENABLED || key == ToolbarConfig.PREF_KEYS) {
            wireStripRowEnds()
            applyStripHeight(_suggestionBar?.ownsRow() == true)
        }
        if (key == SplitConfig.PREF_ENABLED || key == SplitConfig.PREF_GAP_PERCENT) {
            // Split holds no service-side state: the next draw and the next hit-test both read
            // the geometry params fresh, so all the change needs is a redraw. The service is not
            // a View, so ask the keyboard for one.
            if (::_keyboardView.isInitialized) _keyboardView.invalidate()
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean {
        /* Entirely disable fullscreen mode. */
        return false
    }

    /** Not static */
    // v1.32.368: Receiver inner class removed - functionality moved to KeyboardReceiver class

    /**
     * Gets connection token for IME operations.
     * (v1.32.368: Made public for KeyboardReceiver)
     */
    fun getConnectionToken(): IBinder? {
        return window?.window?.attributes?.token
    }

    /**
     * Gets current configuration.
     * (v1.32.368: Added for KeyboardReceiver)
     */
    fun getConfig(): Config? {
        return _config
    }

    // v1.32.349: showDateFilterDialog() moved to ClipboardManager (now showFilterDialog())

    // SuggestionBar.OnSuggestionSelectedListener implementation
    /**
     * Update context with a completed word
     * (v1.32.361: Delegated to SuggestionHandler)
     *
     * NOTE: This is a legacy helper method. New code should use
     * _contextTracker.commitWord() directly with appropriate PredictionSource.
     */
    private fun updateContext(word: String) {
        _suggestionHandler.updateContext(word)
    }

    // Suggestion/Prediction Methods (v1.32.406: Delegated to SuggestionBridge)
    // WP9 R-1 step 6: the dead handlePredictionResults chain (service → bridge → SH's legacy
    // auto-inserting entry; zero callers) was deleted — swipe results flow only through
    // InputCoordinator → SuggestionHandler.handleSwipePredictionResults.

    override fun onSuggestionSelected(word: String) {
        _suggestionBridge.onSuggestionSelected(word)
    }

    fun handleRegularTyping(text: String) {
        _suggestionBridge.handleRegularTyping(text)
    }

    fun handleBackspace() {
        _suggestionBridge.handleBackspace()
    }

    fun handleNonTextInput() {
        _suggestionBridge.handleNonTextInput()
    }

    fun handleDeleteLastWord() {
        _suggestionBridge.handleDeleteLastWord()
    }

    /**
     * Trigger a keyboard event (like SWITCH_FORWARD) from external callers.
     * Used by custom short swipe mappings for layout switching.
     * (v1.33.x: Added for short swipe customization support)
     */
    fun triggerKeyboardEvent(event: KeyValue.Event) {
        _receiver?.handle_event_key(event)
    }

    // Keyboard dimension helpers (the NeuralLayoutBridge indirection was deleted with the
    // neural engine on 2026-08-18 — KeyboardDimensionsHelper is called directly).
    private fun calculateDynamicKeyboardHeight(): Float =
        _keyboardDimensionsHelper.calculateDynamicKeyboardHeight()

    private fun getUserKeyboardHeightPercent(): Int =
        _keyboardDimensionsHelper.getUserKeyboardHeightPercent()

    // Called by Keyboard2View when swipe typing completes.
    // wasShiftActive (v1.32.926): shift state for capitalize-first-letter;
    // wasShiftLocked (v1.33.8): caps-lock state for ALL CAPS.
    fun cancelContinuousSwipe() { _keyboardView.cancelContinuousSwipe() }

    /** Drop destructive ownership after an editor-verification failure in a phrase. */
    fun onContinuousCommitRejected() { _suggestionHandler.onExplicitEdit() }

    /** The verified separator belongs to the same word; do not learn it again. */
    fun appendContinuousSeparator(ic: android.view.inputmethod.InputConnection,
        info: android.view.inputmethod.EditorInfo, word: String, ownsSession: () -> Boolean): Boolean =
        _suggestionHandler.appendContinuousSeparator(ic, info, word, ownsSession)

    fun handleSwipeTyping(
        swipedKeys: List<KeyboardData.Key>,
        swipePath: List<android.graphics.PointF>,
        timestamps: List<Long>,
        wasShiftActive: Boolean = false,
        wasShiftLocked: Boolean = false,
        control: InputCoordinator.SwipeCommitControl? = null,
        /** CTC-only unsmoothed trace (+ lift sample); null → CTC uses [swipePath]. */
        ctcTrace: RawSwipeTrace? = null,
    ) {
        // v1.32.350: Delegated to InputCoordinator
        val ic = currentInputConnection
        val editorInfo = currentInputEditorInfo
        _inputCoordinator.handleSwipeTyping(swipedKeys, swipePath, timestamps, ic, editorInfo, resources, wasShiftActive, wasShiftLocked, control, ctcTrace)
    }

    /**
     * Inflates a view with the current theme.
     * (v1.32.368: Made public for KeyboardReceiver)
     * (v1.32.500: Stamps _currentViewThemeId for stale view detection)
     */
    fun inflate_view(layout: Int): View {
        val themeId = _config?.theme ?: 0
        // Stamp the theme ID when inflating keyboard layout (for stale view detection in onStartInputView)
        if (layout == R.layout.keyboard) {
            _currentViewThemeId = themeId
            _currentViewThemeName = _config?.themeName ?: ""
        }
        return View.inflate(ContextThemeWrapper(this, themeId), layout, null)
    }

    // ARC-084 (2026-08-29): updateCGRPredictions/checkCGRPredictions were re-exported here
    // for "Keyboard2View's CGR store/clear path" — a path whose store had no caller. The
    // whole chain is deleted; pinned by DeadPlumbingDriftTest.

    // ARC-099 (2026-08-30): three pass-throughs to the KeyboardDimensionsHelper "legacy"
    // swipe-prediction methods were re-exported here with zero callers of their own — the
    // only thing that made those helpers reachable by the linker. Whole chain deleted;
    // pinned by DeadPlumbingDriftTest.

    /**
     * Show a temporary message in the suggestion bar.
     * Used for feedback when Toast is suppressed (Android 13+ IME restrictions).
     *
     * @param message The message to display
     * @param durationMs How long to show the message (default 1500ms)
     * @since v1.2.0
     */
    fun showSuggestionBarMessage(message: String, durationMs: Long = 1500L) {
        _suggestionBar?.showTemporaryMessage(message, durationMs)
    }

    /**
     * Show or hide the row of keys, without removing it (2026-11-13).
     *
     * The clipboard pane takes the whole keyboard, keys included, so the keys stop being drawn
     * while it is open; they are hidden rather than removed because the typing state (shift, the
     * active layer, a swipe in progress) lives in that view. The service owns the view, so this is
     * the one door to it — the receiver asks, it does not reach in.
     */
    fun setKeysVisible(visible: Boolean) {
        _keyboardView.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /**
     * Put the single row above the keys back the way the strip wants it, after a pane has
     * closed and handed the band back.
     *
     * The clipboard, emoji and GIF panes own the band while they are open, and the row is left
     * exactly as it was for as long as they are ([applyStripHeight] never fights the pane). Once
     * the pane closes, the strip may be empty — an empty field with a fresh editor, say — and the
     * toolbar has to come back, or the keyboard would sit with a blank 40 dp band where its
     * commands were.
     */
    fun restoreRowAfterPane() {
        applyStripHeight(_suggestionBar?.ownsRow() == true)
    }

    /**
     * The height the row above the keys occupies, for [KeyboardReceiver.hideContentPane] when it
     * puts the row back after a pane.
     *
     * Since 2026-11-13 that is simply the row's full height: the owner chose a keyboard whose
     * height never changes while typing, and the row fills itself with the word before the caret
     * when it has no suggestions (SuggestionStripBandPolicy). A keyboard BUILT without a row
     * (prediction and swipe typing both off) still has none, which is the only zero left.
     */
    fun suggestionStripHeight(fullHeightPx: Int): Int = if (fullHeightPx > 0) fullHeightPx else 0

    /** Keeps the strip's band open for the rest of a field once it has been typed in; see the class. */
    private val _stripBand = StripBandLatch()

    /**
     * Size the row above the keys.
     *
     * Since 2026-11-13 the row keeps its full height ALL the time, which is the owner's chosen
     * answer to *"it still moves when typing. Moving up and down when I start typing."* Every
     * change of this height changes the height of the whole keyboard, and the platform then makes
     * the app behind the keyboard lay itself out again — on the same UI thread that is trying to
     * show the letter just typed. With the height fixed, that never happens, while the row is
     * never blank: the bar fills it with the word before the caret or the swipe hint
     * (SuggestionStripBandPolicy).
     *
     * The strip's own band is therefore no longer reserved-or-collapsed by occupancy, and
     * [StripBandLatch] is not consulted here any more: the latch still tells the service which
     * fields have been typed in (the write-up and its tests describe it), but the row's height is
     * the same either way. The `always visible` preference **is** consulted, and not for height:
     * ON keeps the row for the strip when the strip is empty, so the toolbar does not take it.
     * Before that it was read only by its own preference-change handler, which meant the switch on
     * screen changed nothing at all.
     */
    /**
     * Size the row above the keys, and give it to whichever of the two live in it.
     *
     * One row, not two (2026-11-25, the owner's Gboard comparison): the toolbar and the
     * suggestion strip are the same 40 dp band. Whichever is up, the keyboard is exactly one
     * row taller than its keys, and the total keyboard height never changes between them —
     * only the band's content does:
     *  - strip has content (suggestions, message, password toggle, the echoed word) → the strip
     *    fills the band and carries the toolbar's two end commands itself, so the full toolbar
     *    row steps aside ([KeyboardToolbar.setHiddenForStrip]);
     *  - strip has nothing to say → the band collapses to nothing and the full toolbar takes the
     *    row, which is Gboard's empty-field state.
     *
     * Before 2026-11-28 both rows were always visible, one stacked on the other, which is what
     * the owner's screenshots showed as "doesn't look right".
     *
     * A keyboard with the toolbar switched off keeps the old behaviour: the strip keeps the band
     * (collapsing it would leave nothing above the keys).
     */
    private fun applyStripHeight(occupied: Boolean) {
        val top = _topPane ?: return
        // Pane mode (clipboard, emoji, GIF) owns the band's height; never fight it. The toolbar
        // stays as it was for that mode, which is what the shipped clipboard layout assumes.
        if (top.childCount > 0 && top.getChildAt(0) !== _scrollView) return
        val full = _stripFullHeightPx
        if (full <= 0) return
        val toolbar = _keyboardToolbar
        val toolbarCanFill = toolbar?.canOwnRow() == true
        // With no toolbar to hand the row to, the strip always keeps the band. And the
        // `Always Show Suggestion Strip` switch keeps it there even when the strip is empty, which
        // is exactly what that switch's description promises -- it used to be read nowhere but its
        // own preference-change handler, so turning it on changed nothing.
        val stripTakesRow = SuggestionStripPolicy.stripTakesRow(
            occupied = occupied,
            toolbarCanFill = toolbarCanFill,
            alwaysVisible = _config?.suggestion_strip_always_visible
                ?: Defaults.SUGGESTION_STRIP_ALWAYS_VISIBLE
        )
        toolbar?.setHiddenForStrip(stripTakesRow)
        val target = if (stripTakesRow) full else 0
        if (top.layoutParams.height != target) {
            top.layoutParams.height = target
            top.requestLayout()
        }
    }

    /**
     * Give the strip the two commands that bracket Gboard's suggestion row: the tools
     * affordance on the left, the microphone on the right. Called whenever the toolbar's
     * configuration can have changed, since the tools end exists only while the toolbar does.
     */
    private fun wireStripRowEnds() {
        val toolbar = _keyboardToolbar ?: return
        val bar = _suggestionBar ?: return
        val (start, end) = toolbar.rowEnds()
        bar.setRowEnds(start, end) { name -> toolbar.dispatchCommand(name) }
    }

    /** The read the bar makes when it has nothing else to show (SuggestionBar.onCaretMoved). */
    private val _readBeforeCaret: () -> CharSequence? = { textBeforeCaret(NEEDED_BEFORE_CHARS) }

    /**
     * The dimmed word in the row was tapped: put the caret back at its end, past any spaces or
     * punctuation typed since. Moves the caret only, and does nothing in an app that will not
     * say where the caret is (terminals) or while text is selected.
     */
    private fun moveCaretToEndOfLastWord() {
        val back = SuggestionStripBandPolicy.charsAfterLastWord(textBeforeCaret(NEEDED_BEFORE_CHARS))
        if (back <= 0) return
        val ic = currentInputConnection ?: return
        val text = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        if (text.selectionStart != text.selectionEnd) return
        val target = text.startOffset + text.selectionStart - back
        if (target >= 0) ic.setSelection(target, target)
    }

    /**
     * The characters before the caret that the row's placeholder needs: enough for the longest
     * word it will echo (SuggestionStripBandPolicy.MAX_WORD_CHARS) plus the space before it.
     * Null when the app will not report them, which is what the bar treats as "nothing to echo".
     */
    private fun textBeforeCaret(maxChars: Int): CharSequence? {
        val ic = currentInputConnection ?: return null
        return try {
            ic.getTextBeforeCursor(maxChars, 0)
        } catch (e: Exception) {
            null
        }
    }

    // Check if default IME, show notification if not (v1.32.377: Delegated to IMEStatusHelper)
    private fun checkAndPromptDefaultIME() {
        val prefs = DirectBootAwarePreferences.get_shared_preferences(this)
        IMEStatusHelper.checkAndPromptDefaultIME(this, _handler, prefs, packageName, javaClass.name)
    }

    // v1.32.341: loadContractionMappings() method removed - functionality moved to ContractionManager class
}
