package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Gboard's "paste only part of a copied item" (2026-12-17): the detected sections of a clip.
 *
 * The heuristics are the whole feature — an offer that pastes the wrong text is worse than no
 * offer, because the sheet's label is the only preview the user gets. So the false positives
 * (prose numbers, calendar years, "I am", sentences that contain the word "road") are pinned
 * here beside the true ones.
 */
class ClipboardSectionsTest {

    private fun sections(text: String) = ClipboardSections.sectionsOf(text)
    private fun kinds(text: String) = sections(text).map { it.kind }
    private fun texts(text: String) = sections(text).map { it.text }

    @Test
    fun anEmailAddressIsOfferedByItself() {
        assertThat(texts("Questions? Mail kofi.mensah+work@example.co.uk before Friday."))
            .containsExactly("kofi.mensah+work@example.co.uk")
        assertThat(kinds("Mail kofi@example.com")).containsExactly(ClipboardSections.Kind.EMAIL)
    }

    @Test
    fun internationalAndGroupedPhoneNumbersAreOffered() {
        assertThat(texts("Call +233 55 123 4567 any time")).containsExactly("+233 55 123 4567")
        assertThat(texts("Call (555) 010-9999 today")).containsExactly("(555) 010-9999")
        assertThat(texts("Call 024 123 4567 today")).containsExactly("024 123 4567")
        assertThat(kinds("Call 024 123 4567 today")).containsExactly(ClipboardSections.Kind.PHONE)
    }

    @Test
    fun aDateIsADateAndNotAlsoAPhoneNumberOrANumber() {
        assertThat(kinds("Delivered 2026-12-17 by courier")).containsExactly(ClipboardSections.Kind.DATE)
        assertThat(kinds("Delivered 17/12/2026 by courier")).containsExactly(ClipboardSections.Kind.DATE)
        assertThat(texts("Delivered 17 December 2026 by courier")).containsExactly("17 December 2026")
        assertThat(texts("Delivered Dec 17, 2026 by courier")).containsExactly("Dec 17, 2026")
    }

    @Test
    fun aTimeIsOfferedInBothClockAndAmPmForms() {
        assertThat(texts("Starts at 14:30 sharp")).containsExactly("14:30")
        assertThat(texts("Starts at 9 am sharp")).containsExactly("9 am")
        assertThat(sections("Starts at 7 p.m. sharp").map { it.kind })
            .containsExactly(ClipboardSections.Kind.TIME)
    }

    @Test
    fun aDeliveryLineIsOfferedWhole() {
        assertThat(texts("Ship to 12 Independence Avenue, Accra\nThank you"))
            .containsExactly("12 Independence Avenue, Accra")
        assertThat(kinds("Ship to 12 Independence Avenue, Accra\nThank you"))
            .containsExactly(ClipboardSections.Kind.ADDRESS)
    }

    @Test
    fun anAddressEmbeddedInASentenceStopsWhereTheNextFactStarts() {
        assertThat(texts("Meet me at 12 Independence Ave, Accra on 17/12/2026 at 9 am"))
            .containsExactly("12 Independence Ave, Accra", "17/12/2026", "9 am")
            .inOrder()
    }

    @Test
    fun anUncapitalizedStreetWordIsNotAnAddress() {
        // The capital letter is what separates "12 main st" from prose ending in "road".
        assertThat(kinds("you will find 12 apples and 3 oranges road at the market")).isEmpty()
    }

    @Test
    fun aSentenceThatMerelyContainsAStreetWordIsNotAnAddress() {
        assertThat(kinds("We drove down that long road and then we turned back home again later on"))
            .isEmpty()
        // A house number without a street-type word is not an address either.
        assertThat(kinds("Order 12 shipped")).isEmpty()
    }

    @Test
    fun anOrderCodeOrAnAmountIsANumberButShortProseNumbersAreNot() {
        assertThat(texts("Your code is 483920")).containsExactly("483920")
        assertThat(texts("Total: 1,234.56 due")).containsExactly("1,234.56")
        assertThat(kinds("I bought 2 apples")).isEmpty()
        assertThat(kinds("I bought 12 apples")).isEmpty()
    }

    @Test
    fun aBareCalendarYearIsNotWorthPastingOnItsOwn() {
        assertThat(kinds("Copyright 2026 Mr Brown")).isEmpty()
        // …but a year range is not a phone number either.
        assertThat(kinds("The years 1990-2000 were busy")).isEmpty()
    }

    @Test
    fun aClipThatIsNothingButTheSectionOffersNothingExtra() {
        // "Paste" already does this; a second entry with the same effect reads as a bug.
        assertThat(sections("kofi@example.com")).isEmpty()
        assertThat(sections("12 Independence Avenue, Accra")).isEmpty()
    }

