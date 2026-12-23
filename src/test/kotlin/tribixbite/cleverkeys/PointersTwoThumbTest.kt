package tribixbite.cleverkeys

import android.content.Context
import android.os.Handler
import android.os.Message
import android.util.Log
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tribixbite.cleverkeys.customization.ShortSwipeCustomizationManager
import tribixbite.cleverkeys.customization.ShortSwipeMapping
import tribixbite.cleverkeys.customization.SwipeDirection
import java.io.File
import java.lang.reflect.Field

/**
 * Two fingers down at once: letters come out in the order they were pressed, not the order they
 * were released. Real [Pointers] driven through its touch methods, as [PointersSubkeyPopoverTest].
 */
class PointersTwoThumbTest {

    private lateinit var pointers: Pointers
    private lateinit var ptrs: ArrayList<Pointers.Pointer>
    private lateinit var handler: RecordingHandler
    private lateinit var tmpDir: File

    private fun key(value: KeyValue) = KeyboardData.Key.EMPTY.withKeyValue(0, value)
    private fun letter(c: Char) = key(KeyValue.makeCharKey(c))
    private val shift = key(KeyValue.getKeyByName("shift"))
    private val backspace = key(KeyValue.getKeyByName("backspace"))

    /** A letter whose north-east swipe is Ctrl. */
    private val letterWithCtrl = letter('q')
        .withKeyValue(SwipeDirection.NE.subLabelIndex, KeyValue.getKeyByName("ctrl"))

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0

