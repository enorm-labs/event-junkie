package de.norm.events.common

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DescriptionMarkupTest {
    @Test
    fun `strips a heading line start, bold and italic, and keeps every word and break`() {
        stripMarkup("## Aquabahn\nThe **electro** series, _since 2016_.\n\n## Mechatronica\nLabel and collective.") shouldBe
            "Aquabahn\nThe electro series, since 2016.\n\nMechatronica\nLabel and collective."
    }

    @Test
    fun `strips nested emphasis either way round`() {
        stripMarkup("**_both_** and _**both**_") shouldBe "both and both"
    }

    @Test
    fun `leaves underscores and asterisks that are not a marker pair`() {
        listOf(
            "file_name and snake_case_word",
            "________________",
            "Tickets ** limited",
            "2*3**4 = 24",
            "a lone _ underscore",
            "_ spaced _ and ** spaced **",
            "##NoSpace and # one hash"
        ).forEach { stripMarkup(it) shouldBe it }
    }

    @Test
    fun `each pair is the shortest one, so two spans on a line stay two`() {
        stripMarkup("**a** and **b**, _c_ and _d_") shouldBe "a and b, c and d"
    }

    @Test
    fun `a marker pair never spans a line break`() {
        stripMarkup("_open\nclose_") shouldBe "_open\nclose_"
    }

    @Test
    fun `counts headings, bold and italic spans`() {
        DescriptionMarkup.counts("## A\n**b** _c_, **_d_**\n## E") shouldBe DescriptionMarkup.Counts(headings = 2, bold = 2, italic = 2)
        DescriptionMarkup.counts("plain text, file_name") shouldBe DescriptionMarkup.Counts(0, 0, 0)
    }

    // #6096: a translation may join `**a** **b**` into `**a b**`, which reads the same.
    @Test
    fun `counts spans of one kind that only spaces separate as one`() {
        listOf("**a** **b**", "**a b**", "**a**  **b** **c**", "**a**\t**b**").forEach {
            DescriptionMarkup.counts(it) shouldBe DescriptionMarkup.Counts(0, 1, 0)
        }
        listOf("_a_ _b_", "_a b_", "**_a_ _b_**").forEach {
            DescriptionMarkup.counts(it).italic shouldBe 1
        }
    }

    @Test
    fun `keeps spans apart that a word, a mark or a line break separates`() {
        DescriptionMarkup.counts("**a** and **b**").bold shouldBe 2
        DescriptionMarkup.counts("**a**, **b**").bold shouldBe 2
        DescriptionMarkup.counts("**a**\n**b**").bold shouldBe 2
        DescriptionMarkup.counts("_a_ **b** _c_").italic shouldBe 2
    }

    @Test
    fun `counts the markers left outside a span`() {
        DescriptionMarkup.strayMarkers("**a** _b_ file_name https://x.de/a_b") shouldBe 0
        DescriptionMarkup.strayMarkers("**a b") shouldBe 1
        DescriptionMarkup.strayMarkers("**a** b**") shouldBe 1
        DescriptionMarkup.strayMarkers("_a b") shouldBe 1
        DescriptionMarkup.strayMarkers("2*3**4") shouldBe 1
    }

    @Test
    fun `removes the markers left outside a span and keeps every span`() {
        DescriptionMarkup.withoutStrayMarkers("**a b") shouldBe "a b"
        DescriptionMarkup.withoutStrayMarkers("**a** b**") shouldBe "**a** b"
        DescriptionMarkup.withoutStrayMarkers("_a b") shouldBe "a b"
        DescriptionMarkup.withoutStrayMarkers("2*3**4") shouldBe "2*34"
        DescriptionMarkup.withoutStrayMarkers("**_EPICA_** und „_Aspiral“_ von _Hedi Xandt") shouldBe "**_EPICA_** und „_Aspiral“_ von Hedi Xandt"
        val clean = "**a** _b_ file_name https://x.de/a_b"
        DescriptionMarkup.withoutStrayMarkers(clean) shouldBe clean
        listOf("**a b", "**a** b**", "_a b", "2*3**4", "_x_ y_ **z").forEach {
            DescriptionMarkup.strayMarkers(DescriptionMarkup.withoutStrayMarkers(it)) shouldBe 0
        }
    }

    // Removing a `**` breaks the span beside it, so one pass left a stray `_` behind (#6144).
    @Test
    fun `removes the markers a removed marker leaves stray`() {
        DescriptionMarkup.withoutStrayMarkers("Epica _live_**Epica") shouldBe "Epica live_Epica"
        DescriptionMarkup.withoutStrayMarkers("_**_") shouldBe ""
    }

    // A genitive glued to a span (`**_EPICA_**s`) closed nothing, and the next span's end closed it instead (#6155).
    @Test
    fun `a bold span never holds a bold marker`() {
        val reply = "dies **_EPICA_**s Gruppendynamik, das **größer als seine Teile**, ließen"
        DescriptionMarkup.counts(reply) shouldBe DescriptionMarkup.Counts(headings = 0, bold = 1, italic = 1)
        DescriptionMarkup.strayMarkers(reply) shouldBe 2
        stripMarkup("**a **b** c**") shouldBe "**a b c**"
    }

    @Test
    fun `moves a short ending glued after a span inside it`() {
        DescriptionMarkup.withGluedSuffixesInside("dies **_EPICA_**s Gruppe, **größer**") shouldBe "dies **_EPICAs_** Gruppe, **größer**"
        DescriptionMarkup.withGluedSuffixesInside("die **Band**s und **Epica**es") shouldBe "die **Bands** und **Epicaes**"
        listOf("**A POSTCARD**A Live**", "2*3**4", "Tickets**neu**", "**a** b", "**Bandname**sehr lang", "file_name").forEach {
            DescriptionMarkup.withGluedSuffixesInside(it) shouldBe it
        }
    }

    // German wrote Metallica's genitive as `_METALLICA_s`, and the page showed the underscore (#6206).
    @Test
    fun `moves a short ending glued after an italic span inside it`() {
        DescriptionMarkup.withGluedSuffixesInside("von _METALLICA_s M72 Welttournee") shouldBe "von _METALLICAs_ M72 Welttournee"
        DescriptionMarkup.withGluedSuffixesInside("_Epica_s und _Band 2_es.") shouldBe "_Epicas_ und _Band 2es_."
        DescriptionMarkup.withGluedSuffixesInside("_x_s") shouldBe "_xs_"
    }

    @Test
    fun `leaves an underscore that closes no italic span`() {
        listOf(
            "die Künstler_innen der Nacht",
            "_Die_ Künstler_innen",
            "my_var_ab und snake_case_ab",
            "_METALLICA_S Tour",
            "_METALLICA_2 Tour",
            "_METALLICA_ s Tour",
            "_abc und _de",
            "_ METALLICA_s",
            "_METALLICA _s",
            "_Foo_bar_",
            "_a_\ns",
            "_METALLICA_sehr"
        ).forEach { DescriptionMarkup.withGluedSuffixesInside(it) shouldBe it }
    }

    @Test
    fun `a null description stays null`() {
        stripMarkupOrNull(null) shouldBe null
    }
}