    @Test
    fun aSignatureOffersItsSectionsInTheOrderTheyAppear() {
        val signature = """
            Kofi Mensah
            Senior Engineer, Example Ltd
            12 Independence Avenue, Accra
            kofi@example.com
            +233 55 123 4567
        """.trimIndent()
        assertThat(kinds(signature)).containsExactly(
            ClipboardSections.Kind.ADDRESS,
            ClipboardSections.Kind.EMAIL,
            ClipboardSections.Kind.PHONE,
        ).inOrder()
    }

    @Test
    fun aClipOffersAtMostFourSections() {
        val text = "a@example.com b@example.com c@example.com d@example.com e@example.com f@example.com"
        assertThat(sections(text)).hasSize(ClipboardSections.MAX_SECTIONS)
    }

    @Test
    fun oneSectionIsOfferedOnceEvenWhenItRepeats() {
        assertThat(texts("Mail kofi@example.com, really kofi@example.com")).hasSize(1)
    }

    @Test
    fun aDocumentIsNotScannedAtAll() {
        val document = "kofi@example.com " + "x".repeat(ClipboardSections.MAX_SCAN_CHARS)
        assertThat(sections(document)).isEmpty()
        // The guard is a ceiling, not an off-by-one: a clip exactly at the limit is still scanned.
        val atLimit = "kofi@example.com " +
            "x".repeat(ClipboardSections.MAX_SCAN_CHARS - "kofi@example.com ".length)
        assertThat(sections(atLimit).map { it.text }).containsExactly("kofi@example.com")
    }

    /**
     * The invariants the wiring relies on, over thousands of clips built from the shapes this
     * detector exists for. `ClipboardHistoryView` pastes `section.text` and nothing else, so a
     * section whose [ClipboardSections.Section.start]/[ClipboardSections.Section.end] disagree
     * with its text — or one that overlaps another — would paste text the user never saw. The
     * seed is fixed, so a failure here is reproducible.
     */
    @Test
    fun everySectionIsATrimmedNonOverlappingSubstringOfItsClip() {
        val tokens = listOf(
            "12 Independence Avenue, Accra", "kofi@example.com", "+233 55 123 4567", "024 123 4567",
            "2026-12-17", "17/12/2026", "17 December 2026", "Dec 17, 2026", "14:30", "9 am",
            "7 p.m.", "483920", "1,234.56", "hello", "the", "road", "street", "Order", "shipped",
            "2026", "1990-2000", "2 apples", "I am", "http://x.y/z", "\u2713", "\uD83D\uDE00",
            "na\u00efve", "O'Brien", "12A", "(555) 010-9999", ",", ".", ";", "|", " - ", "\n",
            "\r\n", "  ", "averylongtokenwithoutbreaks" + "x".repeat(50),
        )
        val random = kotlin.random.Random(20261217)
        repeat(2_000) {
            val clip = buildString {
                repeat(random.nextInt(0, 12)) { append(tokens[random.nextInt(tokens.size)]) }
            }
            val sections = sections(clip)
            val whole = clip.trim()
            assertThat(sections.size).isAtMost(ClipboardSections.MAX_SECTIONS)
            for (section in sections) {
                assertThat(section.start).isAtLeast(0)
                assertThat(section.end).isAtMost(clip.length)
                assertThat(section.end).isGreaterThan(section.start)
                assertThat(clip.substring(section.start, section.end))
                    .isEqualTo(section.text)
                assertThat(section.text).isNotEqualTo(whole)
                assertThat(ClipboardSections.labelSnippet(section).length)
                    .isAtMost(ClipboardSections.LABEL_CHARS)
            }
            for (i in sections.indices) {
                for (j in i + 1 until sections.size) {
                    val a = sections[i]
                    val b = sections[j]
                    assertThat(a.start >= b.end || b.start >= a.end).isTrue()
                }
            }
        }
    }

    @Test
    fun theLabelCollapsesWhitespaceAndShortensLongFragments() {
        val long = ClipboardSections.Section(
            ClipboardSections.Kind.ADDRESS,
            "12 Independence Avenue, Accra, Greater Accra Region, Ghana",
            0,
            10,
        )
        val snippet = ClipboardSections.labelSnippet(long)
        assertThat(snippet.length).isAtMost(ClipboardSections.LABEL_CHARS)
        assertThat(snippet).endsWith("\u2026")

        val short = ClipboardSections.Section(ClipboardSections.Kind.EMAIL, "  a@b.co\n", 0, 8)
        assertThat(ClipboardSections.labelSnippet(short)).isEqualTo("a@b.co")
    }
}
