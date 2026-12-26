package tribixbite.cleverkeys

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ActionKeyStyleTest {

    @Test
    fun isEnterOrAction_matchesEnterNumpadEnterAndActionEvent() {
        assertThat(
            ActionKeyStyle.isEnterOrAction(KeyValue.Kind.Keyevent, KeyEvent.KEYCODE_ENTER, null)
        ).isTrue()
        assertThat(
            ActionKeyStyle.isEnterOrAction(
                KeyValue.Kind.Keyevent, KeyEvent.KEYCODE_NUMPAD_ENTER, null
            )
        ).isTrue()
        assertThat(
            ActionKeyStyle.isEnterOrAction(KeyValue.Kind.Event, 0, KeyValue.Event.ACTION)
        ).isTrue()
        assertThat(
            ActionKeyStyle.isEnterOrAction(KeyValue.makeActionKey("Search"))
        ).isTrue()
    }

    @Test
    fun isEnterOrAction_rejectsNonEnterKeys() {
        assertThat(ActionKeyStyle.isEnterOrAction(null)).isFalse()
        assertThat(
            ActionKeyStyle.isEnterOrAction(KeyValue.Kind.Keyevent, KeyEvent.KEYCODE_DEL, null)
        ).isFalse()
        assertThat(
            ActionKeyStyle.isEnterOrAction(KeyValue.Kind.Event, 0, KeyValue.Event.SWITCH_EMOJI)
        ).isFalse()
        assertThat(
            ActionKeyStyle.isEnterOrAction(KeyValue.Kind.Char, 0, null)
        ).isFalse()
    }

    @Test
    fun actionIconFor_mapsStandardActionsOnlyWhenLabelMatches() {
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_SEARCH, "Search", "Search")
        ).isEqualTo(ActionKeyStyle.ActionIcon.SEARCH)
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_SEND, "Send", "Send")
        ).isEqualTo(ActionKeyStyle.ActionIcon.SEND)
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_DONE, "Done", "Done")
        ).isEqualTo(ActionKeyStyle.ActionIcon.DONE)
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_GO, "Go", "Go")
        ).isEqualTo(ActionKeyStyle.ActionIcon.GO)
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_NEXT, "Next", "Next")
        ).isEqualTo(ActionKeyStyle.ActionIcon.NEXT)
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_PREVIOUS, "Prev", "Prev")
        ).isEqualTo(ActionKeyStyle.ActionIcon.PREV)

        // Custom app labels keep their own text (fitted inside the key frame) rather than
        // being replaced by an unrelated standard icon.
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_SEARCH, "Find", "Search")
        ).isNull()
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_SEND, "Tweet", "Send")
        ).isNull()
        assertThat(
            ActionKeyStyle.actionIconFor(EditorInfo.IME_ACTION_UNSPECIFIED, "Go", null)
        ).isNull()
    }

    @Test
    fun actionIconForLabel_matchesLocalizedStandardStringsOnly() {
        val standard = mapOf(
            ActionKeyStyle.ActionIcon.SEARCH to "Search",
            ActionKeyStyle.ActionIcon.SEND to "Send",
            ActionKeyStyle.ActionIcon.DONE to "Done",
            ActionKeyStyle.ActionIcon.GO to "Go",
            ActionKeyStyle.ActionIcon.NEXT to "Next",
            ActionKeyStyle.ActionIcon.PREV to "Prev",
        )
        assertThat(ActionKeyStyle.actionIconForLabel("Search", standard))
            .isEqualTo(ActionKeyStyle.ActionIcon.SEARCH)
        assertThat(ActionKeyStyle.actionIconForLabel("Send", standard))
            .isEqualTo(ActionKeyStyle.ActionIcon.SEND)
        assertThat(ActionKeyStyle.actionIconForLabel("Subscribe", standard)).isNull()
        assertThat(ActionKeyStyle.actionIconForLabel("Tweet", standard)).isNull()
    }

    @Test
    fun pressedEnterColor_darkensRgbAndPreservesAlpha() {
        val gboardBlue = 0xFF1A73E8.toInt()
        val pressed = ActionKeyStyle.pressedEnterColor(gboardBlue)
        assertThat(pressed ushr 24).isEqualTo(0xFF)
        assertThat((pressed ushr 16) and 0xFF).isLessThan((gboardBlue ushr 16) and 0xFF)
        assertThat((pressed ushr 8) and 0xFF).isLessThan((gboardBlue ushr 8) and 0xFF)
        assertThat(pressed and 0xFF).isLessThan(gboardBlue and 0xFF)

        val translucent = 0xCC1A73E8.toInt()
        assertThat(ActionKeyStyle.pressedEnterColor(translucent) ushr 24).isEqualTo(0xCC)
    }

    @Test
    fun maxMainLabelWidth_reservesInnerMarginAndExtraForPill() {
        val normal = ActionKeyStyle.maxMainLabelWidth(keyW = 100f, keyH = 120f, gap = 6f, isPill = false)
        val pill = ActionKeyStyle.maxMainLabelWidth(keyW = 100f, keyH = 120f, gap = 6f, isPill = true)
        assertThat(normal).isGreaterThan(0f)
        assertThat(pill).isGreaterThan(0f)
        assertThat(pill).isLessThan(normal)
        assertThat(normal).isLessThan(100f - 6f)

        assertThat(ActionKeyStyle.maxMainLabelWidth(keyW = 0f, keyH = 50f, gap = 6f, isPill = true))
            .isEqualTo(0f)
    }
}
