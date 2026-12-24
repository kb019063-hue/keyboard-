package tribixbite.cleverkeys

import android.graphics.drawable.RippleDrawable
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tribixbite.cleverkeys.a11y.KeyboardGeometry

/**
 * The real keyboard, on screen, typed on with real touches (2026-12-22): the round-13 fixes that
 * live in views and so have no JVM test. Run by `scripts/ci/instrumented.sh` on every push.
 *
 * Every wait polls for the state it needs; there is no fixed sleep an assertion depends on.
 */
@RunWith(AndroidJUnit4::class)
class LiveKeyboardInstrumentedTest {

    @get:Rule
    val showImeWithHardKeyboard = ShowImeWithHardKeyboardRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs get() = DirectBootAwarePreferences.get_shared_preferences(context)

    private lateinit var scenario: ActivityScenario<ClipboardEditTestActivity>
    private lateinit var plain: EditText
    private lateinit var password: EditText
    private lateinit var secondPassword: EditText
    private var savedPrefs: Map<String, Any?> = emptyMap()

    @Before
    fun setUp() {
        savedPrefs = prefs.all.filterKeys { it in TOUCHED_KEYS }
        prefs.edit().putBoolean("word_prediction_enabled", true).commit()
        val component = "${context.packageName}/tribixbite.cleverkeys.CleverKeysService"
        shell("ime enable $component")
        shell("ime set $component")

        scenario = ActivityScenario.launch(ClipboardEditTestActivity::class.java)
        scenario.onActivity { activity ->
            val visiblePassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            plain = EditText(activity).apply { inputType = InputType.TYPE_CLASS_TEXT }
            password = EditText(activity).apply { inputType = visiblePassword }
            secondPassword = EditText(activity).apply { inputType = visiblePassword }
            activity.setContentView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                for (field in listOf(plain, password, secondPassword)) {
                    addView(field, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
            })
            activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        }
    }