        val tmpRoot = sequenceOf(System.getProperty("java.io.tmpdir"), System.getenv("TMPDIR"), "build/tmp")
            .filterNotNull().map(::File).first { it.isDirectory && it.canWrite() || it.mkdirs() }
        tmpDir = File(tmpRoot, "two-thumb-${System.nanoTime()}").apply { mkdirs() }
        val context = mockk<Context>(relaxed = true)
        every { context.filesDir } returns tmpDir
        val manager = ShortSwipeCustomizationManager::class.java
            .getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context)

        val recognizer = mockk<EnhancedSwipeGestureRecognizer>(relaxed = true)
        every { recognizer.isSwipeTyping() } returns false
        every { recognizer.promoteWordCandidacy() } returns false
        every { recognizer.getSwipePath() } returns emptyList()
        val config = mockk<Config>(relaxed = true)
        every { config.snapshot } returns testConfigSnapshot(
            keyrepeat_enabled = true,
            short_gestures_enabled = true,
            swipe_typing_enabled = true,
            short_gesture_min_distance = PercentOfKey(25),
            short_gesture_max_distance = PercentOfKey(100),
            swipe_dist_px = 100f,
        )
        handler = RecordingHandler()
        ptrs = ArrayList()
        pointers = allocate(Pointers::class.java)
        setField(pointers, "_handler", handler)
        setField(pointers, "_config", config)
        setField(pointers, "_longpress_handler", mockk<Handler>(relaxed = true))
        setField(pointers, "_ptrs", ptrs)
        setField(pointers, "_swipeRecognizer", recognizer)
        setField(pointers, "_gestureClassifier", GestureClassifier())
        setField(pointers, "_customSwipeManager", manager)
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
        tmpDir.deleteRecursively()
    }

    private fun down(id: Int, key: KeyboardData.Key) = pointers.onTouchDown(100f + 200f * id, 100f, id, key)
    private fun up(id: Int) = pointers.onTouchUp(id)
    private fun typed() = handler.typed.joinToString("")

    @Test
    fun overlappingLettersComeOutInPressOrder() {
        down(0, letter('t'))
        down(1, letter('h'))
        up(1)
        up(0)

        assertEquals("th", typed())
        assertTrue(ptrs.isEmpty())
    }

    @Test
    fun threeOverlappingLettersComeOutInPressOrder() {
        down(0, letter('t'))
        down(1, letter('h'))
        down(2, letter('e'))
        up(2)
        up(0)
        up(1)

        assertEquals("the", typed())
    }

    @Test
    fun lettersReleasedInOrderAreEachTypedOnce() {
        down(0, letter('t'))
        down(1, letter('h'))
        up(0)
        up(1)

        assertEquals("th", typed())
    }

    /** Backspace over a letter still held deletes that letter, not the one before it. */
    @Test
    fun aHeldLetterIsTypedBeforeABackspaceTappedOverIt() {
        down(0, letter('t'))
        down(1, backspace)
        up(1)
        up(0)

        assertEquals(listOf("t", "DEL"), handler.typed)
    }

    @Test
    fun shiftTappedWhileALetterIsHeldCapitalisesTheNextLetter() {
        down(0, letter('a'))
        down(1, shift)
        up(1)
        up(0)
        down(0, letter('b'))
        up(0)

        assertEquals("aB", typed())
    }

    @Test
    fun aHeldShiftCapitalisesEveryLetter_andIsNotLeftOn() {
        down(0, shift)
        down(1, letter('a'))
        down(2, letter('b'))
        up(2)
        up(1)
        up(0)
        down(0, letter('c'))
        up(0)

        assertEquals("ABc", typed())
    }

    @Test
    fun touchingShiftAloneDoesNotTurnTheKeyboardToCapitals() {
        down(0, shift)

        assertEquals(0, pointers.getModifiers().size())
    }

    /** A finger that is swiping is not a tap: another key must not type its letter. */
    @Test
    fun aHeldFingerThatHasMovedIsNotTypedEarly() {
        down(0, letter('t'))
        pointers.onTouchMove(180f, 100f, 0)  // 80 px: past the 50 px short-swipe minimum
        down(1, letter('h'))
        up(1)

        assertEquals("h", typed())
        assertEquals("the moved finger is still down", 1, ptrs.size)
    }

    @Test
    fun aRepeatingKeyIsNotTypedAgain() {
        down(0, letter('t'))
        val held = ptrs.single()
        val fire = allocate(Message::class.java)
        Message::class.java.getField("what").setInt(fire, held.timeoutWhat)
        pointers.handleMessage(fire)
        assertEquals("the hold repeats", 1, handler.holds)

        down(1, letter('h'))
        up(1)

        assertEquals("h", typed())
    }

    @Test
    fun swipingToTheSameModifierTwiceTurnsItOff() {
        swipeNorthEast()
        assertEquals("on", 1, pointers.getModifiers().size())
        assertEquals(1, ptrs.size)

        swipeNorthEast()

        assertEquals("off", 0, pointers.getModifiers().size())
        assertFalse("no second copy", ptrs.any { it.hasFlagsAny(Pointers.FLAG_P_LATCHED) })
    }

    private fun swipeNorthEast() {
        down(0, letterWithCtrl)
        pointers.onTouchMove(160f, 40f, 0)
        up(0)
    }

    // ------------------------------------------------------------------ harness

    private class RecordingHandler : Pointers.IPointerEventHandler {
        val typed = mutableListOf<String>()
        var holds = 0

        override fun modifyKey(k: KeyValue?, mods: Pointers.Modifiers): KeyValue? =
            if (k?.getKind() == KeyValue.Kind.Char && mods.has(KeyValue.Modifier.SHIFT)) {
                KeyValue.makeCharKey(k.getChar().uppercaseChar())
            } else {
                k
            }

        override fun onPointerDown(k: KeyValue?, isSwipe: Boolean) {}
        override fun onPointerUp(k: KeyValue?, mods: Pointers.Modifiers) {
            when (k?.getKind()) {
                KeyValue.Kind.Char -> typed += k.getChar().toString()
                KeyValue.Kind.Keyevent -> typed += "DEL"
                else -> Unit
            }
        }
        override fun onPointerFlagsChanged(hapticEvent: HapticEvent?) {}
        override fun onPointerHold(k: KeyValue, mods: Pointers.Modifiers) { holds++ }
        override fun onSwipeMove(x: Float, y: Float, recognizer: ImprovedSwipeGestureRecognizer) {}
        override fun onSwipeEnd(recognizer: ImprovedSwipeGestureRecognizer) { typed += "<swipe>" }
        override fun isShiftLocked(): Boolean = false
        override fun isPointWithinKey(x: Float, y: Float, key: KeyboardData.Key): Boolean = true
        override fun isPointWithinKeyWithTolerance(
            x: Float, y: Float, key: KeyboardData.Key, tolerance: Float
        ): Boolean = true
        override fun getKeyHypotenuse(key: KeyboardData.Key): Float = 200f
        override fun getKeyWidth(key: KeyboardData.Key): Float = 120f
        override fun onCustomShortSwipe(mapping: ShortSwipeMapping) {}
    }

    private fun unsafe(): Any {
        val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        field.isAccessible = true
        return field.get(null)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> allocate(type: Class<T>): T {
        val u = unsafe()
        return u.javaClass.getMethod("allocateInstance", Class::class.java).invoke(u, type) as T
    }

    private fun setField(target: Any, name: String, value: Any?) {
        val u = unsafe()
        val field: Field = target.javaClass.getDeclaredField(name)
        val offset = u.javaClass
            .getMethod("objectFieldOffset", Field::class.java).invoke(u, field) as Long
        u.javaClass.getMethod(
            "putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java
        ).invoke(u, target, offset, value)
    }
}