    @After
    fun tearDown() {
        onMain { receiver()?.closeOpenPane() }
        prefs.edit().apply {
            TOUCHED_KEYS.forEach { remove(it) }
            savedPrefs.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                }
            }
        }.commit()
        if (::scenario.isInitialized) scenario.close()
    }

    // ------------------------------------------------------------------ the password row

    /** Round 13, #3: the next password field used to open with the first password in the row. */
    @Test
    fun aSecondPasswordFieldDoesNotShowTheFirstPassword() {
        focus(password)
        typeKeys("abc")
        waitUntil("the row follows the password field") { barPassword() == "abc" }

        focus(secondPassword)

        waitUntil("the row forgets the first password") { barPassword().isEmpty() }
        typeKeys("x")
        waitUntil("the row shows only the second field") { barPassword() == "x" }
    }

    @Test
    fun anOrdinaryFieldAfterAPasswordHoldsNoneOfIt() {
        focus(password)
        typeKeys("abc")
        waitUntil("the row follows the password field") { barPassword() == "abc" }

        focus(plain)

        waitUntil("the password is gone from the row") { barPassword().isEmpty() }
    }

    // ------------------------------------------------------------------ panes

    /** Round 13, #1 and #2: the keys come up under the search field, and type into it. */
    @Test
    fun clipboardSearchIsTypedOnTheKeyboard() {
        focus(plain)
        send(KeyValue.Event.SWITCH_CLIPBOARD)
        click(R.id.clipboard_search_toggle)
        waitUntil("the keys are drawn under the pane") { keysShown() }

        typeKeys("cat")

        waitUntil("the query is typed: '${textOf(R.id.clipboard_search)}'") {
            textOf(R.id.clipboard_search).equals("cat", ignoreCase = true)
        }
        assertEquals("nothing reaches the app behind the pane", "", hostText())
    }

    @Test
    fun emojiSearchIsTypedOnTheKeyboard() {
        focus(plain)
        send(KeyValue.Event.SWITCH_EMOJI)
        click(R.id.emoji_search_input)
        waitUntil("the keys are drawn under the pane") { keysShown() }

        typeKeys("cat")

        waitUntil("the query is typed: '${textOf(R.id.emoji_search_input)}'") {
            textOf(R.id.emoji_search_input).equals("cat", ignoreCase = true)
        }
        assertEquals("nothing reaches the app behind the pane", "", hostText())
    }

    /** Round 13, #6: typing after a theme change went to a search field no longer on screen. */
    @Test
    fun aThemeChangeWithAPaneOpenLeavesTypingInTheApp() {
        focus(plain)
        send(KeyValue.Event.SWITCH_CLIPBOARD)
        click(R.id.clipboard_search_toggle)
        waitUntil("the keys are drawn under the pane") { keysShown() }

        val before = onMain { System.identityHashCode(keyboard()) }
        val current = onMain { Config.globalConfig().themeName }
        prefs.edit().putString("theme", if (current == "light") "dark" else "light").commit()
        waitUntil("the keyboard is rebuilt") {
            keyboard().let { it != null && System.identityHashCode(it) != before && it.isShown && it.width > 0 }
        }

        typeKeys("ab")

        waitUntil("the app gets the letters: '${hostText()}'") { plain.text.toString().equals("ab", ignoreCase = true) }
    }

    // ------------------------------------------------------------------ the suggestion row

    /** Round 13, #11: one shared ripple lit up at most one chip. */
    @Test
    fun eachSuggestionHasItsOwnPressEffect() {
        // The plain themes give chips no ripple at all, so use one that does.
        val before = onMain { System.identityHashCode(keyboard()) }
        focus(plain)
        prefs.edit().putString("theme", "decorative_neon_cyberpunk").commit()
        waitUntil("the keyboard is rebuilt") {
            keyboard().let { it != null && System.identityHashCode(it) != before && it.isShown && it.width > 0 } &&
                Config.globalConfig().themeName == "decorative_neon_cyberpunk"
        }

        typeKeys("th")
        waitUntil("two suggestions are shown") { chips().size >= 2 }

        val effects = onMain { chips().map { it.background } }
        assertTrue("every chip has a press effect: $effects", effects.all { it is RippleDrawable })
        assertEquals("and none is shared", effects.size, effects.map { System.identityHashCode(it) }.toSet().size)
    }

    // ------------------------------------------------------------------ driving

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return requireNotNull(result).getOrThrow()
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            if (onMain(condition)) return
            Thread.sleep(100L)
        }
        throw AssertionError("Timed out: $what. ${onMain { describe() }}")
    }

    /** What was on screen, so that a failure in CI can be read without its log. */
    private fun describe(): String =
        "service=${CleverKeysService.getInstance() != null} keyboard=${keyboard()?.isShown} keys=${keysShown()} row='${barPassword().length} password chars' " +
            "chips=${chips().map { it.text }} host='${plain.text}' " +
            "clipboardSearch='${textOf(R.id.clipboard_search)}' emojiSearch='${textOf(R.id.emoji_search_input)}' " +
            "theme=${Config.globalConfigOrNull()?.themeName}"

    private fun focus(field: EditText) {
        waitUntil("the test window has focus") { field.hasWindowFocus() }
        onMain { field.requestFocus() }
        // Asked again every second until it is up. Starting the instrumentation restarts this
        // process, and with it the keyboard service; a single request made while the system was
        // still reconnecting to it was lost, and the first test timed out with no service at all.
        var askAt = 0L
        waitUntil("the keyboard is up for the field") {
            val service = CleverKeysService.getInstance()
            val up = service != null && service.isInputViewShown && keysShown() &&
                service.currentInputEditorInfo?.inputType == field.inputType
            if (!up && SystemClock.uptimeMillis() >= askAt) {
                askAt = SystemClock.uptimeMillis() + 1_000L
                context.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0)
            }
            up
        }
        waitForStillKeyboard()
    }

    /** The window slides in; a tap aimed at a moving key misses it. */
    private fun waitForStillKeyboard() {
        var last = IntArray(0)
        var stable = 0
        waitUntil("the keyboard stops moving") {
            val now = IntArray(3)
            keyboard()?.let { it.getLocationOnScreen(now); now[2] = it.height }
            stable = if (now[2] > 0 && now.contentEquals(last)) stable + 1 else 0
            last = now
            stable >= 4
        }
    }

    private fun typeKeys(text: String) {
        waitForStillKeyboard()
        for (c in text) {
            val at = onMain { centreOf(c) }
            val down = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, at, down)
            Thread.sleep(40L)
            touch(MotionEvent.ACTION_UP, at, down)
            Thread.sleep(80L)
        }
    }

    private fun centreOf(c: Char): Pair<Float, Float> {
        val view = requireNotNull(keyboard()) { "no keyboard on screen" }
        val origin = IntArray(2).also { view.getLocationOnScreen(it) }
        val key = KeyboardGeometry.computeKeyRects(
            requireNotNull(view.getKeyboard()), requireNotNull(view.geometryParams())
        ).first { it.kv.getKind() == KeyValue.Kind.Char && it.kv.getChar().equals(c, ignoreCase = true) }.bounds
        return origin[0] + (key.left + key.right) / 2f to origin[1] + (key.top + key.bottom) / 2f
    }

    private fun touch(action: Int, at: Pair<Float, Float>, down: Long) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.first, at.second, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        instrumentation.uiAutomation.injectInputEvent(event, true)
        event.recycle()
    }

    private fun send(event: KeyValue.Event) = onMain { requireNotNull(receiver()).handle_event_key(event) }

    private fun click(id: Int) {
        waitUntil("view ${context.resources.getResourceEntryName(id)} is on screen") { find(id)?.isShown == true }
        onMain { requireNotNull(find(id)).performClick() }
    }

    // ------------------------------------------------------------------ reading (main thread)

    private fun receiver(): KeyboardReceiver? = CleverKeysService.getInstance()?.let { service ->
        CleverKeysService::class.java.getDeclaredField("_receiver")
            .apply { isAccessible = true }.get(service) as KeyboardReceiver?
    }

    private fun root(): View? = CleverKeysService.getInstance()?.window?.window?.decorView

    private fun <T : View> all(type: Class<T>, view: View? = root()): List<T> = when {
        view == null -> emptyList()
        type.isInstance(view) -> listOf(type.cast(view)!!)
        view is ViewGroup -> (0 until view.childCount).flatMap { all(type, view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun keyboard(): Keyboard2View? = all(Keyboard2View::class.java).firstOrNull()
    private fun keysShown(): Boolean = keyboard()?.let { it.isShown && it.height > 0 } == true
    private fun find(id: Int): View? = root()?.findViewById(id)
    private fun textOf(id: Int): String = (find(id) as? TextView)?.text?.toString().orEmpty()
    private fun hostText(): String = onMain { plain.text.toString() }

    private fun chips(): List<TextView> = all(SuggestionBar::class.java).filter { it.isShown }.flatMap { bar ->
        (0 until bar.childCount).map { bar.getChildAt(it) }.filterIsInstance<TextView>()
            .filter { it.visibility == View.VISIBLE && it.text.isNotEmpty() }
    }

    /** The password text every bar in the window holds; the dots drawn from it are the same length. */
    private fun barPassword(): String = all(SuggestionBar::class.java).joinToString("") { bar ->
        SuggestionBar::class.java.getDeclaredField("currentPasswordText")
            .apply { isAccessible = true }.get(bar).toString()
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        val TOUCHED_KEYS = setOf("theme", "word_prediction_enabled")
    }
}
